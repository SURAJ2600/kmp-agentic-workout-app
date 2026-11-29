// HistoryStore over a real DB: pages of 30 that grow on loadMore, month groups newest first, the empty state.
package app.yeahbuddy.history

import app.yeahbuddy.history.DashboardTestGraph.Companion.DAY_MS
import app.yeahbuddy.history.DashboardTestGraph.Companion.FRIDAY_10_00
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class HistoryStoreTest {

    private fun TestScope.store(d: DashboardTestGraph) =
        HistoryStore(d.history, d.units, d.calendar, backgroundScope).also { runCurrent() }

    @Test
    fun given_noWorkouts_when_opened_then_empty() = runTest {
        val s = store(DashboardTestGraph(this)).state.value

        assertFalse(s.loading)
        assertTrue(s.isEmpty)
        assertFalse(s.canLoadMore)
        assertEquals(emptyList(), s.months)
    }

    @Test
    fun given_65Workouts_when_scrolling_then_30_60_thenAll_andNoMore() = runTest {
        val d = DashboardTestGraph(this)
        repeat(65) { d.seed("w$it", FRIDAY_10_00 - it * DAY_MS) }
        val store = store(d)

        assertEquals(30, store.state.value.months.sumOf { it.entries.size })
        assertTrue(store.state.value.canLoadMore)

        store.loadMore()
        runCurrent()
        assertEquals(60, store.state.value.months.sumOf { it.entries.size })

        store.loadMore()
        runCurrent()
        assertEquals(65, store.state.value.months.sumOf { it.entries.size })
        assertFalse(store.state.value.canLoadMore)

        store.loadMore() // nothing more to read
        runCurrent()
        assertEquals(65, store.state.value.months.sumOf { it.entries.size })
    }

    @Test
    fun given_workoutsOverThreeMonths_when_opened_then_groupedByLocalMonth_newestFirst() = runTest {
        val d = DashboardTestGraph(this)
        repeat(40) { d.seed("w$it", FRIDAY_10_00 - it * DAY_MS) } // 15 Jan back to 7 Dec 2026

        val months = store(d).state.value.months

        assertEquals(listOf(2027 to 1, 2026 to 12), months.map { it.year to it.month })
        assertEquals(15, months.first().entries.size)
        assertEquals("w0", months.first().entries.first().workoutId)
        assertEquals("Push day", months.first().entries.first().title)
    }
}
