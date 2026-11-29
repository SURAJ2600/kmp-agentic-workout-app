// Android ViewModel = lifecycle wrapper around the shared ExerciseListStore (search, filters and refresh live in
// :shared). viewModelScope cancels the store's work when the Workouts tab's screen is gone for good.
package app.yeahbuddy.android.ui.exercises

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.yeahbuddy.catalog.CatalogRepository
import app.yeahbuddy.catalog.ExerciseListState
import app.yeahbuddy.catalog.ExerciseListStore
import kotlinx.coroutines.flow.StateFlow

class ExercisesViewModel(repo: CatalogRepository) : ViewModel() {
    private val store = ExerciseListStore(repo, viewModelScope)

    val state: StateFlow<ExerciseListState> = store.state

    fun onQueryChange(text: String) = store.onQueryChange(text)

    fun onBodyPartSelected(value: String?) = store.onBodyPartSelected(value)

    fun onEquipmentSelected(value: String?) = store.onEquipmentSelected(value)

    fun onLevelSelected(value: String?) = store.onLevelSelected(value)

    fun onCategorySelected(value: String?) = store.onCategorySelected(value)

    fun onClearFilters() = store.onClearFilters()

    fun refresh() = store.refresh()
}
