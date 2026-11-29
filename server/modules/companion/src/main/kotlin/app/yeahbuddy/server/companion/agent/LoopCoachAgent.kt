// Our own coach loop (plan M10 §3a option L): at most maxModelCalls rounds of
//   gateway.stream(prompt + tools) -> forward text deltas -> run the tool calls -> append them and their results
// until the model answers without calling a tool. The last allowed round offers no tools, so a turn always ends in
// text. Every model call goes through AiGateway (spend, fallback, ai_calls rows); there are no retries here.
package app.yeahbuddy.server.companion.agent

import app.yeahbuddy.model.companion.CompanionStreamEvent
import app.yeahbuddy.server.ai.AiCallContext
import app.yeahbuddy.server.ai.AiGateway
import app.yeahbuddy.server.ai.AiMessage
import app.yeahbuddy.server.ai.AiRequest
import app.yeahbuddy.server.ai.AiResult
import app.yeahbuddy.server.ai.AiStreamEvent
import app.yeahbuddy.server.ai.AiToolCall
import app.yeahbuddy.server.ai.FinishReason
import app.yeahbuddy.server.companion.tools.ToolContext
import app.yeahbuddy.server.companion.tools.Toolbox

class LoopCoachAgent(private val gateway: AiGateway) : CoachAgent {

    override suspend fun run(turn: TurnInput, sink: TurnSink): TurnOutput {
        val toolbox = Toolbox(turn.tools)
        val tools = ToolContext(turn.ctx, sink)
        val messages = turn.messages.toMutableList()
        val text = StringBuilder()
        val calls = mutableListOf<AiToolCall>()
        var credits = 0
        for (round in 1..turn.maxModelCalls) {
            val last = round == turn.maxModelCalls
            val offered = if (last) emptyList() else toolbox.definitions
            val result = round(turn.ctx, AiRequest(messages.toList(), offered, turn.maxOutputTokens), sink)
            text.append(result.text)
            credits += result.creditsCharged
            val filtered = result.finishReason == FinishReason.CONTENT_FILTER
            if (result.toolCalls.isEmpty() || last || filtered) {
                return TurnOutput(
                    text.toString(),
                    calls,
                    round,
                    credits,
                    hitCallLimit = last,
                    contentFiltered = filtered,
                )
            }
            calls += result.toolCalls
            messages += AiMessage.Assistant(result.text.ifEmpty { null }, result.toolCalls)
            result.toolCalls.forEach { messages += AiMessage.ToolResult(it.id, toolbox.call(it, tools)) }
        }
        error("unreachable: the last round always returns")
    }

    /** One model call: text goes to the sink as it arrives; tool calls come back in the result. */
    private suspend fun round(ctx: AiCallContext, request: AiRequest, sink: TurnSink): AiResult {
        var result: AiResult? = null
        gateway.stream(ctx, request).collect { event ->
            when (event) {
                is AiStreamEvent.TextDelta -> sink.emit(CompanionStreamEvent.Delta(event.text))

                is AiStreamEvent.ToolCall -> Unit

                // the calls also arrive in the result, in order

                is AiStreamEvent.Finished -> result = event.result
            }
        }
        return checkNotNull(result) { "the gateway always ends a stream with Finished" }
    }
}
