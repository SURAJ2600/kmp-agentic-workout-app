// The coach loop behind one interface (plan M10 §3a). A turn = the prompt the ContextBuilder made + the tools; the
// agent asks the model (only through AiGateway), runs the tools it calls, and repeats until the model answers in text
// or the model-call cap is reached. Text is forwarded to the sink while it arrives; tools send cards through the sink.
// Nothing here knows about HTTP: the turn runner turns sink events into SSE frames.
package app.yeahbuddy.server.companion.agent

import app.yeahbuddy.model.companion.CompanionStreamEvent
import app.yeahbuddy.server.ai.AiCallContext
import app.yeahbuddy.server.ai.AiMessage
import app.yeahbuddy.server.ai.AiToolCall
import app.yeahbuddy.server.companion.tools.CoachTool

interface CoachAgent {
    /**
     * Runs one turn. Gateway failures ([app.yeahbuddy.server.ai.AiGatewayException]) and cancellation propagate to the
     * caller; a failing tool never does (the model gets `{"error":"tool_failed"}` instead).
     */
    suspend fun run(turn: TurnInput, sink: TurnSink): TurnOutput
}

data class TurnInput(
    /** CHAT, billed to the user, with the user message's id as `messageId` (one ai_calls row per model attempt). */
    val ctx: AiCallContext,
    /** System prompt + history + the new user message (last). */
    val messages: List<AiMessage>,
    val tools: List<CoachTool>,
    /** Paid model calls allowed in this turn (`companion.settings.max_model_calls`). The last one gets no tools. */
    val maxModelCalls: Int = DEFAULT_MAX_MODEL_CALLS,
    val maxOutputTokens: Int? = null,
) {
    init {
        require(maxModelCalls in 1..MAX_MODEL_CALLS_LIMIT) { "maxModelCalls must be 1..$MAX_MODEL_CALLS_LIMIT" }
    }

    companion object {
        const val DEFAULT_MAX_MODEL_CALLS = 4
        const val MAX_MODEL_CALLS_LIMIT = 6
    }
}

/** Where a turn's live events go: text deltas from the agent, cards from tools (both [CompanionStreamEvent]s). */
fun interface TurnSink {
    suspend fun emit(event: CompanionStreamEvent)
}

data class TurnOutput(
    /** The whole reply text, every round joined in order (what was streamed as deltas). */
    val text: String,
    /** Every tool call the model made, in order. */
    val toolCalls: List<AiToolCall>,
    val modelCalls: Int,
    val creditsCharged: Int,
    /** True when the last allowed call was made (tools withheld so the model had to answer in text). */
    val hitCallLimit: Boolean,
    /** True when the provider's content filter stopped the last reply (moderation replaces it with a notice). */
    val contentFiltered: Boolean = false,
)
