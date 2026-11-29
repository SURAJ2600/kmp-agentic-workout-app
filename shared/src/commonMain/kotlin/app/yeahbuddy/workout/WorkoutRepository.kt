// The on-device workout log: the only code that writes the workout tables. The phone is the source of truth, so
// every write is ONE transaction that changes the row(s) AND adds an outbox row per changed row ("row X of table Y
// changed"), with updated_at = now. M06's sync replays the outbox. A crash mid-write rolls back both, never half.
// Writes are serialised by a mutex and written so a double tap changes nothing the second time.
package app.yeahbuddy.workout

import app.cash.sqldelight.coroutines.asFlow
import app.cash.sqldelight.coroutines.mapToList
import app.cash.sqldelight.coroutines.mapToOneOrNull
import app.yeahbuddy.core.IdGenerator
import app.yeahbuddy.db.Active_session
import app.yeahbuddy.db.HistoryOf
import app.yeahbuddy.db.Personal_record
import app.yeahbuddy.db.User_exercise_setting
import app.yeahbuddy.db.Workout
import app.yeahbuddy.db.Workout_exercise
import app.yeahbuddy.db.Workout_set
import app.yeahbuddy.db.YeahBuddyDatabase
import app.yeahbuddy.rules.Calories
import app.yeahbuddy.rules.ExerciseEffort
import app.yeahbuddy.rules.LoggedSet
import app.yeahbuddy.rules.NextTarget
import app.yeahbuddy.rules.PrDetector
import app.yeahbuddy.rules.PrHit
import app.yeahbuddy.rules.PrKind
import app.yeahbuddy.rules.ProgressionRule
import app.yeahbuddy.rules.RestPolicy
import app.yeahbuddy.rules.SetInput
import app.yeahbuddy.sync.SyncNudge
import app.yeahbuddy.units.BodyWeightSource
import app.yeahbuddy.units.UnitsSource
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.time.Clock

enum class WorkoutSource(val db: String) {
    EMPTY("empty"),
    PROGRAM("program"),
    EXERCISE("exercise"),
    REPEAT("repeat"),
    TODAY_CARD("today_card"), // M07: the Today card's Start (a program, a repeat or an empty "<Split> day")
    COMPANION("companion"), // M10: a plan card from the chat
}

sealed interface StartResult {
    /** [unavailableExercises] items skipped because the catalog hid them ("1 exercise unavailable"). */
    data class Started(val workoutId: String, val unavailableExercises: Int = 0) : StartResult

    /** One workout per phone: this one is still open (nothing was created). */
    data class AlreadyActive(val workoutId: String) : StartResult

    /** The program or exercise isn't on this phone (or every item is hidden). */
    data object NotFound : StartResult
}

/** A set was just ticked: the record it broke (best first, null = none) and when its rest ends (null = no rest). */
internal data class CompleteResult(
    val setId: String,
    val exerciseName: String,
    val set: LoggedSet,
    val timeBased: Boolean,
    val pr: PrHit?,
    val restEndsAtMs: Long?,
)

internal sealed interface FinishResult {
    data class Finished(val workoutId: String) : FinishResult

    /** Nothing was completed: the workout was thrown away instead. */
    data object Discarded : FinishResult
}

/** The open workout read in one go, for the session screen. */
internal data class ActiveSnapshot(
    val workout: Workout,
    val exercises: List<SnapshotExercise>,
    val session: Active_session?,
)

/** One exercise of the open workout, with its live sets, the last session's sets and the next target. */
internal data class SnapshotExercise(
    val row: Workout_exercise,
    val facts: ExerciseFacts,
    val sets: List<Workout_set>,
    /** The newest finished session's sets (the "Previous" column and "Last time"); empty = first time. */
    val previous: List<LoggedSet>,
    val target: NextTarget,
)

/** A finished workout plus, per exercise, what came before it (the PR baseline) — for the summary. */
internal data class SummarySnapshot(val workout: Workout, val exercises: List<SummaryExercise>)

internal data class SummaryExercise(
    val row: Workout_exercise,
    val facts: ExerciseFacts,
    val sets: List<Workout_set>,
    /** Completed sets of finished workouts that started before this one, with when each was done. */
    val baseline: List<Pair<LoggedSet, Long>>,
)

// One repository for the whole log keeps every write + outbox rule in one place (the read-only start plans live in
// StartPlanner).
@Suppress("TooManyFunctions", "LargeClass")
class WorkoutRepository(
    private val db: YeahBuddyDatabase,
    private val clock: Clock,
    private val ids: IdGenerator,
    private val units: UnitsSource,
    private val bodyWeight: BodyWeightSource,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val restOverride: RestOverride? = null, // dev builds' E2E short rests; null everywhere else
    private val sync: SyncNudge = SyncNudge.None, // M06: a finished workout is backed up at once
) {
    private val workouts = db.workoutQueries
    private val training = db.trainingQueries
    private val catalog = db.catalogQueries
    private val planner = StartPlanner(db)
    private val lock = Mutex()

    // ---- reads ----

    /** The open workout (null = none), re-read whenever a workout table or the running session changes. */
    internal fun observeActive(): Flow<ActiveSnapshot?> = merge(
        workouts.activeWorkout().asFlow(),
        workouts.setsOf("").asFlow(), // any query on a table is enough to hear its changes
        workouts.exercisesOf("").asFlow(),
        training.activeSession().asFlow(),
        units.unit,
    ).conflate().map { withContext(io) { readActive() } }.distinctUntilChanged()

    internal suspend fun activeSnapshot(): ActiveSnapshot? = withContext(io) { readActive() }

    /** "Last time … · Best …" for the exercise detail, live (a finished workout updates an open detail screen). */
    fun observeHistory(exerciseId: String): Flow<ExerciseHistory> = combine(
        workouts.historyOf(exerciseId, 1).asFlow().mapToList(io),
        workouts.bestSetOf(exerciseId).asFlow().mapToOneOrNull(io),
        catalog.exerciseById(exerciseId).asFlow().mapToOneOrNull(io),
        units.unit,
    ) { last, best, exercise, unit ->
        val facts = ExerciseFacts.of(exercise, "")
        ExerciseHistory(
            lastTime = WorkoutText.session(last.map(WorkoutRows::loggedSet), unit, facts.timeBased),
            // Null weights sort last, so a null here means no set has a known weight (weightKnown rules it out).
            best = best?.takeIf { WorkoutRows.weightKnown(it.weight_kg, facts) }
                ?.let { WorkoutText.setWithUnit(it.weight_kg ?: 0.0, it.reps?.toInt() ?: 0, unit) },
        )
    }

    /** What the next session of [exerciseId] should aim for (program detail shows the weight). */
    suspend fun nextTarget(exerciseId: String, programRange: IntRange?): NextTarget = withContext(io) {
        val facts = factsOf(exerciseId, "")
        val setting = training.settingOf(exerciseId).executeAsOneOrNull()
        target(exerciseId, facts, ProgressionRule.repRange(setting?.range(), programRange), setting)
    }

    internal suspend fun summary(workoutId: String): SummarySnapshot? = withContext(io) {
        val workout =
            workouts.workoutById(workoutId).executeAsOneOrNull()?.takeIf { !it.deleted && it.ended_at != null }
                ?: return@withContext null
        val sets = workouts.setsOf(workoutId).executeAsList().groupBy { it.workout_exercise_id }
        val exercises = workouts.exercisesOf(workoutId).executeAsList().map { row ->
            val facts = factsOf(row.exercise_id, row.exercise_name)
            val baseline = workouts.historyOf(row.exercise_id, ALL_SESSIONS).executeAsList()
                .filter { it.startedBefore(workout) }
                .filter { WorkoutRows.weightKnown(it.weight_kg, facts) }
                .map { WorkoutRows.loggedSet(it) to it.completed_at }
            SummaryExercise(row, facts, sets[row.id].orEmpty(), baseline)
        }
        SummarySnapshot(workout, exercises)
    }

    /** The Today card's choice for [split] (D5; see [StartPlanner.todayStart]). Reads only. */
    internal suspend fun todayStart(split: String, location: String?, level: String?): TodayStart =
        withContext(io) { db.transactionWithResult { planner.todayStart(split, location, level) } }

    // ---- start / add ----

    /**
     * Starts a workout unless one is open (then nothing changes and [StartResult.AlreadyActive] says which).
     * [fromWorkoutId] = the finished workout a repeat copies; [title] names a workout whose plan has no title;
     * [companionPlan] = the chat's plan card (M10, with [WorkoutSource.COMPANION]).
     */
    suspend fun start(
        source: WorkoutSource,
        programId: String? = null,
        exerciseId: String? = null,
        fromWorkoutId: String? = null,
        title: String? = null,
        companionPlan: CompanionPlan? = null,
    ): StartResult = write { now ->
        workouts.activeWorkout().executeAsOneOrNull()?.let { return@write StartResult.AlreadyActive(it.id) }
        startNew(StartRequest(source, programId, exerciseId, fromWorkoutId, title, companionPlan), now)
    }

    /**
     * "Add to workout": appends [exerciseId] to the open workout (it becomes the current exercise), or starts a new
     * workout with it when none is open.
     */
    suspend fun addExercise(exerciseId: String): StartResult = write { now ->
        val active = workouts.activeWorkout().executeAsOneOrNull()
            ?: return@write startNew(StartRequest(WorkoutSource.EXERCISE, exerciseId = exerciseId), now)
        val row = catalog.exerciseById(exerciseId).executeAsOneOrNull() ?: return@write StartResult.NotFound
        val position = (workouts.exercisesOf(active.id).executeAsList().maxOfOrNull { it.position } ?: -1) + 1
        val weId = insertExercise(active.id, exerciseId, row.name, position, null, null, null, now)
        saveSession(active.id, current = weId, keepRestOf = training.activeSession().executeAsOneOrNull())
        StartResult.Started(active.id)
    }

    /**
     * Discards the open workout (if any) and starts the requested one: "Discard and start new". The new start is
     * checked first: if it can't happen (say a catalog sync hid the program while the dialog was up) the open workout
     * stays and the answer is [StartResult.NotFound].
     */
    suspend fun discardAndStart(
        source: WorkoutSource,
        programId: String?,
        exerciseId: String?,
        fromWorkoutId: String? = null,
        title: String? = null,
        companionPlan: CompanionPlan? = null,
    ): StartResult = write { now ->
        val plan = planner.planOf(StartRequest(source, programId, exerciseId, fromWorkoutId, title, companionPlan))
            ?: return@write StartResult.NotFound
        workouts.activeWorkout().executeAsOneOrNull()?.let { discardLocked(it, now) }
        startLocked(plan, now)
    }

    // ---- sets ----

    /** Ticks a planned set (null = already done or gone: a double tap does nothing), checks for a PR, starts rest. */
    internal suspend fun completeSet(setId: String): CompleteResult? = write { now ->
        val active = workouts.activeWorkout().executeAsOneOrNull() ?: return@write null
        val sets = workouts.setsOf(active.id).executeAsList()
        val planned = sets.firstOrNull { it.id == setId && it.completed_at == null } ?: return@write null
        val exercises = workouts.exercisesOf(active.id).executeAsList()
        val we = exercises.first { it.id == planned.workout_exercise_id }
        val facts = factsOf(we.exercise_id, we.exercise_name)
        // A push-up with the weight left empty was done at 0 kg: store that, so it reads as bodyweight everywhere.
        val set = if (planned.weight_kg == null && facts.bodyweight && !facts.timeBased) {
            planned.copy(weight_kg = 0.0, updated_at = now).also(workouts::upsertSet)
        } else {
            planned
        }
        if (workouts.completeSet(completedAt = now, updatedAt = now, id = setId).value == 0L) return@write null
        outbox(SET, setId)

        val logged = WorkoutRows.loggedSet(set).copy(completed = true)
        val pr = recordBroken(set, logged, we, facts, exercises, sets)
        if (pr != null) workouts.markPr(isPr = true, updatedAt = now, id = setId)
        val restEnds = startRest(active.id, set, we, facts, exercises, sets, now)
        CompleteResult(setId, we.exercise_name, logged, facts.timeBased, pr, restEnds)
    }

    /** Un-ticks a set (its PR flag goes too). True when it stopped the rest that set had started. */
    suspend fun uncompleteSet(setId: String): Boolean = write { now ->
        val set = liveSet(setId)?.takeIf { it.completed_at != null } ?: return@write false
        workouts.uncompleteSet(updatedAt = now, id = set.id)
        outbox(SET, set.id)
        val session = training.activeSession().executeAsOneOrNull()
        if (session?.rest_set_id == setId) {
            saveSession(session.workout_id, session.current_workout_exercise_id, keepRestOf = null)
            true
        } else {
            false
        }
    }

    /**
     * Changes a set's values (each clamped by SetInput; null = leave as is). Editing a set that isn't done yet also
     * carries the change to the later planned sets of the same exercise, so "60 kg" is typed once, not per set.
     */
    suspend fun updateSet(setId: String, weightKg: Double? = null, reps: Int? = null, durationSeconds: Int? = null) =
        write { now ->
            val set = liveSet(setId) ?: return@write
            val targets = if (set.completed_at != null) {
                listOf(set)
            } else {
                workouts.setsOf(workouts.activeWorkout().executeAsOne().id).executeAsList().filter {
                    it.workout_exercise_id == set.workout_exercise_id && it.completed_at == null &&
                        it.position >= set.position
                }
            }
            targets.forEach { target ->
                val changed = target.copy(
                    weight_kg = weightKg?.let(SetInput::weightKg) ?: target.weight_kg,
                    reps = reps?.let { SetInput.reps(it).toLong() } ?: target.reps,
                    duration_seconds = durationSeconds?.let { SetInput.durationSeconds(it).toLong() }
                        ?: target.duration_seconds,
                    updated_at = now,
                )
                if (changed != target.copy(updated_at = now)) {
                    workouts.upsertSet(changed)
                    outbox(SET, changed.id)
                }
            }
        }

    /** One more planned set at the end, a copy of the exercise's last set. */
    suspend fun addSet(workoutExerciseId: String) = write { now ->
        val we = liveExercise(workoutExerciseId) ?: return@write
        val sets = workouts.setsOf(we.workout_id).executeAsList().filter { it.workout_exercise_id == we.id }
        val last = sets.lastOrNull()
        val id = ids.newId()
        workouts.upsertSet(
            newSet(
                id,
                we.id,
                position = (last?.position ?: -1) + 1,
                weightKg = last?.weight_kg,
                reps = last?.reps,
                durationSeconds = last?.duration_seconds,
                now = now,
            ).copy(kind = last?.kind?.takeIf { it != "warmup" } ?: "working"),
        )
        outbox(SET, id)
    }

    suspend fun removeSet(setId: String) = write { now ->
        val set = liveSet(setId) ?: return@write
        workouts.tombstoneSet(updatedAt = now, id = set.id)
        outbox(SET, set.id, OP_DELETE)
        val session = training.activeSession().executeAsOneOrNull()
        if (session?.rest_set_id == setId) saveSession(session.workout_id, session.current_workout_exercise_id, null)
    }

    // ---- exercises ----

    /** The exercise the session screen shows (a tap on the course strip). */
    suspend fun selectExercise(workoutExerciseId: String) = write { _ ->
        val we = liveExercise(workoutExerciseId) ?: return@write
        saveSession(we.workout_id, we.id, keepRestOf = training.activeSession().executeAsOneOrNull())
    }

    /**
     * Swaps an exercise for [newExerciseId]. Sets already logged stay with the old exercise (its planned ones go);
     * the new one comes right after it. An exercise with nothing logged is simply replaced in place.
     */
    suspend fun swapExercise(workoutExerciseId: String, newExerciseId: String): Boolean = write { now ->
        val old = liveExercise(workoutExerciseId) ?: return@write false
        val row = catalog.exerciseById(newExerciseId).executeAsOneOrNull() ?: return@write false
        val exercises = workouts.exercisesOf(old.workout_id).executeAsList()
        val oldSets = workouts.setsOf(old.workout_id).executeAsList().filter { it.workout_exercise_id == old.id }
        oldSets.filter { it.completed_at == null }.forEach {
            workouts.tombstoneSet(updatedAt = now, id = it.id)
            outbox(SET, it.id, OP_DELETE)
        }
        val position = if (oldSets.any { it.completed_at != null }) {
            exercises.filter { it.position > old.position }.forEach { later ->
                workouts.upsertWorkoutExercise(later.copy(position = later.position + 1, updated_at = now))
                outbox(EXERCISE, later.id)
            }
            old.position + 1
        } else {
            workouts.tombstoneWorkoutExercise(updatedAt = now, id = old.id)
            outbox(EXERCISE, old.id, OP_DELETE)
            old.position
        }
        val range = if (old.rep_min != null && old.rep_max != null) old.rep_min.toInt()..old.rep_max.toInt() else null
        val newId = insertExercise(old.workout_id, newExerciseId, row.name, position, range, null, null, now)
        saveSession(old.workout_id, newId, keepRestOf = training.activeSession().executeAsOneOrNull())
        true
    }

    /** The user picked a rest for this exercise: used now and remembered for next time (user_exercise_setting). */
    suspend fun setRest(workoutExerciseId: String, seconds: Int) = write { now ->
        val we = liveExercise(workoutExerciseId) ?: return@write
        val rest = seconds.coerceIn(0, RestPolicy.MAX_SECONDS).toLong()
        workouts.upsertWorkoutExercise(we.copy(rest_seconds = rest, updated_at = now))
        outbox(EXERCISE, we.id)
        // Reuse the existing row's id: INSERT OR REPLACE with a new id would silently delete the old row (UNIQUE
        // exercise_id) without an outbox entry.
        val existing = training.settingOf(we.exercise_id).executeAsOneOrNull()
        val setting = existing?.copy(rest_seconds = rest, updated_at = now) ?: User_exercise_setting(
            id = ids.newId(),
            exercise_id = we.exercise_id,
            rest_seconds = rest,
            rep_min = null,
            rep_max = null,
            increment_kg = null,
            created_at = now,
            updated_at = now,
            server_version = 0,
            deleted = false,
        )
        training.upsertSetting(setting)
        outbox(SETTING, setting.id)
    }

    // ---- rest (local only: the running session is never synced) ----

    /** −15 / +15 s on the running rest; returns the new end, or null when no rest is running (or it hit 0:00). */
    suspend fun adjustRest(bySeconds: Int): Long? = write { now ->
        val session = training.activeSession().executeAsOneOrNull() ?: return@write null
        val ends = session.rest_ends_at?.takeIf { it > now } ?: return@write null
        val remaining = RestPolicy.adjust(((ends - now) / MS_PER_SECOND).toInt(), bySeconds)
        if (remaining == 0) {
            saveSession(session.workout_id, session.current_workout_exercise_id, keepRestOf = null)
            null
        } else {
            val newEnds = now + remaining * MS_PER_SECOND
            training.saveActiveSession(
                session.workout_id,
                session.current_workout_exercise_id,
                session.rest_set_id,
                session.rest_started_at,
                newEnds,
            )
            newEnds
        }
    }

    suspend fun skipRest() = write { _ ->
        val session = training.activeSession().executeAsOneOrNull() ?: return@write
        saveSession(session.workout_id, session.current_workout_exercise_id, keepRestOf = null)
    }

    /** After a restart: the running rest's end if it is still ahead; a rest that ran out meanwhile is dropped. */
    suspend fun restoreRest(): Long? = write { now ->
        val session = training.activeSession().executeAsOneOrNull() ?: return@write null
        val ends = session.rest_ends_at ?: return@write null
        if (ends > now) return@write ends
        saveSession(session.workout_id, session.current_workout_exercise_id, keepRestOf = null)
        null
    }

    // ---- finish / discard ----

    /**
     * Finishes the open workout in one transaction: planned sets (and exercises with nothing done) are tombstoned,
     * PRs are recomputed in the order the sets were done and saved (personal_record + is_pr), calories estimated,
     * ended_at set. Left open for hours → it ended a minute after the last set. Nothing done → discarded instead.
     */
    internal suspend fun finish(): FinishResult? = finishLocked().also {
        if (it is FinishResult.Finished) sync.requestSync(immediate = true)
    }

    private suspend fun finishLocked(): FinishResult? = write { now ->
        val active = workouts.activeWorkout().executeAsOneOrNull() ?: return@write null
        val sets = workouts.setsOf(active.id).executeAsList()
        val done = sets.filter { it.completed_at != null }
        if (done.isEmpty()) {
            discardLocked(active, now)
            return@write FinishResult.Discarded
        }
        workouts.plannedSetIdsOf(active.id).executeAsList().forEach { id ->
            workouts.tombstoneSet(updatedAt = now, id = id)
            outbox(SET, id, OP_DELETE)
        }
        val exercises = workouts.exercisesOf(active.id).executeAsList()
        val (logged, empty) = exercises.partition { we -> done.any { it.workout_exercise_id == we.id } }
        empty.forEach {
            workouts.tombstoneWorkoutExercise(updatedAt = now, id = it.id)
            outbox(EXERCISE, it.id, OP_DELETE)
        }
        savePersonalRecords(logged, done, now)

        val lastDone = done.maxOf { it.completed_at!! }
        val endedAt = (
            if (now - lastDone >
                OPEN_TOO_LONG_MS
            ) {
                lastDone + LATE_END_MS
            } else {
                now
            }
            ).coerceAtLeast(active.started_at)
        val efforts = logged.map { we ->
            val facts = factsOf(we.exercise_id, we.exercise_name)
            ExerciseEffort(facts.met, facts.category, done.count { it.workout_exercise_id == we.id })
        }
        val calories = Calories.estimate(efforts, active.started_at, endedAt, bodyWeight.bodyWeightKg())
        workouts.finishWorkout(
            endedAt = endedAt,
            caloriesEst = calories?.kcal?.toLong(),
            updatedAt = now,
            id = active.id,
        )
        outbox(WORKOUT, active.id)
        training.clearActiveSession()
        FinishResult.Finished(active.id)
    }

    /** Throws the open workout away (tombstones every row). False when none was open. */
    suspend fun discard(): Boolean = write { now ->
        val active = workouts.activeWorkout().executeAsOneOrNull() ?: return@write false
        discardLocked(active, now)
        true
    }

    /**
     * Deletes a finished workout from history (D4), in one transaction: it, its exercises, its sets and the records
     * its sets set are tombstoned (a delete outbox row each), then the records of the later workouts that logged the
     * same exercises are replayed without it (a set it out-lifted can be a PR now). False when the workout isn't
     * here, is already deleted or is still open (the open one is discarded, never deleted).
     */
    suspend fun deleteWorkout(workoutId: String): Boolean = deleteLocked(workoutId).also {
        if (it) sync.requestSync(immediate = false)
    }

    private suspend fun deleteLocked(workoutId: String): Boolean = write { now ->
        val workout = workouts.workoutById(workoutId).executeAsOneOrNull()
            ?.takeIf { !it.deleted && it.ended_at != null } ?: return@write false
        val exercises = workouts.exercisesOf(workout.id).executeAsList()
        val setIds = workouts.setsOf(workout.id).executeAsList().map { it.id }.toSet()
        tombstoneRows(workout, now)
        exercises.associate { it.exercise_id to it.exercise_name }.forEach { (exerciseId, name) ->
            training.recordsOf(exerciseId).executeAsList().filter { it.set_id in setIds }.forEach {
                tombstoneRecord(it, now)
            }
            replayLaterRecords(workout, exerciseId, factsOf(exerciseId, name), now)
        }
        true
    }

    // ---- internals (all called inside a transaction) ----

    private suspend fun <T> write(block: (now: Long) -> T): T = lock.withLock {
        withContext(io) { db.transactionWithResult { block(clock.now().toEpochMilliseconds()) } }
    }

    private fun outbox(table: String, rowId: String, op: String = OP_UPSERT) =
        training.insertOutbox(ids.newId(), table, rowId, op, clock.now().toEpochMilliseconds())

    private fun startNew(request: StartRequest, now: Long): StartResult =
        planner.planOf(request)?.let { startLocked(it, now) } ?: StartResult.NotFound

    /** Writes the new workout [plan] describes and opens it. */
    private fun startLocked(plan: StartPlan, now: Long): StartResult {
        val available = plan.exercises.filter { it.available }
        val workoutId = ids.newId()
        workouts.upsertWorkout(
            Workout(
                id = workoutId,
                started_at = now,
                ended_at = null,
                source = plan.source.db,
                program_id = plan.programId,
                title = plan.title,
                notes = null,
                calories_est = null,
                created_at = now,
                updated_at = now,
                server_version = 0,
                deleted = false,
            ),
        )
        outbox(WORKOUT, workoutId)
        val weIds = available.mapIndexed { i, p ->
            insertExercise(workoutId, p.exerciseId, p.name, i.toLong(), p.range, p.rest, p.sets, now, p.planFirst)
        }
        training.saveActiveSession(workoutId, weIds.firstOrNull(), null, null, null)
        return StartResult.Started(workoutId, unavailableExercises = plan.exercises.size - available.size)
    }

    /** Adds one exercise with its planned sets pre-filled from the progression rule; returns its row id. */
    @Suppress("LongParameterList")
    private fun insertExercise(
        workoutId: String,
        exerciseId: String,
        name: String,
        position: Long,
        programRange: IntRange?,
        programRest: Int?,
        plannedSets: Int?,
        now: Long,
        planFirst: Boolean = false,
    ): String {
        val facts = factsOf(exerciseId, name)
        val setting = training.settingOf(exerciseId).executeAsOneOrNull()
        val userRange = setting?.range()
        val userRest = setting?.rest_seconds?.toInt()
        val range = if (planFirst) {
            ProgressionRule.repRange(programRange, userRange)
        } else {
            ProgressionRule.repRange(userRange, programRange)
        }
        val rest = restOverride?.seconds()?.coerceIn(0, RestPolicy.MAX_SECONDS) ?: RestPolicy.restSeconds(
            if (planFirst) programRest ?: userRest else userRest,
            programRest,
            facts.mechanic,
            facts.defaultRestSeconds,
        )
        val weId = ids.newId()
        workouts.upsertWorkoutExercise(
            Workout_exercise(
                id = weId,
                workout_id = workoutId,
                exercise_id = exerciseId,
                exercise_name = name,
                position = position,
                notes = null,
                rep_min = range.first.toLong(),
                rep_max = range.last.toLong(),
                rest_seconds = rest.toLong(),
                created_at = now,
                updated_at = now,
                server_version = 0,
                deleted = false,
            ),
        )
        outbox(EXERCISE, weId)
        val rows = workouts.historyOf(exerciseId, SUGGESTION_SESSIONS).executeAsList()
        val history = WorkoutRows.sessions(rows)
        val target = target(exerciseId, facts, range, setting, WorkoutRows.judgedSessions(rows, facts))
        val lastCount = history.firstOrNull()?.count { it.isWork }?.takeIf { it > 0 }
        val bestDuration = history.firstOrNull()?.mapNotNull { it.durationSeconds }?.maxOrNull()
        repeat(plannedSets ?: lastCount ?: DEFAULT_SETS) { i ->
            val setId = ids.newId()
            workouts.upsertSet(
                if (facts.timeBased) {
                    newSet(setId, weId, i.toLong(), null, null, bestDuration?.toLong(), now)
                } else {
                    newSet(setId, weId, i.toLong(), target.weightKg, target.reps.toLong(), null, now)
                },
            )
            outbox(SET, setId)
        }
        return weId
    }

    @Suppress("LongParameterList")
    private fun newSet(
        id: String,
        workoutExerciseId: String,
        position: Long,
        weightKg: Double?,
        reps: Long?,
        durationSeconds: Long?,
        now: Long,
    ) = Workout_set(
        id = id,
        workout_exercise_id = workoutExerciseId,
        position = position,
        kind = "working",
        reps = reps,
        weight_kg = weightKg,
        duration_seconds = durationSeconds,
        distance_m = null,
        completed_at = null,
        is_pr = false,
        created_at = now,
        updated_at = now,
        server_version = 0,
        deleted = false,
    )

    /** Finished sessions of [exerciseId], newest first, each its completed sets the rules can judge. */
    private fun judgedHistory(exerciseId: String, facts: ExerciseFacts, sessions: Long): List<List<LoggedSet>> =
        WorkoutRows.judgedSessions(workouts.historyOf(exerciseId, sessions).executeAsList(), facts)

    private fun target(
        exerciseId: String,
        facts: ExerciseFacts,
        range: IntRange,
        setting: User_exercise_setting?,
        history: List<List<LoggedSet>> = judgedHistory(exerciseId, facts, SUGGESTION_SESSIONS),
    ): NextTarget = ProgressionRule.suggest(history, range, facts.region, units.unit.value, setting?.increment_kg)

    private fun factsOf(exerciseId: String, fallbackName: String) =
        ExerciseFacts.of(catalog.exerciseById(exerciseId).executeAsOneOrNull(), fallbackName)

    private fun liveSet(setId: String): Workout_set? {
        val active = workouts.activeWorkout().executeAsOneOrNull() ?: return null
        return workouts.setsOf(active.id).executeAsList().firstOrNull { it.id == setId }
    }

    private fun liveExercise(workoutExerciseId: String): Workout_exercise? {
        val active = workouts.activeWorkout().executeAsOneOrNull() ?: return null
        return workouts.exercisesOf(active.id).executeAsList().firstOrNull { it.id == workoutExerciseId }
    }

    /** The next exercise in course order (after [from]) that still has a planned set. */
    private fun nextWithPlanned(
        exercises: List<Workout_exercise>,
        sets: List<Workout_set>,
        from: Workout_exercise,
        justDone: String,
    ): String? {
        val start = exercises.indexOf(from)
        return (exercises.drop(start + 1) + exercises.take(start)).firstOrNull { we ->
            sets.any { it.workout_exercise_id == we.id && it.completed_at == null && it.id != justDone }
        }?.id
    }

    /**
     * The best record [set] (as [logged]) breaks against earlier finished workouts and this workout's earlier sets.
     * Sets with an unknown weight neither break records nor count as ones to beat.
     */
    @Suppress("LongParameterList")
    private fun recordBroken(
        set: Workout_set,
        logged: LoggedSet,
        we: Workout_exercise,
        facts: ExerciseFacts,
        exercises: List<Workout_exercise>,
        sets: List<Workout_set>,
    ): PrHit? {
        if (!WorkoutRows.weightKnown(set.weight_kg, facts)) return null
        val sameExercise = exercises.filter { it.exercise_id == we.exercise_id }.map { it.id }.toSet()
        val earlier = sets.filter {
            it.workout_exercise_id in sameExercise && it.completed_at != null &&
                WorkoutRows.weightKnown(it.weight_kg, facts)
        }
        val baseline = judgedHistory(we.exercise_id, facts, ALL_SESSIONS).flatten() +
            earlier.map(WorkoutRows::loggedSet)
        return PrDetector.detect(logged, baseline).firstOrNull()
    }

    /**
     * Starts the rest after [done] (none when the rest is 0) and moves on to the next exercise with planned sets
     * once this one has none left. Returns when the rest ends.
     */
    @Suppress("LongParameterList")
    private fun startRest(
        workoutId: String,
        done: Workout_set,
        we: Workout_exercise,
        facts: ExerciseFacts,
        exercises: List<Workout_exercise>,
        sets: List<Workout_set>,
        now: Long,
    ): Long? {
        val restSeconds = we.rest_seconds
            ?: RestPolicy.restSeconds(null, null, facts.mechanic, facts.defaultRestSeconds).toLong()
        val restEnds = if (restSeconds > 0) now + restSeconds * MS_PER_SECOND else null
        val leftHere = sets.any { it.workout_exercise_id == we.id && it.id != done.id && it.completed_at == null }
        val current = if (leftHere) we.id else nextWithPlanned(exercises, sets, we, done.id) ?: we.id
        training.saveActiveSession(workoutId, current, restEnds?.let { done.id }, restEnds?.let { now }, restEnds)
        return restEnds
    }

    /** Saves where the user is; [keepRestOf] = the session whose running rest stays (null = no rest). */
    private fun saveSession(workoutId: String, current: String?, keepRestOf: Active_session?) =
        training.saveActiveSession(
            workoutId,
            current,
            keepRestOf?.rest_set_id,
            keepRestOf?.rest_started_at,
            keepRestOf?.rest_ends_at,
        )

    private fun discardLocked(active: Workout, now: Long) {
        tombstoneRows(active, now)
        training.clearActiveSession()
    }

    /** Tombstones [workout], its live exercises and their live sets, with a delete outbox row each. */
    private fun tombstoneRows(workout: Workout, now: Long) {
        workouts.setsOf(workout.id).executeAsList().forEach {
            workouts.tombstoneSet(updatedAt = now, id = it.id)
            outbox(SET, it.id, OP_DELETE)
        }
        workouts.exercisesOf(workout.id).executeAsList().forEach {
            workouts.tombstoneWorkoutExercise(updatedAt = now, id = it.id)
            outbox(EXERCISE, it.id, OP_DELETE)
        }
        workouts.tombstoneWorkout(updatedAt = now, id = workout.id)
        outbox(WORKOUT, workout.id, OP_DELETE)
    }

    private fun tombstoneRecord(record: Personal_record, now: Long) {
        training.tombstoneRecord(updatedAt = now, id = record.id)
        outbox(RECORD, record.id, OP_DELETE)
    }

    /**
     * After [deleted] went: each later finished workout that logged [exerciseId] is replayed against what came before
     * it, so is_pr and its records are what they would have been without [deleted]. Unchanged records stay as they are.
     */
    private fun replayLaterRecords(deleted: Workout, exerciseId: String, facts: ExerciseFacts, now: Long) {
        val later = workouts.historyOf(exerciseId, ALL_SESSIONS).executeAsList()
            .filterNot { it.startedBefore(deleted) }.map { it.workout_id }.distinct()
        later.forEach { laterId ->
            val workout = workouts.workoutById(laterId).executeAsOne()
            val rowIds = workouts.exercisesOf(laterId).executeAsList()
                .filter { it.exercise_id == exerciseId }.map { it.id }.toSet()
            val ordered = workouts.setsOf(laterId).executeAsList()
                .filter { it.workout_exercise_id in rowIds && it.completed_at != null }
                .sortedWith(compareBy({ it.completed_at }, { it.id }))
            val best = replayRecords(exerciseId, facts, ordered, now, before = workout)
            val setIds = ordered.map { it.id }.toSet()
            val kept = training.recordsOf(exerciseId).executeAsList().filter { it.set_id in setIds }
            val same = { r: Personal_record, hit: PrHit, set: Workout_set ->
                r.kind == hit.kind.db && r.value_ == hit.value && r.set_id == set.id
            }
            kept.filter { r -> best.none { (hit, set) -> same(r, hit, set) } }.forEach { tombstoneRecord(it, now) }
            best.filter { (hit, set) -> kept.none { r -> same(r, hit, set) } }
                .forEach { (hit, set) -> saveRecord(exerciseId, hit, set, now) }
        }
    }

    /**
     * Replays the workout's completed sets in the order they were done against everything before (earlier finished
     * workouts, then earlier sets of this one): is_pr is set exactly on the sets that broke a record, and the best
     * new value per exercise and kind is saved as a personal_record.
     */
    private fun savePersonalRecords(logged: List<Workout_exercise>, done: List<Workout_set>, now: Long) {
        logged.groupBy { it.exercise_id }.forEach { (exerciseId, rows) ->
            val rowIds = rows.map { it.id }.toSet()
            val ordered = done.filter {
                it.workout_exercise_id in rowIds
            }.sortedWith(compareBy({ it.completed_at }, { it.id }))
            val facts = factsOf(exerciseId, rows.first().exercise_name)
            replayRecords(exerciseId, facts, ordered, now).forEach { (hit, set) ->
                saveRecord(exerciseId, hit, set, now)
            }
        }
    }

    /**
     * Fixes is_pr on each of [ordered] (done in this order) and returns the best new value per record kind. A set with
     * an unknown weight is never a PR and is not added to what later sets must beat. The baseline is every finished
     * workout, or only those that started [before] that one (replaying a past workout).
     */
    private fun replayRecords(
        exerciseId: String,
        facts: ExerciseFacts,
        ordered: List<Workout_set>,
        now: Long,
        before: Workout? = null,
    ): Collection<Pair<PrHit, Workout_set>> {
        val history = workouts.historyOf(exerciseId, ALL_SESSIONS).executeAsList()
            .filter { before == null || it.startedBefore(before) }
        val baseline = WorkoutRows.judgedSessions(history, facts).flatten().toMutableList()
        val best = mutableMapOf<PrKind, Pair<PrHit, Workout_set>>()
        ordered.forEach { set ->
            val known = WorkoutRows.weightKnown(set.weight_kg, facts)
            val logged = WorkoutRows.loggedSet(set)
            val hits = if (known) PrDetector.detect(logged, baseline) else emptyList()
            if (set.is_pr != hits.isNotEmpty()) {
                workouts.markPr(isPr = hits.isNotEmpty(), updatedAt = now, id = set.id)
                outbox(SET, set.id)
            }
            hits.filter { hit -> hit.value > (best[hit.kind]?.first?.value ?: Double.NEGATIVE_INFINITY) }
                .forEach { hit -> best[hit.kind] = hit to set }
            if (known) baseline += logged
        }
        return best.values
    }

    private fun saveRecord(exerciseId: String, hit: PrHit, set: Workout_set, now: Long) {
        val id = ids.newId()
        training.upsertRecord(
            Personal_record(
                id = id,
                exercise_id = exerciseId,
                kind = hit.kind.db,
                value_ = hit.value,
                set_id = set.id,
                achieved_at = set.completed_at ?: now,
                created_at = now,
                updated_at = now,
                server_version = 0,
                deleted = false,
            ),
        )
        outbox(RECORD, id)
    }

    private fun readActive(): ActiveSnapshot? = db.transactionWithResult {
        val workout = workouts.activeWorkout().executeAsOneOrNull() ?: return@transactionWithResult null
        val sets = workouts.setsOf(workout.id).executeAsList().groupBy { it.workout_exercise_id }
        val exercises = workouts.exercisesOf(workout.id).executeAsList().map { row ->
            val facts = factsOf(row.exercise_id, row.exercise_name)
            val setting = training.settingOf(row.exercise_id).executeAsOneOrNull()
            val history = workouts.historyOf(row.exercise_id, SUGGESTION_SESSIONS).executeAsList()
            val range = row.range() ?: ProgressionRule.repRange(setting?.range(), null)
            SnapshotExercise(
                row = row,
                facts = facts,
                sets = sets[row.id].orEmpty(),
                previous = WorkoutRows.sessions(history).firstOrNull().orEmpty(),
                target = target(row.exercise_id, facts, range, setting, WorkoutRows.judgedSessions(history, facts)),
            )
        }
        ActiveSnapshot(workout, exercises, training.activeSession().executeAsOneOrNull())
    }

    private fun User_exercise_setting.range(): IntRange? =
        if (rep_min != null && rep_max != null) rep_min.toInt()..rep_max.toInt() else null

    /** Did this history row's workout start before [workout] (same start: the smaller id first)? */
    private fun HistoryOf.startedBefore(workout: Workout): Boolean =
        started_at < workout.started_at || (started_at == workout.started_at && workout_id < workout.id)

    private companion object {
        const val WORKOUT = "workout"
        const val EXERCISE = "workout_exercise"
        const val SET = "workout_set"
        const val RECORD = "personal_record"
        const val SETTING = "user_exercise_setting"
        const val OP_UPSERT = "upsert"
        const val OP_DELETE = "delete"
        const val MS_PER_SECOND = 1000L
        const val DEFAULT_SETS = 3
        const val SUGGESTION_SESSIONS = 6L // enough to see three misses in a row
        const val ALL_SESSIONS = 100_000L // the PR baseline is everything before
        const val OPEN_TOO_LONG_MS = 3 * 60 * 60 * 1000L
        const val LATE_END_MS = 60 * 1000L
    }
}
