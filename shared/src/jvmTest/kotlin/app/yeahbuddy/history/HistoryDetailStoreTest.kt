// HistoryDetailStore over a real DB: the set lines and PR mark, the generic calorie tip (body weight never read),
// Repeat, and Delete → confirm → the screen closes.
package app.yeahbuddy.history

import app.yeahbuddy.testing.WorkoutFixtures
import app.yeahbuddy.units.WeightUnit
import app.yeahbuddy.workout.StatValue
import app.yeahbuddy.workout.SummaryMapper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class HistoryDetailStoreTest {

    private fun TestScope.open(d: DashboardTestGraph, workoutId: String): HistoryDetailStore =
        HistoryDetailStore(d.history, d.g.repo, d.active(backgroundScope), d.units, backgroundScope).also {
            it.show(workoutId)
            runCurrent()
        }

    private fun HistoryDetailStore.content() = assertIs<HistoryDetailState.Content>(state.value)

    @Test
    fun given_aHeavierSecondSession_when_opened_then_setLinesWithThePrMarked_andTheGenericTip() = runTest {
        val d = DashboardTestGraph(this)
        d.g.bodyWeightKg = 82.0
        d.finishNow("bench", 60.0 to 12)
        val second = d.finishNow("bench", 60.0 to 12, 65.0 to 10)

        val detail = open(d, second).content().detail

        assertEquals("Push day" to "push", detail.title to detail.split)
        val bench = detail.exercises.single()
        assertEquals("Bench press", bench.name)
        assertEquals(listOf("60 kg × 12", "65 kg × 10"), bench.sets.map { it.text })
        assertEquals(listOf(false, true), bench.sets.map { it.isPr })
        assertEquals(listOf(1, 2), bench.sets.map { it.number })
        assertEquals(1, detail.records)
        assertEquals(StatValue("1,370", "kg"), detail.volume)
        assertEquals(SummaryMapper.GENERIC_TIP, detail.caloriesTip)
    }

    @Test
    fun given_aProgramWorkoutWithPushTaggedSets_when_opened_then_theProgramsSplitWins_likeTheHistoryRow() = runTest {
        val d = DashboardTestGraph(this)
        d.g.program(WorkoutFixtures.program("prog", split = "upper", hidden = true)) // hidden later: still counts
        val id = d.finishNow("bench", 60.0 to 12)
        d.g.db.workoutQueries.upsertWorkout(d.g.workout(id).copy(program_id = "prog"))

        val detail = open(d, id).content().detail
        val entry = HistoryEntries.of(d.history.observeHistory(1).first().single(), WeightUnit.KG, d.zone)

        assertEquals("upper", entry.split)
        assertEquals(entry.split to entry.title, detail.split to detail.title)
    }

    @Test
    fun given_anUnknownWorkout_when_opened_then_closed() = runTest {
        val d = DashboardTestGraph(this)

        assertEquals(HistoryDetailState.Closed, open(d, "nope").state.value)
    }

    @Test
    fun given_detail_when_deleteAskedThenCancelled_then_nothingChanges() = runTest {
        val d = DashboardTestGraph(this)
        val id = d.finishNow("bench", 60.0 to 12)
        val store = open(d, id)

        store.delete()
        assertTrue(store.content().confirmingDelete)
        store.cancelDelete()

        assertFalse(store.content().confirmingDelete)
        assertFalse(d.g.workout(id).deleted)
    }

    @Test
    fun given_detail_when_deleteConfirmed_then_tombstoned_andTheScreenCloses() = runTest {
        val d = DashboardTestGraph(this)
        val id = d.finishNow("bench", 60.0 to 12)
        val store = open(d, id)

        store.delete()
        store.confirmDelete()
        runCurrent()

        assertEquals(HistoryDetailState.Closed, store.state.value)
        assertTrue(d.g.workout(id).deleted)
    }

    @Test
    fun given_aConfirmedDelete_when_theScreenClosesAtOnce_then_theWorkoutIsStillTombstoned() = runTest {
        // The DB work really dispatches here (not inline), so close() lands while the delete is still pending.
        val d = DashboardTestGraph(this, io = StandardTestDispatcher(testScheduler))
        val id = d.finishNow("bench", 60.0 to 12)
        val screen = CoroutineScope(StandardTestDispatcher(testScheduler)) // not io: the DB hop must really queue
        val store = HistoryDetailStore(d.history, d.g.repo, d.active(backgroundScope), d.units, screen)
        store.show(id)

        store.confirmDelete()
        store.close() // iOS: the screen went away before the delete ran
        runCurrent()

        assertTrue(d.g.workout(id).deleted)
    }

    @Test
    fun given_detail_when_repeatTapped_then_aRepeatWorkoutOpensWithTheSameExercise() = runTest {
        val d = DashboardTestGraph(this)
        val id = d.finishNow("bench", 60.0 to 12, 60.0 to 12)
        val store = open(d, id)

        store.repeat()
        runCurrent()

        val active = assertNotNull(d.g.db.workoutQueries.activeWorkout().executeAsOneOrNull())
        assertEquals("repeat", active.source)
        assertEquals(2, d.g.sets(active.id).size)
        assertIs<HistoryDetailState.Content>(store.state.value) // the source stays
    }
}
