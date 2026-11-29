// The History list ("See all" from Today): every finished workout, newest first, grouped by the local month it started
// in. It reads a growing page — 30 rows, then 30 more each time the list nears its end (loadMore) — so years of
// history never load at once. Live: a finish, a delete or a sync pull re-reads it; a unit switch re-formats it.
// The month header text ("November 2026") is the platform's job: the state gives the year and month numbers.
package app.yeahbuddy.history

import app.yeahbuddy.platform.LocalCalendar
import app.yeahbuddy.rules.FinishedWorkout
import app.yeahbuddy.units.UnitsSource
import app.yeahbuddy.units.WeightUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update

data class HistoryState(
    /** True until the first read. */
    val loading: Boolean = true,
    /** Newest month first; each month's rows newest first. */
    val months: List<HistoryMonth> = emptyList(),
    /** More rows may exist past the last one: call [HistoryStore.loadMore] when the list nears its end. */
    val canLoadMore: Boolean = false,
    /** No finished workout on this phone: the s-states "No workouts yet" view. */
    val isEmpty: Boolean = false,
)

/** One month section. [month] is 1–12. */
data class HistoryMonth(val year: Int, val month: Int, val entries: List<HistoryEntry>)

class HistoryStore(
    private val history: HistoryRepository,
    private val units: UnitsSource,
    private val calendar: LocalCalendar,
    private val scope: CoroutineScope = MainScope(), // Android passes viewModelScope; iOS uses the default
) {
    private val limit = MutableStateFlow(PAGE_SIZE)

    @OptIn(ExperimentalCoroutinesApi::class)
    val state: StateFlow<HistoryState> = limit
        .flatMapLatest { n -> combine(history.observeHistory(n), units.unit) { rows, unit -> toState(n, rows, unit) } }
        .conflate()
        .stateIn(scope, SharingStarted.Eagerly, HistoryState())

    /** The list reached its end: read [PAGE_SIZE] more rows (nothing when everything is already shown). */
    fun loadMore() {
        if (state.value.canLoadMore) limit.update { it + PAGE_SIZE }
    }

    /** iOS calls this when the screen goes away (Android's viewModelScope cancels itself). */
    fun close() = scope.cancel()

    private fun toState(limit: Int, rows: List<FinishedWorkout>, unit: WeightUnit): HistoryState {
        val tz = calendar.zone()
        val entries = rows.map { HistoryEntries.of(it, unit, tz) }
        return HistoryState(
            loading = false,
            months = entries.groupBy { it.day.year to it.day.month }
                .map { (yearMonth, monthEntries) -> HistoryMonth(yearMonth.first, yearMonth.second, monthEntries) },
            canLoadMore = rows.size >= limit,
            isEmpty = rows.isEmpty(),
        )
    }

    companion object {
        const val PAGE_SIZE = 30
    }
}
