// History detail (s-history-detail): one finished workout — its stats, exercises and sets ("72.5 kg × 8", PR marked) —
// with "Repeat this workout" (D6) and ⋯ › Delete (D4, after a confirm). Live: a delete here or by a sync pull turns
// the state Closed and the screen goes back. Reuses the finish summary's mapping (same totals and PR rules), but the
// calorie tip is always the generic one: the body weight is never read here (an old workout's estimate was made with
// whatever weight was known then).
package app.yeahbuddy.history

import app.yeahbuddy.rules.FinishedWorkout
import app.yeahbuddy.rules.StatSet
import app.yeahbuddy.rules.TrainingStats
import app.yeahbuddy.units.UnitsSource
import app.yeahbuddy.units.WeightUnit
import app.yeahbuddy.workout.ActiveWorkoutStore
import app.yeahbuddy.workout.StatValue
import app.yeahbuddy.workout.SummaryMapper
import app.yeahbuddy.workout.SummaryPr
import app.yeahbuddy.workout.SummarySetLine
import app.yeahbuddy.workout.WorkoutRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

sealed interface HistoryDetailState {
    data object Loading : HistoryDetailState

    /** Not on this phone any more (deleted here or on another phone, or never finished): the UI goes back. */
    data object Closed : HistoryDetailState

    /** [confirmingDelete]: show "Delete this workout?" (Delete / Cancel). */
    data class Content(val detail: HistoryDetail, val confirmingDelete: Boolean = false) : HistoryDetailState
}

data class HistoryDetail(
    val workoutId: String,
    /** "Push day": the workout's title, else "<Split> day", else "Workout" (same as the history row). */
    val title: String,
    /** push | pull | legs …; null = no clear split. */
    val split: String?,
    /** The platform formats "Tue 10 Nov · 07:12" in the user's time zone. */
    val startedAtMs: Long,
    /** "58" + "min". */
    val duration: StatValue,
    /** "8,460" + "kg" (live unit). */
    val volume: StatValue,
    /** How many records this workout set (one per exercise at most); the stat row says "1 record". */
    val records: Int,
    /** "18" + "sets · 6 exercises". */
    val counts: StatValue,
    /** "~310" + "kcal"; null when nothing could be estimated. */
    val calories: StatValue?,
    /** The generic info tip next to the calories (never about the body weight). */
    val caloriesTip: String,
    val exercises: List<HistoryExercise>,
    val prs: List<SummaryPr>,
)

/** One exercise with its completed sets, in the order done. */
data class HistoryExercise(
    val workoutExerciseId: String,
    val name: String,
    val split: String?,
    val sets: List<SummarySetLine>,
)

class HistoryDetailStore(
    private val history: HistoryRepository,
    private val workouts: WorkoutRepository,
    private val activeWorkout: ActiveWorkoutStore,
    private val units: UnitsSource,
    private val scope: CoroutineScope = MainScope(), // Android passes viewModelScope; iOS uses the default
) {
    private val _state = MutableStateFlow<HistoryDetailState>(HistoryDetailState.Loading)
    val state: StateFlow<HistoryDetailState> = _state.asStateFlow()
    private var job: Job? = null
    private var workoutId: String? = null

    /** Opens [workoutId] and follows it (a sync pull or a delete updates or closes the screen). */
    fun show(workoutId: String) {
        job?.cancel()
        this.workoutId = workoutId
        _state.value = HistoryDetailState.Loading
        job = scope.launch {
            combine(history.detail(workoutId), units.unit) { snap, unit -> snap?.let { HistoryDetails.map(it, unit) } }
                .collect { detail ->
                    _state.update { current ->
                        if (detail == null) {
                            HistoryDetailState.Closed
                        } else {
                            HistoryDetailState.Content(
                                detail,
                                (current as? HistoryDetailState.Content)?.confirmingDelete == true,
                            )
                        }
                    }
                }
        }
    }

    /** "Repeat this workout": a new session with the same exercises and set counts (ActiveWorkoutStore's events). */
    fun repeat() {
        workoutId?.let(activeWorkout::startRepeat)
    }

    /** ⋯ › Delete: ask first. */
    fun delete() = setConfirming(true)

    fun cancelDelete() = setConfirming(false)

    /**
     * The confirm's Delete: tombstones it (synced, PRs recomputed); the live read then closes the screen. Started at
     * once and not cancellable, so a screen closed right after the tap (iOS's [close]) can't lose a confirmed delete.
     */
    fun confirmDelete() {
        val id = workoutId ?: return
        setConfirming(false)
        scope.launch(start = CoroutineStart.UNDISPATCHED) { withContext(NonCancellable) { workouts.deleteWorkout(id) } }
    }

    /** iOS calls this when the screen goes away (Android's viewModelScope cancels itself). */
    fun close() = scope.cancel()

    private fun setConfirming(confirming: Boolean) = _state.update {
        (it as? HistoryDetailState.Content)?.copy(confirmingDelete = confirming) ?: it
    }
}

internal object HistoryDetails {
    fun map(detail: HistoryDetailSnapshot, unit: WeightUnit): HistoryDetail {
        val snap = detail.summary
        val summary = SummaryMapper.map(snap, unit, SummaryMapper.GENERIC_TIP)
        val logged = snap.exercises.filter { e -> e.sets.any { it.completed_at != null } }
        // The split the same way as the list row and the Today strip: the program's split, else the tags' majority.
        val tagged = FinishedWorkout(
            id = snap.workout.id,
            startedAtMs = snap.workout.started_at,
            endedAtMs = snap.workout.ended_at ?: snap.workout.started_at,
            title = snap.workout.title,
            programSplit = detail.programSplit,
            caloriesEst = null,
            sets = logged.flatMap { e ->
                e.sets.filter { it.completed_at != null }.map { StatSet(e.row.exercise_id, pplTag = e.facts.split) }
            },
        )
        val split = TrainingStats.workoutSplit(tagged)
        return HistoryDetail(
            workoutId = snap.workout.id,
            title = HistoryEntries.title(snap.workout.title, split),
            split = split,
            startedAtMs = snap.workout.started_at,
            duration = summary.duration,
            volume = summary.volume,
            records = summary.prs.size,
            counts = summary.counts,
            calories = summary.calories,
            caloriesTip = summary.caloriesTip,
            exercises = logged.map { e ->
                HistoryExercise(e.row.id, e.row.exercise_name, e.facts.split, SummaryMapper.setLines(e, unit))
            },
            prs = summary.prs,
        )
    }
}
