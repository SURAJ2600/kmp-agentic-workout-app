// IosOnDeviceEngine turns the Swift Foundation Models bridge (callbacks) into the shared suspend OnDeviceEngine.
// A Kotlin fake plays the Swift side.
package app.yeahbuddy.ai

import kotlinx.coroutines.async
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class IosOnDeviceEngineTest {

    private class FakeBridge : IosOnDeviceBridge {
        var availability = OnDeviceAvailability.AVAILABLE
        var answer: String? = "Strong pull day."
        val prompts = mutableListOf<Pair<String, String>>()

        /** When true, completions are kept here instead of being called (to finish them later). */
        var hold = false
        val held = mutableListOf<() -> Unit>()

        override fun availability(done: (OnDeviceAvailability) -> Unit) {
            if (hold) held += { done(availability) } else done(availability)
        }

        override fun generate(instructions: String, prompt: String, done: (String?) -> Unit) {
            prompts += instructions to prompt
            if (hold) held += { done(answer) } else done(answer)
        }
    }

    private val bridge = FakeBridge()
    private val engine = IosOnDeviceEngine(bridge)

    @Test
    fun availability_is_what_swift_reports() = runTest {
        assertEquals(OnDeviceAvailability.AVAILABLE, engine.availability())

        bridge.availability = OnDeviceAvailability.DOWNLOADING
        assertEquals(OnDeviceAvailability.DOWNLOADING, engine.availability())

        bridge.availability = OnDeviceAvailability.UNAVAILABLE
        assertEquals(OnDeviceAvailability.UNAVAILABLE, engine.availability())
    }

    @Test
    fun generate_passes_instructions_and_prompt_and_returns_the_answer() = runTest {
        val text = engine.generateText("Be brief.", "Workout: Pull day")

        assertEquals("Strong pull day.", text)
        assertEquals(listOf("Be brief." to "Workout: Pull day"), bridge.prompts)
    }

    @Test
    fun no_answer_from_swift_is_null() = runTest {
        bridge.answer = null

        assertNull(engine.generateText("Be brief.", "Workout: Pull day"))
    }

    @Test
    fun a_late_answer_after_cancellation_is_dropped() = runTest {
        bridge.hold = true
        val call = async { engine.generateText("Be brief.", "Workout: Pull day") }
        runCurrent()

        call.cancel() // OnDeviceModel's 3 s limit ran out
        bridge.held.forEach { it() } // Foundation Models can't be stopped: its answer still arrives

        assertTrue(call.isCancelled)
    }

    @Test
    fun the_model_runs_tasks_through_the_bridge() = runTest {
        val model = OnDeviceModel(engine)

        val result = model.generate(
            object : OnDeviceTask<String> {
                override val instructions = "Be brief."
                override val prompt = "Workout: Pull day"

                override fun accept(output: String) = output
            },
        )

        assertEquals(OnDeviceResult.Ok("Strong pull day."), result)
    }
}
