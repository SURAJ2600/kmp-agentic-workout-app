// Provider-neutral AI types: what a feature asks for (AiRequest + AiCallContext) and what it gets back (AiResult,
// or a stream of AiStreamEvent). No OpenRouter JSON leaks out of this module; the M10 coach loop uses them directly.
package app.yeahbuddy.server.ai

import kotlinx.serialization.json.JsonObject
import java.util.UUID

/** Why a call is made. `essential` tasks keep running past the soft spend limit; `wire` is the DB/log value. */
enum class AiTask(val wire: String, val essential: Boolean, val userFacing: Boolean) {
    CHAT("chat", true, true),
    PHOTO("photo", false, true),
    MEMORY_UPKEEP("memory_upkeep", false, false),
    PROACTIVE("proactive", false, false),
    REPORT_SUMMARY("report_summary", false, false),
}

enum class BilledTo(val wire: String) { USER("user"), SYSTEM("system") }

/** userId ALWAYS from call.user.uid, never from a request body or the model. */
data class AiCallContext(
    val task: AiTask,
    val billedTo: BilledTo,
    val userId: String?,
    val messageId: UUID? = null,
    val requestId: String? = null,
) {
    init {
        require(billedTo == BilledTo.SYSTEM || userId != null)
    }
}

sealed interface AiMessage {
    /**
     * [cache] = this block is the same on every turn (rules, persona), so a provider that supports prompt caching may
     * store it and bill later reads at a discount. Providers without caching ignore it.
     */
    data class System(val text: String, val cache: Boolean = false) : AiMessage
    data class User(val text: String) : AiMessage
    data class Assistant(val text: String?, val toolCalls: List<AiToolCall> = emptyList()) : AiMessage
    data class ToolResult(val toolCallId: String, val text: String) : AiMessage
}

/** A function the model may call; `parameters` is its JSON Schema. */
data class AiTool(val name: String, val description: String, val parameters: JsonObject)

/** One call the model asked for; `argumentsJson` is the raw JSON text the model wrote (validate before use). */
data class AiToolCall(val id: String, val name: String, val argumentsJson: String)

data class AiRequest(
    val messages: List<AiMessage>,
    val tools: List<AiTool> = emptyList(),
    val maxOutputTokens: Int? = null,
    val temperature: Double? = null,
    val jsonSchema: JsonObject? = null,
)

enum class FinishReason { STOP, LENGTH, TOOL_CALLS, CONTENT_FILTER, ERROR }

/** [cachedInputTokens] = input tokens read from the prompt cache; [cacheWriteTokens] = written to it this call. */
data class AiUsage(
    val inputTokens: Int,
    val outputTokens: Int,
    val costMicros: Long,
    val estimated: Boolean,
    val cachedInputTokens: Int = 0,
    val cacheWriteTokens: Int = 0,
)

data class AiResult(
    val text: String,
    val toolCalls: List<AiToolCall>,
    val finishReason: FinishReason,
    val model: String,
    val attempt: Int,
    val usage: AiUsage,
    val callId: UUID,
    val creditsCharged: Int,
)

sealed interface AiStreamEvent {
    data class TextDelta(val text: String) : AiStreamEvent
    data class ToolCall(val call: AiToolCall) : AiStreamEvent
    data class Finished(val result: AiResult) : AiStreamEvent
}
