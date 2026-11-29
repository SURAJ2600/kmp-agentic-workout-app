// The kill-switch rules (which keys block which task / model), without a database.
package app.yeahbuddy.server.ai

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class KillSwitchesTest {

    private fun off(vararg keys: String) = KillSwitchState(keys.toSet())

    @Test
    fun nothingOff_blocksNothing() {
        val state = off()
        AiTask.entries.forEach { assertFalse(state.blocksTask(it), it.wire) }
        assertFalse(state.blocksModel("google/gemini-3-flash"))
        assertEquals(ConfigSwitches(companion = false, photo = false), state.configSwitches())
    }

    @Test
    fun all_blocksEveryTask() {
        val state = off("all")
        AiTask.entries.forEach { assertTrue(state.blocksTask(it), it.wire) }
        assertEquals(ConfigSwitches(companion = true, photo = true), state.configSwitches())
    }

    @Test
    fun companion_blocksOnlyUserFacingTasks() {
        val state = off("companion")
        assertTrue(state.blocksTask(AiTask.CHAT))
        assertTrue(state.blocksTask(AiTask.PHOTO))
        assertFalse(state.blocksTask(AiTask.MEMORY_UPKEEP))
        assertFalse(state.blocksTask(AiTask.PROACTIVE))
        assertFalse(state.blocksTask(AiTask.REPORT_SUMMARY))
    }

    @Test
    fun taskKey_blocksOnlyThatTask() {
        AiTask.entries.forEach { target ->
            val state = off("task:${target.wire}")
            AiTask.entries.forEach { assertEquals(it == target, state.blocksTask(it), "${target.wire} -> ${it.wire}") }
        }
    }

    @Test
    fun photoOff_showsInConfigWithoutStoppingChat() {
        assertEquals(ConfigSwitches(companion = false, photo = true), off("task:photo").configSwitches())
        assertEquals(ConfigSwitches(companion = true, photo = false), off("task:chat").configSwitches())
    }

    @Test
    fun modelKey_blocksOnlyThatModel_andNoTask() {
        val state = off("model:google/gemini-3-flash")
        assertTrue(state.blocksModel("google/gemini-3-flash"))
        assertFalse(state.blocksModel("anthropic/claude-haiku-4.5"))
        AiTask.entries.forEach { assertFalse(state.blocksTask(it), it.wire) }
    }
}
