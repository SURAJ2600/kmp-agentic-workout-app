// The one open workout, for the whole app (Koin single, app scope): the session screen, the rest panel, the mini bar
// on every tab, the Start buttons and "Add to workout" all share it. Like an app-scoped @Singleton StateFlow holder on
// Android. Every intent writes to the DB first (WorkoutRepository) and the state is re-read from the DB, so a killed
// process comes back exactly where it was; a rest still running after a restart gets its alarm back.
package app.yeahbuddy.workout

import app.yeahbuddy.crash.CrashReporter
import app.yeahbuddy.platform.RestAlarm
import app.yeahbuddy.rules.RestPolicy
import app.yeahbuddy.rules.SetInput
import app.yeahbuddy.session.OpenWorkout
import app.yeahbuddy.units.UnitsSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.time.Clock

@Suppress("TooManyFunctions") // one intent per control on the session screen
class ActiveWorkoutStore(
    private val repo: WorkoutRepository,
    private val alarm: RestAlarm,
    private val units: UnitsSource,
    private val prefs: WorkoutPrefs,
    private val clock: Clock,
    private val crash: CrashReporter,
    private val scope: CoroutineScope = MainScope(), // app scope: this store lives as long as the app
    // M10: hears how each companion plan's start ended (the chat marks its card and tells the server).
    private val companionStarts: CompanionStartListener = CompanionStartListener.None,
) : OpenWorkout {

    /**
     * Ticks once a second (clock, rest countdown) only while something collects it; the DB is re-read on every
     * change. Loading until the first read.
     */
    val state: StateFlow<ActiveWorkoutState> =
        combine(repo.observeActive(), RestTimer.ticks(clock), units.unit) { snap, now, unit ->
            snap?.let { ActiveWorkoutState.Active(ActiveWorkoutMapper.map(it, now, unit)) } ?: ActiveWorkoutState.None
        }.stateIn(scope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), ActiveWorkoutState.Loading)

    private val _events = Channel<ActiveWorkoutEvent>(Channel.BUFFERED)

    /** One-shot events (open the session, PR medal, finish sheet, summary). Collect once, at the app shell. */
    val events: Flow<ActiveWorkoutEvent> = _events.receiveAsFlow()

    private val finishLock = Mutex()
    private val startLock = Mutex()

    /** Rest-ending writes and their alarm calls run one at a time, so a slower [scheduleAlarm] can't revive a rest. */
    private val alarmLock = Mutex()
    private var rejectedStart: PendingStart? = null

    /** The last start this store made and the workout it opened: a second tap on the same Start just opens it. */
    private var lastStart: Pair<PendingStart, String>? = null

    init {
        // After process death: a rest still ahead gets its alarm again; one that ran out meanwhile is dropped.
        launchSafely { repo.restoreRest()?.let { scheduleAlarm(it) } }
    }

    // ---- start ----

    fun startEmpty() = start(PendingStart(WorkoutSource.EMPTY))

    fun startProgram(programId: String) = start(PendingStart(WorkoutSource.PROGRAM, programId = programId))

    /** History's "Repeat" (M07 D6): the same exercises and set counts, weights from the progression rule. */
    fun startRepeat(workoutId: String) = start(PendingStart(WorkoutSource.REPEAT, fromWorkoutId = workoutId))

    /**
     * The Today card's Start for the suggested [split] (M07 D5): a visible program of it (one for the profile's
     * [location], then [level], first; null = any), else a repeat of the newest workout of it, else an empty
     * "<Split> day".
     */
    fun startToday(split: String, location: String? = null, level: String? = null) = launchSafely {
        startLock.withLock {
            val today = repo.todayStart(split, location, level)
            startLocked(PendingStart(WorkoutSource.TODAY_CARD, today.programId, null, today.fromWorkoutId, today.title))
        }
    }

    /**
     * M10: Start on the coach's plan card. Opens like any start (the shell's [ActiveWorkoutEvent.Opened]; another open
     * workout → [ActiveWorkoutEvent.AlreadyActive] and "Discard and start new" carries the plan). How it ended also
     * goes to the [CompanionStartListener]; "none of its exercises is here" goes only there (the chat says it, in its
     * own words), not to the shell.
     */
    fun startCompanionPlan(plan: CompanionPlan) =
        start(PendingStart(WorkoutSource.COMPANION, title = plan.title, companionPlan = plan))

    /** "Add to workout" (exercise detail) and "Add exercise" (session): adds to the open workout or starts one. */
    fun addExercise(exerciseId: String) = launchSafely {
        rejectedStart = null
        onStartResult(repo.addExercise(exerciseId))
    }

    /** "Discard and start new" after [ActiveWorkoutEvent.AlreadyActive]: the open workout goes, the new one starts. */
    fun onDiscardAndStartNew() = launchSafely {
        startLock.withLock {
            val pending = rejectedStart ?: return@launchSafely
            rejectedStart = null
            val result = alarmLock.withLock {
                repo.discardAndStart(
                    pending.source,
                    pending.programId,
                    pending.exerciseId,
                    pending.fromWorkoutId,
                    pending.title,
                    pending.companionPlan,
                ).also {
                    if (it is StartResult.Started) alarm.cancel()
                }
            }
            onStartResult(result, pending)
        }
    }

    // ---- the course ----

    fun onSelectExercise(workoutExerciseId: String) = launchSafely { repo.selectExercise(workoutExerciseId) }

    fun onSwapExercise(workoutExerciseId: String, newExerciseId: String) =
        launchSafely { repo.swapExercise(workoutExerciseId, newExerciseId) }

    // ---- sets ----

    /** The orange "Complete set": ticks the current exercise's next set and starts the rest. */
    fun onCompleteSet() = launchSafely {
        val snap = repo.activeSnapshot() ?: return@launchSafely
        val setId = ActiveWorkoutMapper.map(snap, nowMs(), units.unit.value).current?.nextSetId ?: return@launchSafely
        complete(setId)
    }

    /** The check on a set row: ticks it, or un-ticks a done one. */
    fun onToggleSet(setId: String) = launchSafely {
        val done = repo.activeSnapshot()?.setById(setId)?.completed_at != null
        if (!done) {
            complete(setId)
        } else {
            alarmLock.withLock { if (repo.uncompleteSet(setId)) alarm.cancel() }
        }
    }

    /** −/+ on the weight stepper: one step is 2.5 kg or 5 lb. */
    fun onWeightStep(setId: String, steps: Int) = launchSafely {
        val current = repo.activeSnapshot()?.setById(setId) ?: return@launchSafely
        repo.updateSet(setId, weightKg = SetInput.stepWeight(current.weight_kg ?: 0.0, units.unit.value, steps))
    }

    fun onRepsStep(setId: String, steps: Int) = launchSafely {
        val current = repo.activeSnapshot()?.setById(setId) ?: return@launchSafely
        repo.updateSet(setId, reps = SetInput.stepReps(current.reps?.toInt() ?: 0, steps))
    }

    /** −/+ on a time-based set: 15 s a step. */
    fun onDurationStep(setId: String, steps: Int) = launchSafely {
        val current = repo.activeSnapshot()?.setById(setId) ?: return@launchSafely
        repo.updateSet(setId, durationSeconds = SetInput.stepDuration(current.duration_seconds?.toInt() ?: 0, steps))
    }

    /** Typed on the keypad, in the user's unit ("62,5" works). Not a number → ignored. */
    fun onWeightEntered(setId: String, text: String) = launchSafely {
        SetInput.parseWeight(text, units.unit.value)?.let { repo.updateSet(setId, weightKg = it) }
    }

    fun onRepsEntered(setId: String, text: String) = launchSafely {
        SetInput.parseReps(text)?.let { repo.updateSet(setId, reps = it) }
    }

    fun onAddSet(workoutExerciseId: String) = launchSafely { repo.addSet(workoutExerciseId) }

    fun onRemoveSet(setId: String) = launchSafely {
        alarmLock.withLock {
            val restingOnIt = repo.activeSnapshot()?.session?.rest_set_id == setId
            repo.removeSet(setId)
            if (restingOnIt) alarm.cancel()
        }
    }

    // ---- rest ----

    /** The user picked this exercise's rest (remembered for next time). */
    fun onRestChange(workoutExerciseId: String, seconds: Int) =
        launchSafely { repo.setRest(workoutExerciseId, seconds) }

    fun onRestPlus() = adjustRest(RestPolicy.ADJUST_STEP_SECONDS)

    fun onRestMinus() = adjustRest(-RestPolicy.ADJUST_STEP_SECONDS)

    fun onSkipRest() = launchSafely {
        alarmLock.withLock {
            repo.skipRest()
            alarm.cancel()
        }
    }

    // ---- finish ----

    /** Finish: straight to the summary when everything is done, else the confirmation sheet first. */
    fun onFinishClicked() = launchSafely {
        val snap = repo.activeSnapshot() ?: return@launchSafely
        if (ActiveWorkoutMapper.canFinishWithoutAsking(snap)) {
            finish()
        } else {
            _events.send(
                ActiveWorkoutEvent.ConfirmFinish(ActiveWorkoutMapper.finishConfirm(snap, nowMs(), units.unit.value)),
            )
        }
    }

    fun onFinishConfirmed() = launchSafely { finish() }

    /** M06 sign-out: is a workout being logged? */
    override suspend fun isOpen(): Boolean = repo.activeSnapshot() != null

    /** M06 [Finish and sign out]: the normal finish (end time, calories, rest alarm off), but no summary screen. */
    override suspend fun finishForSignOut() = finishLock.withLock {
        if (repo.finish() != null) alarmLock.withLock { alarm.cancel() }
    }

    /** "Discard workout" (after its second confirm in the UI). */
    fun onDiscard() = launchSafely {
        val discarded = alarmLock.withLock { repo.discard().also { if (it) alarm.cancel() } }
        if (discarded) _events.send(ActiveWorkoutEvent.Discarded)
    }

    // ---- internals ----

    /** Starts run one at a time, so a double tap's second start sees what the first one opened. */
    private fun start(pending: PendingStart) = launchSafely { startLock.withLock { startLocked(pending) } }

    private suspend fun startLocked(pending: PendingStart) {
        rejectedStart = pending
        val result = repo.start(
            pending.source,
            pending.programId,
            pending.exerciseId,
            pending.fromWorkoutId,
            pending.title,
            pending.companionPlan,
        )
        onStartResult(result, pending)
    }

    private suspend fun onStartResult(result: StartResult, pending: PendingStart? = null) {
        val event = when (result) {
            is StartResult.Started -> {
                rejectedStart = null
                lastStart = pending?.let { it to result.workoutId }
                ActiveWorkoutEvent.Opened(result.workoutId, result.unavailableExercises)
            }

            // The workout this same Start just opened (a double tap): open it, don't offer to throw it away.
            is StartResult.AlreadyActive -> if (pending != null && lastStart == pending to result.workoutId) {
                rejectedStart = null
                ActiveWorkoutEvent.Opened(result.workoutId, unavailableExercises = 0)
            } else {
                ActiveWorkoutEvent.AlreadyActive(result.workoutId)
            }

            StartResult.NotFound -> {
                rejectedStart = null
                ActiveWorkoutEvent.NotFound
            }
        }
        val plan = pending?.companionPlan
        if (plan != null) companionStarts.onCompanionStart(plan.cardId, companionResult(event))
        if (plan == null || event != ActiveWorkoutEvent.NotFound) _events.send(event)
    }

    private fun companionResult(event: ActiveWorkoutEvent): CompanionStartResult = when (event) {
        is ActiveWorkoutEvent.Opened -> CompanionStartResult.Started(event.workoutId)
        is ActiveWorkoutEvent.AlreadyActive -> CompanionStartResult.AlreadyActive
        else -> CompanionStartResult.NotFound
    }

    private suspend fun complete(setId: String) {
        val result = repo.completeSet(setId) ?: return // already done: a double tap does nothing twice
        val unit = units.unit.value
        result.pr?.let { pr ->
            _events.send(
                ActiveWorkoutEvent.PrAchieved(
                    setId = setId,
                    exerciseName = result.exerciseName,
                    kind = pr.kind,
                    label = PrText.label(pr.kind, result.set, unit),
                    value = PrText.value(result.set, result.timeBased, unit),
                ),
            )
        }
        result.restEndsAtMs?.let { scheduleAlarm(it) } ?: alarmLock.withLock { alarm.cancel() }
    }

    private fun adjustRest(bySeconds: Int) = launchSafely {
        repo.adjustRest(bySeconds)?.let { scheduleAlarm(it) } ?: alarmLock.withLock { alarm.cancel() }
    }

    private suspend fun finish() = finishLock.withLock {
        when (val result = repo.finish()) {
            is FinishResult.Finished -> {
                alarmLock.withLock { alarm.cancel() }
                prefs.onWorkoutFinished()
                val prompt = prefs.notificationPromptDue()
                if (prompt) prefs.onNotificationPromptShown() // asked once, after the first workout
                _events.send(ActiveWorkoutEvent.Finished(result.workoutId, prompt))
            }

            FinishResult.Discarded -> {
                alarmLock.withLock { alarm.cancel() }
                _events.send(ActiveWorkoutEvent.Discarded)
            }

            null -> Unit // already finished (double tap)
        }
    }

    /**
     * The lock-screen alert says what comes next: "Next: Barbell row, 80 kg × 8". Only for the rest still in the DB: a
     * Skip, ±15 s or un-tick that landed meanwhile already set (or cancelled) the alarm for what's there now.
     */
    private suspend fun scheduleAlarm(endsAtMs: Long) = alarmLock.withLock {
        val snap = repo.activeSnapshot()?.takeIf { it.session?.rest_ends_at == endsAtMs } ?: return@withLock
        val body = ActiveWorkoutMapper.nextText(snap, units.unit.value) ?: (snap.workout.title ?: REST_DONE)
        alarm.schedule(endsAtMs, REST_DONE, body)
    }

    private fun nowMs() = clock.now().toEpochMilliseconds()

    private fun ActiveSnapshot.setById(setId: String) = exercises.firstNotNullOfOrNull { e ->
        e.sets.firstOrNull {
            it.id ==
                setId
        }
    }

    /** Intents never crash the app: a failed write is reported and the screen keeps showing the DB's state. */
    @Suppress("TooGenericExceptionCaught") // boundary: an intent's failure must not take the app scope down
    private fun launchSafely(block: suspend () -> Unit) {
        scope.launch {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                crash.record(e)
            }
        }
    }

    private data class PendingStart(
        val source: WorkoutSource,
        val programId: String? = null,
        val exerciseId: String? = null,
        val fromWorkoutId: String? = null, // a repeat's source workout
        val title: String? = null, // the Today card's "<Split> day"
        val companionPlan: CompanionPlan? = null, // M10: the chat's plan card
    )

    private companion object {
        const val STOP_TIMEOUT_MS = 5_000L // survives a rotation without re-reading
        const val REST_DONE = "Rest done"
    }
}
