// Android ViewModel around the shared WorkoutSummaryStore (one per summary screen): show(workoutId) reads the
// finished workout from the phone's DB, so the summary also works after the process was killed.
package app.yeahbuddy.android.ui.workout

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.yeahbuddy.ai.AiRouter
import app.yeahbuddy.units.BodyWeightSource
import app.yeahbuddy.units.UnitsSource
import app.yeahbuddy.workout.WorkoutRepository
import app.yeahbuddy.workout.WorkoutSummaryState
import app.yeahbuddy.workout.WorkoutSummaryStore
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
