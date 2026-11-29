// What the session screen, the rest panel and the mini bar show (s-active-session, s-rest-timer, s-finish), already
// display-ready ("Exercise 3 of 6 · set 3 of 4", "Last time 77.5 × 8 · try 80 × 8", "1:12"), so Compose and SwiftUI
// only lay it out. Built by ActiveWorkoutMapper from one DB snapshot + the clock + the user's unit.
package app.yeahbuddy.workout

import app.yeahbuddy.db.Workout_set
import app.yeahbuddy.rules.LoggedSet
import app.yeahbuddy.rules.NextTarget
import app.yeahbuddy.rules.PrKind
import app.yeahbuddy.rules.SetKind
import app.yeahbuddy.rules.Volume
import app.yeahbuddy.units.WeightFormat
import app.yeahbuddy.units.WeightUnit

sealed interface ActiveWorkoutState {
    /** Reading the DB (first frame only). */
    data object Loading : ActiveWorkoutState

    /** No workout open: no mini bar, Start buttons start one. */
    data object None : ActiveWorkoutState

    data class Active(val session: ActiveSession) : ActiveWorkoutState
}

data class ActiveSession(
    val workoutId: String,
    /** "Pull day" (the program's name) or "Workout". */
    val title: String,
    /** The workout's split (push, pull, …) for the course colour; null = none. */
    val split: String?,
    val startedAtMs: Long,
    /** The session clock: "24:18". */
    val elapsed: String,
    val course: List<CourseStep>,
    /** Null only for an empty workout with no exercise yet (the UI shows "Add exercise"). */
    val current: CurrentExercise?,
    /** Null = no rest running. */
    val rest: RestState?,
    val miniBar: MiniBar,
    val completedSets: Int,
    val unitSymbol: String,
)

/** One numbered circle of the course strip. */
data class CourseStep(
    val workoutExerciseId: String,
    val number: Int,
    val name: String,
    /** Every set of it is done. */
    val done: Boolean,
    val current: Boolean,
)

data class CurrentExercise(
    val workoutExerciseId: String,
    val exerciseId: String,
    val name: String,
    /** "Exercise 3 of 6 · set 3 of 4". */
    val position: String,
    /** "Last time 77.5 × 8 · try 80 × 8"; null the first time. */
    val hint: String?,
    /** Cardio / holds: a duration stepper instead of kg and reps. */
    val timeBased: Boolean,
    val restSeconds: Int,
    val sets: List<SetRow>,
    /** The set the steppers and "Complete set" act on; null = all done. */
    val nextSetId: String?,
) {
    val next: SetRow? get() = sets.firstOrNull { it.setId == nextSetId }
}

data class SetRow(
    val setId: String,
    val number: Int,
    /** The same set last session: "77.5 × 8"; null = none. */
    val previous: String?,
    val weightKg: Double?,
    /** "80" in the user's unit, "" when not set yet. */
    val weight: String,
    val reps: Int?,
    /** "8", "" when not set yet. */
    val repsText: String,
    val durationSeconds: Int?,
    /** "0:45" for a time-based set, "" otherwise. */
    val duration: String,
    val kind: SetKind,
    val completed: Boolean,
    val isPr: Boolean,
)

data class RestState(
    /** The set whose rest this is. */
    val setId: String,
    val endsAtMs: Long,
    val totalSeconds: Int,
    val remainingSeconds: Int,
    /** "1:12". */
    val remaining: String,
    /** "Rest · set 4 of 4 next" / "Rest · Lat pulldown next" / "Rest". */
    val title: String,
    /** "Next: Barbell row, 80 kg × 8"; null when nothing is left. Also the lock-screen alert's text. */
    val next: String?,
)

/** The 64 dp bar above the tabs while a workout is open. */
data class MiniBar(val title: String, val subtitle: String)

/** The "Finish workout?" sheet (s-finish). */
data class FinishConfirm(
    /** "5 of 6 exercises done." */
    val exercisesDone: String,
    /** "Two sets of hammer curl aren’t logged and won’t be saved."; null = nothing is lost. */
    val lost: String?,
    val elapsed: String,
    /** "16" + "sets". */
    val sets: StatValue,
    /** "8,920" + "kg". */
    val volume: StatValue,
    /** Nothing is logged: finishing throws the workout away. */
    val discards: Boolean,
)

/** A number and what it counts, kept apart so a screen can set the number in numerals and the label under it. */
data class StatValue(val value: String, val label: String) {
    /** Both on one line: "16 sets", "8,920 kg". */
    val text: String get() = "$value $label"

    companion object {
        /** "8,920" + "kg": a volume in the live unit. */
        fun volume(kg: Double, unit: WeightUnit): StatValue =
            StatValue(WeightFormat.volumeNumber(kg, unit), unit.symbol)
    }
}

sealed interface ActiveWorkoutEvent {
    /** A workout was started or an exercise added: open the full-screen session. */
    data class Opened(val workoutId: String, val unavailableExercises: Int) : ActiveWorkoutEvent

    /** Start was tapped while a workout is open: ask "Resume / Discard and start new". */
    data class AlreadyActive(val workoutId: String) : ActiveWorkoutEvent

    /** The program or exercise to start isn't on this phone any more. */
    data object NotFound : ActiveWorkoutEvent

    /** The set just ticked is a personal record: medal + haptic. Once per set. */
    data class PrAchieved(
        val setId: String,
        val exerciseName: String,
        val kind: PrKind,
        /** "Heaviest weight", "Most reps at 80 kg", … */
        val label: String,
        /** "82.5 kg × 8" / "1:30". */
        val value: String,
    ) : ActiveWorkoutEvent

    /** Finish was tapped with work left (or nothing done): show the sheet. */
    data class ConfirmFinish(val confirm: FinishConfirm) : ActiveWorkoutEvent

    /** Saved: show the summary. [showNotificationPrompt] = ask for rest-timer notifications now (first workout). */
    data class Finished(val workoutId: String, val showNotificationPrompt: Boolean) : ActiveWorkoutEvent

    /** The workout was thrown away (Discard, or Finish with nothing logged). */
    data object Discarded : ActiveWorkoutEvent
}

internal object ActiveWorkoutMapper {
    private const val MS_PER_SECOND = 1000L
    private const val DEFAULT_TITLE = "Workout"

    fun map(snap: ActiveSnapshot, nowMs: Long, unit: WeightUnit): ActiveSession {
        val exercises = snap.exercises
        val currentId = snap.session?.current_workout_exercise_id?.takeIf { id -> exercises.any { it.row.id == id } }
            ?: exercises.firstOrNull { e -> e.sets.any { it.completed_at == null } }?.row?.id
            ?: exercises.lastOrNull()?.row?.id
        val currentIndex = exercises.indexOfFirst { it.row.id == currentId }
        val current = exercises.getOrNull(currentIndex)?.let { currentExercise(it, currentIndex, exercises.size, unit) }
        val elapsed = WorkoutText.elapsed((nowMs - snap.workout.started_at) / MS_PER_SECOND)
        val title = snap.workout.title ?: DEFAULT_TITLE
        val rest = rest(snap, nowMs, current, unit)
        return ActiveSession(
            workoutId = snap.workout.id,
            title = title,
            split = exercises.firstNotNullOfOrNull { it.facts.split },
            startedAtMs = snap.workout.started_at,
            elapsed = elapsed,
            course = exercises.mapIndexed { i, e ->
                CourseStep(e.row.id, i + 1, e.row.exercise_name, e.isDone(), e.row.id == currentId)
            },
            current = current,
            rest = rest,
            miniBar = miniBar(title, elapsed, current, rest),
            completedSets = exercises.sumOf { e -> e.sets.count { it.completed_at != null } },
            unitSymbol = unit.symbol,
        )
    }

    fun finishConfirm(snap: ActiveSnapshot, nowMs: Long, unit: WeightUnit): FinishConfirm {
        val done = snap.exercises.flatMap { e -> e.sets.filter { it.completed_at != null } }
        val planned = snap.exercises.map { e -> e to e.sets.count { it.completed_at == null } }.filter { it.second > 0 }
        val leftSets = planned.sumOf { it.second }
        val lost = when {
            leftSets == 0 -> null

            planned.size == 1 ->
                "${WorkoutText.count(leftSets, "set")} of ${planned.single().first.row.exercise_name.lowercase()} " +
                    "${if (leftSets == 1) "isn’t" else "aren’t"} logged and won’t be saved."

            else -> "${WorkoutText.count(leftSets, "set")} aren’t logged and won’t be saved."
        }
        val exercisesDone = snap.exercises.count { e -> e.sets.any { it.completed_at != null } }
        return FinishConfirm(
            exercisesDone = "$exercisesDone of ${snap.exercises.size} exercises done.",
            lost = lost,
            elapsed = WorkoutText.elapsed((nowMs - snap.workout.started_at) / MS_PER_SECOND),
            sets = StatValue(done.size.toString(), if (done.size == 1) "set" else "sets"),
            volume = StatValue.volume(Volume.totalKg(done.map(WorkoutRows::loggedSet)), unit),
            discards = done.isEmpty(),
        )
    }

    /** Nothing left to do and something done: Finish needs no confirmation. */
    fun canFinishWithoutAsking(snap: ActiveSnapshot): Boolean {
        val sets = snap.exercises.flatMap { it.sets }
        return sets.isNotEmpty() && sets.all { it.completed_at != null }
    }

    /** "Next: Barbell row, 80 kg × 8": the next planned set in course order from the current exercise. */
    fun nextText(snap: ActiveSnapshot, unit: WeightUnit): String? {
        val currentId = snap.session?.current_workout_exercise_id
        val start = snap.exercises.indexOfFirst { it.row.id == currentId }.coerceAtLeast(0)
        val ordered = snap.exercises.drop(start) + snap.exercises.take(start)
        for (e in ordered) {
            val set = e.sets.firstOrNull { it.completed_at == null } ?: continue
            return "Next: ${e.row.exercise_name}, ${plannedText(set, e.facts.timeBased, unit)}"
        }
        return null
    }

    private fun currentExercise(e: SnapshotExercise, index: Int, count: Int, unit: WeightUnit): CurrentExercise {
        val previousWork = e.previous.filter { it.isWork }
        val next = e.sets.firstOrNull { it.completed_at == null }
        val setNumber = next?.let { e.sets.indexOf(it) + 1 } ?: e.sets.size
        return CurrentExercise(
            workoutExerciseId = e.row.id,
            exerciseId = e.row.exercise_id,
            name = e.row.exercise_name,
            position = "Exercise ${index + 1} of $count · set $setNumber of ${e.sets.size}",
            hint = hint(previousWork, e.target, e.facts.timeBased, unit),
            timeBased = e.facts.timeBased,
            restSeconds = e.row.rest_seconds?.toInt() ?: 0,
            sets = e.sets.mapIndexed { i, set -> row(set, i, previousWork.getOrNull(i), e.facts.timeBased, unit) },
            nextSetId = next?.id,
        )
    }

    private fun row(set: Workout_set, index: Int, previous: LoggedSet?, timeBased: Boolean, unit: WeightUnit) = SetRow(
        setId = set.id,
        number = index + 1,
        previous = previous?.let { WorkoutText.set(it, unit, timeBased) },
        weightKg = set.weight_kg,
        weight = set.weight_kg?.let { WeightFormat.number(it, unit) } ?: "",
        reps = set.reps?.toInt(),
        repsText = set.reps?.toString() ?: "",
        durationSeconds = set.duration_seconds?.toInt(),
        duration = if (timeBased) WorkoutText.minutesSeconds(set.duration_seconds ?: 0) else "",
        kind = SetKind.fromDb(set.kind),
        completed = set.completed_at != null,
        isPr = set.is_pr,
    )

    /** "Last time 77.5 × 8 · try 80 × 8": last session's top set and what to aim for. */
    private fun hint(previous: List<LoggedSet>, target: NextTarget, timeBased: Boolean, unit: WeightUnit): String? {
        val top = previous.maxWithOrNull(compareBy({ it.weightKg }, { it.reps })) ?: return null
        val weight = target.weightKg
        return when {
            timeBased -> "Last time ${WorkoutText.minutesSeconds(previous.maxOf { it.durationSeconds ?: 0 }.toLong())}"

            weight == null -> "Last time ${WorkoutText.set(top, unit, false)}"

            else -> "Last time ${WorkoutText.set(top, unit, false)} · " +
                "try ${WorkoutText.set(LoggedSet(weight, target.reps), unit, false)}"
        }
    }

    private fun rest(snap: ActiveSnapshot, nowMs: Long, current: CurrentExercise?, unit: WeightUnit): RestState? {
        val (session, ends) = snap.session?.let { s -> s.rest_ends_at?.takeIf { it > nowMs }?.let { s to it } }
            ?: return null
        val remaining = ((ends - nowMs + MS_PER_SECOND - 1) / MS_PER_SECOND).toInt()
        val total = ((ends - (session.rest_started_at ?: nowMs)) / MS_PER_SECOND).toInt().coerceAtLeast(remaining)
        val title = when {
            current?.next != null -> "Rest · set ${current.next!!.number} of ${current.sets.size} next"

            else -> snap.exercises.firstOrNull { e -> e.sets.any { it.completed_at == null } }
                ?.let { "Rest · ${it.row.exercise_name} next" } ?: "Rest"
        }
        return RestState(
            setId = session.rest_set_id.orEmpty(),
            endsAtMs = ends,
            totalSeconds = total,
            remainingSeconds = remaining,
            remaining = WorkoutText.minutesSeconds(remaining.toLong()),
            title = title,
            next = nextText(snap, unit),
        )
    }

    private fun miniBar(title: String, elapsed: String, current: CurrentExercise?, rest: RestState?): MiniBar {
        val setOf = current?.let { c -> c.next?.let { "set ${it.number} of ${c.sets.size}" } }
        return when {
            rest != null -> MiniBar(
                "Rest ${rest.remaining}",
                listOfNotNull(current?.name, setOf?.let { "$it next" }).joinToString(" · ").ifEmpty { title },
            )

            else -> MiniBar(
                "$title $elapsed",
                listOfNotNull(current?.name, setOf).joinToString(" · ").ifEmpty {
                    title
                },
            )
        }
    }

    private fun plannedText(set: Workout_set, timeBased: Boolean, unit: WeightUnit): String = when {
        timeBased -> WorkoutText.minutesSeconds(set.duration_seconds ?: 0)
        set.weight_kg == null || set.weight_kg == 0.0 -> "× ${set.reps ?: 0}"
        else -> WorkoutText.setWithUnit(set.weight_kg, set.reps?.toInt() ?: 0, unit)
    }

    private fun SnapshotExercise.isDone() = sets.isNotEmpty() && sets.all { it.completed_at != null }
}

/** Labels for a record, shared by the PR celebration and the summary. */
internal object PrText {
    fun label(kind: PrKind, set: LoggedSet, unit: WeightUnit): String = when (kind) {
        PrKind.MAX_WEIGHT -> "Heaviest weight"
        PrKind.E1RM -> "Best estimated 1-rep max"
        PrKind.MAX_REPS_AT_WEIGHT -> "Most reps at ${WeightFormat.withUnit(set.weightKg, unit)}"
        PrKind.MAX_DURATION -> "Longest time"
    }

    fun value(set: LoggedSet, timeBased: Boolean, unit: WeightUnit): String = if (timeBased) {
        WorkoutText.minutesSeconds((set.durationSeconds ?: 0).toLong())
    } else {
        WorkoutText.setWithUnit(set.weightKg, set.reps, unit)
    }
}
