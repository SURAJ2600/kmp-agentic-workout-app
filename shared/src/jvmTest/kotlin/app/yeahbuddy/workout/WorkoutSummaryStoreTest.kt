// The finish summary over a real DB: totals, the day's PR with what it beat, and the calorie tip.
package app.yeahbuddy.workout

import app.yeahbuddy.ai.AiRouter
import app.yeahbuddy.ai.OnDeviceAvailability
import app.yeahbuddy.ai.OnDeviceEngine
import app.yeahbuddy.ai.OnDeviceModel
import app.yeahbuddy.ai.UnavailableOnDeviceEngine
import app.yeahbuddy.rules.PrKind
import app.yeahbuddy.testing.WorkoutFixtures
import app.yeahbuddy.testing.WorkoutFixtures.exercise
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class WorkoutSummaryStoreTest {

    private val g = WorkoutTestGraph().apply { catalog(exercise("bench", "Bench press")) }

    private fun TestScope.summaryOf(workoutId: String, ai: AiRouter? = null): WorkoutSummaryState {
        val store = WorkoutSummaryStore(g.repo, g.units, { g.bodyWeightKg }, backgroundScope, g.clock, ai)
        store.show(workoutId)
        runCurrent()
        return store.state.value
    }

    @Test
    fun given_aHeavierSecondSession_when_summarised_then_itShowsThePrAndWhatItBeat() = runTest {
        g.logSession("bench", 60.0 to 8)
        val firstSetDoneAt = g.db.workoutQueries.historyOf("bench", 1).executeAsList().single().completed_at
        val second = g.logSession("bench", 60.0 to 8, 65.0 to 8)

        val summary = assertIs<WorkoutSummaryState.Content>(summaryOf(second)).summary

        val pr = summary.prs.single()
        assertEquals(PrKind.MAX_WEIGHT, pr.kind)
        assertEquals("Bench press", pr.exerciseName)
        assertEquals("Heaviest weight" to "65 kg × 8", pr.label to pr.value)
        assertEquals("previous best 60 kg × 8", pr.previousBest)
        assertEquals(firstSetDoneAt, pr.previousAtMs)
        assertEquals("Workout complete", summary.title)
        assertEquals(StatValue("3", "min"), summary.duration)
        assertEquals(StatValue("1,000", "kg"), summary.volume)
        assertEquals(StatValue("2", "sets · 1 exercise"), summary.counts)
        assertEquals(listOf("Bench press"), summary.course.map { it.name })
    }

    @Test
    fun given_noOnDeviceModel_when_summarised_then_noSummaryLine() = runTest {
        val first = justFinished()

        val summary = assertIs<WorkoutSummaryState.Content>(
            summaryOf(first, AiRouter(OnDeviceModel(UnavailableOnDeviceEngine))),
        ).summary

        assertNull(summary.summaryLine)
        assertFalse(summary.showSummaryLine)
    }

    @Test
    fun given_anOnDeviceModel_when_summarised_then_itsLineIsShown_withItsCaption() = runTest {
        val first = justFinished()
        val engine = object : OnDeviceEngine {
            override suspend fun availability() = OnDeviceAvailability.AVAILABLE

            override suspend fun generateText(instructions: String, prompt: String) = "A solid start."
        }

        val summary = assertIs<WorkoutSummaryState.Content>(summaryOf(first, AiRouter(OnDeviceModel(engine)))).summary

        assertEquals("A solid start.", summary.summaryLine)
        assertTrue(summary.showSummaryLine)
        assertEquals("Written on your phone", WorkoutSummary.SUMMARY_LINE_CAPTION)
    }

    @Test
    fun given_theFirstSession_when_summarised_then_noPr_andTheCaloriesSayTheyAssume70Kg() = runTest {
        val first = justFinished()

        val summary = assertIs<WorkoutSummaryState.Content>(summaryOf(first)).summary

        assertTrue(summary.prs.isEmpty())
        assertEquals(StatValue("~8", "kcal"), summary.calories) // 3.5 MET × 70 kg × 2 min
        assertEquals("1 set · 1 exercise", summary.counts.text)
        assertEquals("Based on 70 kg — add your weight in Profile for a better estimate", summary.caloriesTip)
    }

    @Test
    fun given_aKnownBodyWeight_when_summarised_then_theTipDoesNotMention70Kg() = runTest {
        g.bodyWeightKg = 82.0
        val first = justFinished()

        val summary = assertIs<WorkoutSummaryState.Content>(summaryOf(first)).summary

        assertEquals(SummaryMapper.WEIGHT_TIP, summary.caloriesTip)
    }

    @Test
    fun given_aWorkoutThatEndedOverAnHourAgo_when_summarised_then_theGenericTip_andTheBodyWeightIsNotRead() = runTest {
        val first = g.logSession("bench", 60.0 to 8) // logSession moves the clock a day on afterwards
        var reads = 0
        val store = WorkoutSummaryStore(g.repo, g.units, {
            reads++
            82.0
        }, backgroundScope, g.clock)

        store.show(first)
        runCurrent()

        val summary = assertIs<WorkoutSummaryState.Content>(store.state.value).summary
        assertEquals(SummaryMapper.GENERIC_TIP, summary.caloriesTip)
        assertEquals(0, reads)
    }

    @Test
    fun given_anUnknownOrOpenWorkout_when_summarised_then_notFound() = runTest {
        val open = g.startWith("bench")

        assertEquals(WorkoutSummaryState.NotFound, summaryOf("nope"))
        assertEquals(WorkoutSummaryState.NotFound, summaryOf(open))
    }

    /** One finished bench session, with the summary opened right after it (logSession moves the clock a day on). */
    private suspend fun justFinished(): String =
        g.logSession("bench", 60.0 to 8).also { g.clock.advance(-WorkoutFixtures.HOUR_MS * 24) }
}
