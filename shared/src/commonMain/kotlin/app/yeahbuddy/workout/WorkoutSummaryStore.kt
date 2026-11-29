// The finish summary (s-summary): one store per summary screen. Reads the finished workout from the DB, so it also
// works after a restart. PRs are worked out again against what came before this workout (same rules as the live
// celebration), so the screen can say "previous best 80 kg × 8".
package app.yeahbuddy.workout

import app.yeahbuddy.ai.AiRouter
import app.yeahbuddy.rules.LoggedSet
import app.yeahbuddy.rules.PrDetector
import app.yeahbuddy.rules.PrHit
import app.yeahbuddy.rules.PrKind
import app.yeahbuddy.rules.Volume
import app.yeahbuddy.units.BodyWeightSource
import app.yeahbuddy.units.UnitsSource
import app.yeahbuddy.units.WeightUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.time.Clock

sealed interface WorkoutSummaryState {
    data object Loading : WorkoutSummaryState

    /** Not on this phone (or not finished): the UI just closes. */
    data object NotFound : WorkoutSummaryState

    data class Content(val summary: WorkoutSummary) : WorkoutSummaryState
}

data class WorkoutSummary(
    val workoutId: String,
    /** "Pull day complete". */
    val title: String,
    /** The platform formats the date ("Mon 16 Nov") in the user's time zone. */
    val startedAtMs: Long,
    /** "52" + "min". */
    val duration: StatValue,
    val course: List<CourseStep>,
    /** At most one per exercise: its best record of the day. */
    val prs: List<SummaryPr>,
    /** "9,840" + "kg". */
    val volume: StatValue,
    /** "18" + "sets · 6 exercises". */
    val counts: StatValue,
    /** "~310" + "kcal"; null when nothing could be estimated. Always shown as "estimated". */
    val calories: StatValue?,
    /** The info tip next to the calories. */
    val caloriesTip: String,
    /** M10: one line written by the phone's own model; null = none (no model, too slow, or it failed its checks). */
    val summaryLine: String? = null,
) {
    /** Show [summaryLine] with its caption [SUMMARY_LINE_CAPTION] (M10 D20). */
    val showSummaryLine: Boolean get() = summaryLine != null

    companion object {
        const val SUMMARY_LINE_CAPTION = "Written on your phone"
    }
}

data class SummaryPr(
    val exerciseName: String,
    val kind: PrKind,
    /** "Heaviest weight". */
    val label: String,
    /** "82.5 kg × 8". */
    val value: String,
    /** "previous best 80 kg × 8"; the platform adds "on 2 Nov" from [previousAtMs]. */
    val previousBest: String?,
    val previousAtMs: Long?,
)

class WorkoutSummaryStore(
    private val repo: WorkoutRepository,
    private val units: UnitsSource,
    private val bodyWeight: BodyWeightSource,
    private val scope: CoroutineScope = MainScope(), // Android passes viewModelScope; iOS uses the default
    private val clock: Clock = Clock.System, // Koin passes the app clock; last, so existing callers keep compiling
    private val ai: AiRouter? = null, // M10: the on-device summary line; null = never shown
) {
    private val _state = MutableStateFlow<WorkoutSummaryState>(WorkoutSummaryState.Loading)
    val state: StateFlow<WorkoutSummaryState> = _state.asStateFlow()
    private var job: Job? = null

    fun show(workoutId: String) {
        job?.cancel()
        _state.value = WorkoutSummaryState.Loading
        job = scope.launch {
            val snap = repo.summary(workoutId)
            val summary = snap?.let { SummaryMapper.map(it, units.unit.value, caloriesTip(it)) }
            _state.value = summary?.let { WorkoutSummaryState.Content(it) } ?: WorkoutSummaryState.NotFound
            // The screen shows at once; the line joins it when the phone wrote one (at most 3 s later).
            val line = summary?.let { ai?.workoutSummaryLine(it) } ?: return@launch
            _state.value = WorkoutSummaryState.Content(summary.copy(summaryLine = line))
        }
    }

    /** iOS calls this when the screen goes away (Android's viewModelScope cancels itself). */
    fun close() = scope.cancel()

    /**
     * The body weight said now is only what the estimate used for a workout that just ended; an older one (opened
     * again later, the weight may have changed since) gets the generic tip and the body weight isn't read at all.
     */
    private fun caloriesTip(snap: SummarySnapshot): String {
        val endedAt = snap.workout.ended_at ?: snap.workout.started_at
        val fresh = clock.now().toEpochMilliseconds() - endedAt <= SummaryMapper.FRESH_TIP_MS
        return when {
            !fresh -> SummaryMapper.GENERIC_TIP
            bodyWeight.bodyWeightKg() == null -> SummaryMapper.ASSUMED_WEIGHT_TIP
            else -> SummaryMapper.WEIGHT_TIP
        }
    }
}

/** One completed set of a finished workout as history detail lists it: "1  72.5 kg × 8  PR". */
data class SummarySetLine(
    val setId: String,
    /** 1, 2, 3 … in the order the sets were done. */
    val number: Int,
    /** "72.5 kg × 8", "× 12" (bodyweight), "0:45" (a hold). */
    val text: String,
    val isWarmup: Boolean,
    /** The set that holds the exercise's record of the day (at most one per exercise, like the summary). */
    val isPr: Boolean,
)

internal object SummaryMapper {
    private const val MS_PER_MINUTE = 60_000L
    const val ASSUMED_WEIGHT_TIP = "Based on 70 kg — add your weight in Profile for a better estimate"
    const val WEIGHT_TIP = "Estimated from your body weight, the exercises and the time"

    /** For a workout seen again later (history): never mentions the body weight. */
    const val GENERIC_TIP = "Estimated from the exercises and the time — not measured"

    /** How long after it ended a workout's summary may still speak of the current body weight. */
    const val FRESH_TIP_MS = 60 * 60_000L

    /** The completed sets of [exercise] in the order they were done, the one holding its best record marked. */
    fun setLines(exercise: SummaryExercise, unit: WeightUnit): List<SummarySetLine> {
        val prSetId = bestPr(listOf(exercise), unit)?.second
        val done = exercise.sets.filter {
            it.completed_at != null
        }.sortedWith(compareBy({ it.completed_at }, { it.id }))
        return done.mapIndexed { i, row ->
            val set = WorkoutRows.loggedSet(row)
            SummarySetLine(
                setId = row.id,
                number = i + 1,
                text = when {
                    exercise.facts.timeBased -> WorkoutText.minutesSeconds((set.durationSeconds ?: 0).toLong())

                    set.weightKg == 0.0 -> "× ${set.reps}"

                    // bodyweight, or a weight never typed
                    else -> WorkoutText.setWithUnit(set.weightKg, set.reps, unit)
                },
                isWarmup = !set.isWork,
                isPr = row.id == prSetId,
            )
        }
    }

    /** Whole minutes from start to end (the summary, the detail and the history row); never negative. */
    fun minutes(startedAtMs: Long, endedAtMs: Long): Long = (endedAtMs - startedAtMs).coerceAtLeast(0) / MS_PER_MINUTE

    fun map(snap: SummarySnapshot, unit: WeightUnit, caloriesTip: String): WorkoutSummary {
        val logged = snap.exercises.filter { e -> e.sets.any { it.completed_at != null } }
        val done = logged.flatMap { e -> e.sets.filter { it.completed_at != null } }
        val minutes = minutes(snap.workout.started_at, snap.workout.ended_at ?: snap.workout.started_at)
        return WorkoutSummary(
            workoutId = snap.workout.id,
            title = "${snap.workout.title ?: "Workout"} complete",
            startedAtMs = snap.workout.started_at,
            duration = StatValue(minutes.toString(), "min"),
            course = logged.mapIndexed { i, e -> CourseStep(e.row.id, i + 1, e.row.exercise_name, true, false) },
            prs = logged.groupBy { it.row.exercise_id }.values.mapNotNull { bestPr(it, unit)?.first },
            volume = StatValue.volume(Volume.totalKg(done.map(WorkoutRows::loggedSet)), unit),
            counts = StatValue(
                done.size.toString(),
                "${if (done.size == 1) "set" else "sets"} · ${WorkoutText.count(logged.size, "exercise")}",
            ),
            calories = snap.workout.calories_est?.let { StatValue("~$it", "kcal") },
            caloriesTip = caloriesTip,
        )
    }

    /**
     * Replays the exercise's sets in the order they were done; keeps the top record (by kind priority, then value),
     * with the id of the set that holds it.
     */
    private fun bestPr(rows: List<SummaryExercise>, unit: WeightUnit): Pair<SummaryPr, String>? {
        val first = rows.first()
        val before = first.baseline.map { it.first }
        val earlier = mutableListOf<LoggedSet>()
        var best: Triple<PrHit, LoggedSet, String>? = null
        rows.flatMap {
            it.sets
        }.filter { it.completed_at != null && WorkoutRows.weightKnown(it.weight_kg, first.facts) }
            .sortedWith(compareBy({ it.completed_at }, { it.id }))
            .forEach { row ->
                val set = WorkoutRows.loggedSet(row)
                PrDetector.detect(set, before + earlier).firstOrNull()?.let { hit ->
                    if (beats(hit, best?.first)) best = Triple(hit, set, row.id)
                }
                earlier += set
            }
        val (hit, set, setId) = best ?: return null
        val previous = previousBest(hit.kind, set, first.baseline)
        return SummaryPr(
            exerciseName = first.row.exercise_name,
            kind = hit.kind,
            label = PrText.label(hit.kind, set, unit),
            value = PrText.value(set, first.facts.timeBased, unit),
            previousBest = previous?.let { "previous best ${PrText.value(it.first, first.facts.timeBased, unit)}" },
            previousAtMs = previous?.second,
        ) to setId
    }

    /** A higher-priority kind wins; within a kind, the bigger value. */
    private fun beats(hit: PrHit, current: PrHit?): Boolean = when {
        current == null -> true
        hit.kind != current.kind -> hit.kind.ordinal < current.kind.ordinal
        else -> hit.value > current.value
    }

    private fun previousBest(
        kind: PrKind,
        set: LoggedSet,
        baseline: List<Pair<LoggedSet, Long>>,
    ): Pair<LoggedSet, Long>? {
        val work = baseline.filter { it.first.isWork }
        return when (kind) {
            PrKind.MAX_WEIGHT -> work.maxWithOrNull(compareBy({ it.first.weightKg }, { it.first.reps }))

            PrKind.E1RM -> work.maxByOrNull { PrDetector.e1rm(it.first.weightKg, it.first.reps) ?: 0.0 }

            PrKind.MAX_REPS_AT_WEIGHT -> work.filter { abs(it.first.weightKg - set.weightKg) <= SAME_WEIGHT_KG }
                .maxByOrNull { it.first.reps }

            PrKind.MAX_DURATION -> work.maxByOrNull { it.first.durationSeconds ?: 0 }
        }
    }

    private const val SAME_WEIGHT_KG = 0.01
}
