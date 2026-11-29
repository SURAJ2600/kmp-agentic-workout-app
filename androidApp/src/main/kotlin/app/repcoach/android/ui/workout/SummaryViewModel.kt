// Android ViewModel around the shared WorkoutSummaryStore (one per summary screen): show(workoutId) reads the
// finished workout from the phone's DB, so the summary also works after the process was killed.
package app.repcoach.android.ui.workout

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.repcoach.ai.AiRouter
import app.repcoach.units.BodyWeightSource
import app.repcoach.units.UnitsSource
import app.repcoach.workout.WorkoutRepository
import app.repcoach.workout.WorkoutSummaryState
import app.repcoach.workout.WorkoutSummaryStore
import kotlinx.coroutines.flow.StateFlow
import kotlin.time.Clock

class SummaryViewModel(
    repo: WorkoutRepository,
    units: UnitsSource,
    bodyWeight: BodyWeightSource,
    clock: Clock,
    ai: AiRouter, // M10: the on-device summary line (hidden when the phone has no model)
) : ViewModel() {
    private val store = WorkoutSummaryStore(repo, units, bodyWeight, viewModelScope, clock, ai)

    val state: StateFlow<WorkoutSummaryState> = store.state

    fun show(workoutId: String) = store.show(workoutId)
}
