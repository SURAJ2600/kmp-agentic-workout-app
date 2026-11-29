// The seam between the gateway and a model vendor (like a Retrofit service interface): OpenRouterProvider talks
// HTTP, FakeAiProvider answers locally. The gateway owns routing, spend and logging; a provider only streams.
package app.yeahbuddy.server.ai

import kotlinx.coroutines.flow.Flow
import java.math.BigDecimal

/** Streams one model attempt. Cold: nothing is sent until collected. Failures are [ProviderException]s. */
interface AiProvider {
    fun stream(model: String, request: AiRequest, maxOutputTokens: Int): Flow<ProviderEvent>
}

sealed interface ProviderEvent {
    data class Text(val text: String) : ProviderEvent
    data class ToolCalls(val calls: List<AiToolCall>) : ProviderEvent

    /**
     * Always the last event. Token counts / cost are null when the provider did not report them. The cache counts
     * are 0 when it reported none (most models below the 1,024-token caching minimum, Ollama).
     */
    data class Done(
        val finish: FinishReason,
        val inputTokens: Int?,
        val outputTokens: Int?,
        val costUsd: BigDecimal?,
        val provider: String?,
        val generationId: String?,
        val cachedInputTokens: Int = 0,
        val cacheWriteTokens: Int = 0,
    ) : ProviderEvent
}

/** Message = the error code ONLY, and no cause: provider bodies echo the prompt and must never be logged. */
class ProviderException(val code: ProviderError) : Exception(code.wire)

/** `wire` is the `ai.ai_calls.error_code` value; `fallback` = worth retrying once on the fallback model. */
enum class ProviderError(val wire: String, val fallback: Boolean) {
    TIMEOUT("timeout", true),
    NETWORK("network", true),
    RATE_LIMITED("rate_limited", true),
    SERVER("provider_5xx", true),
    MODEL_NOT_FOUND("model_not_found", true),
    BAD_REQUEST("bad_request", true),
    NO_ENDPOINT("no_endpoint", true),
    STREAM_ERROR("stream_error", true),
    INVALID_RESPONSE("invalid_response", true),
    UNAUTHORIZED("provider_unauthorized", false),
    NO_CREDITS("provider_credits", false),
    MODERATION("moderation", false),
}
