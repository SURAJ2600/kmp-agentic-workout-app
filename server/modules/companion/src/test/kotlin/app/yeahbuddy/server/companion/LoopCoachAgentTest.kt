// LoopCoachAgent's own rules over a scripted in-memory gateway (no DB): the model-call cap, the last round without
// tools, unknown tools, and text the model writes before a tool call.
package app.yeahbuddy.server.companion

import app.yeahbuddy.model.companion.CompanionStreamEvent
import app.yeahbuddy.server.ai.AiCallContext
import app.yeahbuddy.server.ai.AiGateway
import app.yeahbuddy.server.ai.AiMessage
import app.yeahbuddy.server.ai.AiRequest
import app.yeahbuddy.server.ai.AiResult
import app.yeahbuddy.server.ai.AiStreamEvent
import app.yeahbuddy.server.ai.AiTask
import app.yeahbuddy.server.ai.AiToolCall
import app.yeahbuddy.server.ai.AiUsage
import app.yeahbuddy.server.ai.BilledTo
import app.yeahbuddy.server.ai.FinishReason
import app.yeahbuddy.server.companion.agent.LoopCoachAgent
import app.yeahbuddy.server.companion.agent.TurnInput
import app.yeahbuddy.server.companion.tools.Toolbox
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.runTest
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class LoopCoachAgentTest {

    /** Answers each call with the next scripted reply: text, then the tool calls. Records what it was asked. */
    private class ScriptedGateway(vararg replies: Pair<String, List<AiToolCall>>) : AiGateway {
        private val queue = ArrayDeque(replies.toList())
        val requests = mutableListOf<AiRequest>()

        override fun stream(ctx: AiCallContext, request: AiRequest): Flow<AiStreamEvent> = flow {
            requests += request
            val (text, calls) = queue.removeFirst()
            if (text.isNotEmpty()) emit(AiStreamEvent.TextDelta(text))
            calls.forEach { emit(AiStreamEvent.ToolCall(it)) }
            val finish = if (calls.isEmpty()) FinishReason.STOP else FinishReason.TOOL_CALLS
            emit(
                AiStreamEvent.Finished(
                    AiResult(text, calls, finish, "m", 1, AiUsage(1, 1, 0, false), UUID.randomUUID(), 1),
                ),
            )
        }

        override suspend fun complete(ctx: AiCallContext, request: AiRequest): AiResult = error("not used")
    }

    private val ctx = AiCallContext(AiTask.CHAT, BilledTo.USER, "uid-1", UUID.randomUUID())
    private val history = listOf(AiMessage.User("hi"))

    private fun historyCall(n: Int) = AiToolCall("c$n", "get_history", "{}")

    @Test
    fun `a model that keeps calling tools is stopped at the cap, and the last call offers no tools`() = runTest {
        val gateway = ScriptedGateway(
            "" to listOf(historyCall(1)),
            "" to listOf(historyCall(2)),
            "Enough." to emptyList(),
        )

        val output = LoopCoachAgent(gateway).run(TurnInput(ctx, history, FixtureTools().all, maxModelCalls = 3)) {}

        assertEquals(listOf(3, 3, 0), gateway.requests.map { it.tools.size })
        assertEquals(3, output.modelCalls)
        assertTrue(output.hitCallLimit)
        assertEquals("Enough.", output.text)
        assertEquals(3, output.creditsCharged, "credits add up over the rounds")
    }

    @Test
    fun `an answer before the cap is not a limit hit`() = runTest {
        val output = LoopCoachAgent(ScriptedGateway("Hello" to emptyList())).run(TurnInput(ctx, history, emptyList())) {
        }

        assertEquals(1, output.modelCalls)
        assertEquals(false, output.hitCallLimit)
    }

    @Test
    fun `an unknown tool gets an error result and the turn goes on`() = runTest {
        val gateway = ScriptedGateway("" to listOf(AiToolCall("x1", "delete_account", "{}")), "Sorry." to emptyList())

        val output = LoopCoachAgent(gateway).run(TurnInput(ctx, history, FixtureTools().all)) {}

        val result = gateway.requests[1].messages.filterIsInstance<AiMessage.ToolResult>().single()
        assertEquals(AiMessage.ToolResult("x1", Toolbox.UNKNOWN_TOOL), result)
        assertEquals("Sorry.", output.text)
    }

    @Test
    fun `text written before a tool call is streamed, kept in the reply and sent back with the call`() = runTest {
        val gateway = ScriptedGateway("Let me check. " to listOf(historyCall(1)), "You trained 3 times." to emptyList())
        val deltas = mutableListOf<String>()

        val output = LoopCoachAgent(gateway).run(TurnInput(ctx, history, FixtureTools().all)) {
            deltas += (it as CompanionStreamEvent.Delta).text
        }

        assertEquals(listOf("Let me check. ", "You trained 3 times."), deltas)
        assertEquals("Let me check. You trained 3 times.", output.text)
        assertTrue(gateway.requests[1].messages.contains(AiMessage.Assistant("Let me check. ", listOf(historyCall(1)))))
    }

    @Test
    fun `the call cap must be 1 to 6`() {
        assertFailsWith<IllegalArgumentException> { TurnInput(ctx, history, emptyList(), maxModelCalls = 0) }
        assertFailsWith<IllegalArgumentException> { TurnInput(ctx, history, emptyList(), maxModelCalls = 7) }
    }

    @Test
    fun `two tools with one name are refused`() {
        val tools = FixtureTools().all
        assertFailsWith<IllegalArgumentException> { Toolbox(tools + tools.first()) }
    }
}
