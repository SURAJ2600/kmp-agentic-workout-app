// Android ViewModel around the shared ExerciseDetailStore. One per Workouts tab: the detail pane (or pushed screen)
// calls show(id) with whichever exercise is open. Since M05 the store also reads the user's history of the exercise
// ("Last time … · Best …") and "Add to workout" goes to the one app-wide ActiveWorkoutStore.
package app.repcoach.android.ui.exercises

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.repcoach.catalog.CatalogRepository
import app.repcoach.catalog.ExerciseDetailState
import app.repcoach.catalog.ExerciseDetailStore
import app.repcoach.workout.ActiveWorkoutStore
import app.repcoach.workout.WorkoutRepository
import kotlinx.coroutines.flow.StateFlow

class ExerciseDetailViewModel(
    repo: CatalogRepository,
    workouts: WorkoutRepository,
    activeWorkout: ActiveWorkoutStore,
) : ViewModel() {
    private val store = ExerciseDetailStore(repo, viewModelScope, workouts, activeWorkout)

    val state: StateFlow<ExerciseDetailState> = store.state

    fun show(exerciseId: String) = store.show(exerciseId)

    /** Adds the shown exercise to the open workout (or starts one); the session then opens over the tabs. */
    fun onAddToWorkout() = store.onAddToWorkout()
}
