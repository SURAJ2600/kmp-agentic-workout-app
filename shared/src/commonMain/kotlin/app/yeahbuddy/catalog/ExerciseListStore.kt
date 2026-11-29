// State holder for the Exercises grid (s-exercises), shared by Android (in a ViewModel) and iOS (via SKIE).
// Search and filters are applied in SQL on the local catalog, so the grid works offline; a refresh pulls changes.
package app.yeahbuddy.catalog

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** What the grid area shows. */
sealed interface ExerciseListContent {
    data object Loading : ExerciseListContent

    data class Content(val exercises: List<ExerciseCard>) : ExerciseListContent

    /** The library itself is empty (no bundled snapshot, never synced). */
    data object Empty : ExerciseListContent

    /** The library has exercises, but none match the search and filters. */
    data object NoResults : ExerciseListContent
}

data class ExerciseListState(
    /** The text field's value (shown at once; the search runs after a short pause in typing). */
    val query: String = "",
    val filters: ExerciseFilters = ExerciseFilters(),
    val content: ExerciseListContent = ExerciseListContent.Loading,
    /** Exercises in the whole library ("Search 873 exercises"). */
    val totalCount: Int = 0,
    val options: FilterOptions = FilterOptions(),
    /** A pull-to-refresh is running. */
    val refreshing: Boolean = false,
    /** The last refresh found no connection: the grid is the copy on this phone. */
    val offline: Boolean = false,
) {
    /** Body-part and equipment chips in the design's order (CatalogText.quickChips); worked out once per state. */
    val quickChips: List<QuickChip> = CatalogText.quickChips(options, filters)

    /** Labels of the set filters, chips first (CatalogText.activeFilterLabels); the size is the Filters count. */
    val activeFilters: List<String> = CatalogText.activeFilterLabels(filters)
}

@OptIn(FlowPreview::class, ExperimentalCoroutinesApi::class)
class ExerciseListStore(
    private val repo: CatalogRepository,
    private val scope: CoroutineScope = MainScope(), // Android passes viewModelScope; iOS uses the default
) {
    private val _state = MutableStateFlow(ExerciseListState())
    val state: StateFlow<ExerciseListState> = _state.asStateFlow()

    private val query = MutableStateFlow("")
    private val filters = MutableStateFlow(ExerciseFilters())
    private var refreshJob: Job? = null

    init {
        scope.launch {
            repo.seedIfNeeded() // first start: fill the library from the bundled snapshot before showing it
            launch { observeGrid() }
            launch { repo.observeFilterOptions().collect { options -> _state.update { it.copy(options = options) } } }
        }
        startRefresh(userInitiated = false) // quietly pick up what changed since the last start
    }

    fun onQueryChange(text: String) {
        _state.update { it.copy(query = text) }
        query.value = text
    }

    /** Tapping the selected chip again clears it (pass null). */
    fun onBodyPartSelected(value: String?) = updateFilters { it.copy(bodyPart = value) }

    fun onEquipmentSelected(value: String?) = updateFilters { it.copy(equipment = value) }

    fun onLevelSelected(value: String?) = updateFilters { it.copy(level = value) }

    fun onCategorySelected(value: String?) = updateFilters { it.copy(category = value) }

    fun onClearFilters() = updateFilters { ExerciseFilters() }

    /** Pull-to-refresh. Ignored while one is already running. */
    fun refresh() = startRefresh(userInitiated = true)

    /** iOS calls this when the screen goes away (Android's viewModelScope cancels itself). */
    fun close() = scope.cancel()

    private fun updateFilters(change: (ExerciseFilters) -> ExerciseFilters) {
        val next = change(filters.value)
        filters.value = next
        _state.update { it.copy(filters = next) }
    }

    private suspend fun observeGrid() {
        combine(
            // Clearing the field searches at once; typing waits for a pause so each key doesn't hit the DB.
            query.debounce { if (it.isBlank()) 0L else SEARCH_DEBOUNCE_MS }.distinctUntilChanged(),
            filters,
        ) { text, f -> ExerciseQuery(text, f) }
            .flatMapLatest { q ->
                combine(repo.observeExercises(q), repo.observeVisibleCount()) { exercises, total ->
                    total.toInt() to when {
                        total == 0L -> ExerciseListContent.Empty
                        exercises.isEmpty() -> ExerciseListContent.NoResults
                        else -> ExerciseListContent.Content(exercises)
                    }
                }
            }
            .collect { (total, content) -> _state.update { it.copy(totalCount = total, content = content) } }
    }

    private fun startRefresh(userInitiated: Boolean) {
        if (refreshJob?.isActive == true) return
        if (userInitiated) _state.update { it.copy(refreshing = true) }
        refreshJob = scope.launch {
            val outcome = repo.refresh()
            _state.update {
                // NO_ACCOUNT: a local guest only has the bundled catalog, which isn't an "offline" problem.
                it.copy(refreshing = false, offline = outcome == CatalogRefresh.OFFLINE)
            }
        }
    }

    private companion object {
        const val SEARCH_DEBOUNCE_MS = 300L
    }
}
