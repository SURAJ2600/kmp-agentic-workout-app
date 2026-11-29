// Android ViewModels over the shared program stores (s-programs, s-program-detail). All the logic — grouping by
// split, the Gym / Home / Bodyweight siblings, the weight to lift next — lives in :shared; viewModelScope cancels the
// store's DB observation when the screen is gone. Starting a program goes through SessionViewModel (the one workout).
package app.yeahbuddy.android.ui.workout

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.yeahbuddy.catalog.CatalogRepository
import app.yeahbuddy.program.ProgramDetailState
import app.yeahbuddy.program.ProgramDetailStore
import app.yeahbuddy.program.ProgramListState
import app.yeahbuddy.program.ProgramListStore
import app.yeahbuddy.program.ProgramRepository
import app.yeahbuddy.units.UnitsSource
import app.yeahbuddy.workout.WorkoutRepository
import kotlinx.coroutines.flow.StateFlow

class ProgramListViewModel(repo: ProgramRepository, catalog: CatalogRepository) : ViewModel() {
    private val store = ProgramListStore(repo, viewModelScope, catalog)

    val state: StateFlow<ProgramListState> = store.state
}

class ProgramDetailViewModel(repo: ProgramRepository, workouts: WorkoutRepository, units: UnitsSource) : ViewModel() {
    private val store = ProgramDetailStore(repo, workouts, units, viewModelScope)

    val state: StateFlow<ProgramDetailState> = store.state

    /** Shows a program; also how the variant switch flips to a sibling. Showing the same one again does nothing. */
    fun show(programId: String) = store.show(programId)
}
