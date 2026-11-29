// State holder for one exercise (s-exercise-detail). One instance per detail pane: on a wide window the pane stays
// and show(id) swaps the exercise; on a phone each pushed screen gets its own store. Since M05 it also shows the
// user's own "Last time … · Best …" and has "Add to workout".
package app.yeahbuddy.catalog

import app.yeahbuddy.workout.ActiveWorkoutStore
import app.yeahbuddy.workout.ExerciseHistory
import app.yeahbuddy.workout.WorkoutRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch

sealed interface ExerciseDetailState {
    /** Nothing picked yet (wide window, empty detail pane) or still reading. */
    data object Loading : ExerciseDetailState

    /** [history] is empty the first time (the UI hides the "Last time" line). */
    data class Content(val exercise: ExerciseDetail, val history: ExerciseHistory = NO_HISTORY) : ExerciseDetailState

    /** It was hidden by an admin (or never existed): the UI goes back to the list. */
    data object NotFound : ExerciseDetailState
}

private val NO_HISTORY = ExerciseHistory(lastTime = null, best = null)

class ExerciseDetailStore(
    private val repo: CatalogRepository,
    private val scope: CoroutineScope = MainScope(), // Android passes viewModelScope; iOS uses the default
    /** Null (older callers) = no history line. */
    private val workouts: WorkoutRepository? = null,
    /** Null (older callers) = "Add to workout" does nothing. */
    private val activeWorkout: ActiveWorkoutStore? = null,
) {
    private val _state = MutableStateFlow<ExerciseDetailState>(ExerciseDetailState.Loading)
    val state: StateFlow<ExerciseDetailState> = _state.asStateFlow()

    private var shownId: String? = null
    private var job: Job? = null

    /** Shows [exerciseId] and keeps it live (an admin edit arriving with a refresh updates the open screen). */
    fun show(exerciseId: String) {
        if (exerciseId == shownId) return
        shownId = exerciseId
        job?.cancel()
        _state.value = ExerciseDetailState.Loading
        job = scope.launch {
            val history = workouts?.observeHistory(exerciseId) ?: flowOf(NO_HISTORY)
            combine(repo.observeExercise(exerciseId), history) { detail, past ->
                detail?.let { ExerciseDetailState.Content(it, past) } ?: ExerciseDetailState.NotFound
            }.collect { _state.value = it }
        }
    }

    /** "Add to workout": adds the shown exercise to the open workout, or starts one (the session then opens). */
    fun onAddToWorkout() {
        val id = (_state.value as? ExerciseDetailState.Content)?.exercise?.id ?: return
        activeWorkout?.addExercise(id)
    }

    /** iOS calls this when the screen goes away (Android's viewModelScope cancels itself). */
    fun close() = scope.cancel()
}
