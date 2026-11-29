// The on-device layer (M10 S7a): only an AVAILABLE model runs (a model still to download counts as missing, and is
// never downloaded), slow or failing models are hidden, and the summary line's checks reject invented numbers.
package app.yeahbuddy.ai

import app.yeahbuddy.rules.PrKind
import app.yeahbuddy.workout.StatValue
import app.yeahbuddy.workout.SummaryPr
import app.yeahbuddy.workout.WorkoutSummary
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class OnDeviceAiTest {

    private class FakeEngine(
        var status: OnDeviceAvailability = OnDeviceAvailability.AVAILABLE,
        var answer: String? = "Strong pull day — two records!",
        var delayMs: Long = 0,
        var fails: Boolean = false,
    ) : OnDeviceEngine {
        val prompts = mutableListOf<Pair<String, String>>()

        override suspend fun availability(): OnDeviceAvailability {
            if (fails) error("AICore is not installed")
            return status
        }

        override suspend fun generateText(instructions: String, prompt: String): String? {
            prompts += instructions to prompt
            delay(delayMs)
            return answer
        }
    }

    private val summary = WorkoutSummary(
        workoutId = "w1",
        title = "Pull day complete",
        startedAtMs = 0,
        duration = StatValue("52", "min"),
        course = emptyList(),
        prs = listOf(SummaryPr("Barbell row", PrKind.MAX_WEIGHT, "Heaviest weight", "82.5 kg × 8", null, null)),
        volume = StatValue("9,840", "kg"),
        counts = StatValue("18", "sets · 6 exercises"),
        calories = null,
        caloriesTip = "",
    )

    private fun router(engine: OnDeviceEngine) = AiRouter(OnDeviceModel(engine))

    @Test
    fun given_anAvailableModel_when_asked_then_theLineWrittenFromTheFacts() = runTest {
        val engine = FakeEngine(answer = "  \"Strong pull day: 18 sets and 9840 kg moved.\"  ")

        assertEquals("Strong pull day: 18 sets and 9840 kg moved.", router(engine).workoutSummaryLine(summary))
        val (instructions, prompt) = engine.prompts.single()
        assertEquals(SummarizeWorkout.INSTRUCTIONS, instructions)
        assertEquals(
            "Workout: Pull day complete\nDuration: 52 min\nSets: 18 sets · 6 exercises\nVolume: 9,840 kg\n" +
                "Personal records: Barbell row Heaviest weight 82.5 kg × 8",
            prompt,
        )
    }

    @Test
    fun given_anyOtherAvailability_when_asked_then_hidden_andTheModelIsNeverCalled() = runTest {
        listOf(
            OnDeviceAvailability.DOWNLOADABLE,
            OnDeviceAvailability.DOWNLOADING,
            OnDeviceAvailability.UNAVAILABLE,
        ).forEach { status ->
            val engine = FakeEngine(status = status)

            assertNull(router(engine).workoutSummaryLine(summary))
            assertTrue(engine.prompts.isEmpty())
        }
        assertNull(router(UnavailableOnDeviceEngine).workoutSummaryLine(summary))
    }

    @Test
    fun given_aModelSlowerThan3s_when_asked_then_hidden() = runTest {
        assertNull(router(FakeEngine(delayMs = 3_001)).workoutSummaryLine(summary))
        assertEquals("Strong pull day — two records!", router(FakeEngine(delayMs = 2_900)).workoutSummaryLine(summary))
    }

    @Test
    fun given_anEngineThatThrowsOrSaysNothing_when_asked_then_hidden() = runTest {
        assertNull(router(FakeEngine(fails = true)).workoutSummaryLine(summary))
        assertNull(router(FakeEngine(answer = null)).workoutSummaryLine(summary))
        assertEquals(OnDeviceAvailability.UNAVAILABLE, OnDeviceModel(FakeEngine(fails = true)).availability())
    }

    @Test
    fun given_badOutput_when_checked_then_rejected() = runTest {
        val task = SummarizeWorkout(summary)

        assertNull(task.accept("You did 20 sets today!")) // invented number
        assertNull(task.accept("Great work.\nSee you tomorrow.")) // two lines
        assertNull(task.accept("x".repeat(101))) // too long
        assertNull(task.accept("   ")) // empty
        assertEquals("82.5 kg on the row, 52 min.", task.accept("82.5 kg on the row, 52 min."))
        assertEquals("x".repeat(100), task.accept("x".repeat(100)))
        assertEquals(
            OnDeviceResult.Rejected,
            OnDeviceModel(FakeEngine(answer = "You did 20 sets!")).generate(task),
        )
    }
}
