// MuscleMapStore over a real DB: 7 vs 30 days, the 8 groups most-sets-first, region shades.
package app.yeahbuddy.history

import app.yeahbuddy.history.DashboardTestGraph.Companion.DAY_MS
import app.yeahbuddy.history.DashboardTestGraph.Companion.FRIDAY_10_00
import app.yeahbuddy.rules.MuscleGroup
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

class MuscleMapStoreTest {

    @Test
    fun given_benchTodayAndSquats10DaysAgo_when_7Then30Days_then_quadsOnlyCountIn30() = runTest {
        val d = DashboardTestGraph(this)
        d.seed("today", FRIDAY_10_00 - 2 * HOUR_MS, exerciseId = "bench", sets = 4)
        d.seed("old", FRIDAY_10_00 - 10 * DAY_MS, exerciseId = "squat", sets = 10)
        val store = MuscleMapStore(d.history, d.calendar, backgroundScope)
        runCurrent()

        val week = store.state.value
        assertFalse(week.loading)
        assertEquals(MuscleMapPeriod.WEEK, week.period)
        assertEquals(8, week.groups.size)
        assertEquals(MuscleGroup.CHEST to 4, week.groups.first().let { it.group to it.sets })
        assertEquals(0, week.groups.single { it.group == MuscleGroup.QUADS }.sets)
        assertEquals(2, week.front.single { it.region.id == "front_chest_left" }.shade) // 4–6 sets
        assertEquals(1f, week.groups.first().fraction)

        store.selectPeriod(MuscleMapPeriod.MONTH)
        runCurrent()

        val month = store.state.value
        assertEquals(MuscleMapPeriod.MONTH, month.period)
        assertEquals(MuscleGroup.QUADS to 10, month.groups.first().let { it.group to it.sets })
        assertEquals(4, month.front.single { it.region.id == "front_quad_left" }.shade) // 10+
        assertEquals(0.4f, month.groups.single { it.group == MuscleGroup.CHEST }.fraction)
        assertEquals(0, month.back.single { it.region.id == "back_lower_back" }.shade)
    }

    private companion object {
        const val HOUR_MS = 3_600_000L
    }
}
