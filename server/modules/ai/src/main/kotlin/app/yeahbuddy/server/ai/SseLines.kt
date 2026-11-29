// Server-Sent Events, parsed by hand: the response body is read line by line, so a reply streams word by word
// instead of arriving as one blob. OpenRouter sends `data: {json}` lines, `: OPENROUTER PROCESSING` keep-alive
// comments while it waits, and ends with `data: [DONE]`. OpenRouterStream folds the JSON chunks into ProviderEvents.
package app.yeahbuddy.server.ai

import io.ktor.utils.io.ByteReadChannel
import io.ktor.utils.io.readUTF8Line
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull
import java.math.BigDecimal

private const val DATA_PREFIX = "data:"
private const val COMMENT_PREFIX = ":"
private const val DONE_PAYLOAD = "[DONE]"

/** Every `data:` payload in order; blank lines, comments and other fields are skipped. Stops at [DONE]. */
internal fun ByteReadChannel.sseDataPayloads(): Flow<String> = flow {
    var line = readUTF8Line()
    while (line != null) {
        val payload = sseDataPayload(line)
        if (payload == DONE_PAYLOAD) break
        if (payload != null) emit(payload)
        line = readUTF8Line()
    }
}

/** The payload of a `data:` line, or null for a line to skip (blank, `:` comment, `event:`/`id:` fields). */
internal fun sseDataPayload(line: String): String? =
    if (line.isBlank() || line.startsWith(COMMENT_PREFIX) || !line.startsWith(DATA_PREFIX)) {
        null
    } else {
        line.removePrefix(DATA_PREFIX).trim()
    }

/**
 * Folds OpenAI-shaped stream chunks: text deltas pass straight through, tool-call fragments are joined by `index`,
 * and the finish reason + usage (sent only near the end) are kept for [finish]. Any parse problem throws
 * SerializationException / IllegalArgumentException, which the provider turns into INVALID_RESPONSE.
 */
internal class OpenRouterStream {
    private val toolCalls = sortedMapOf<Int, ToolCallParts>()
    private var finish: FinishReason? = null
    private var inputTokens: Int? = null
    private var outputTokens: Int? = null
    private var costUsd: BigDecimal? = null
    private var provider: String? = null
    private var generationId: String? = null
    private var cachedInputTokens = 0
    private var cacheWriteTokens = 0

    /** Reads one chunk; returns its text delta, or null when it has none. An `error` chunk throws STREAM_ERROR. */
    fun accept(payload: String): String? {
        val chunk = Json.parseToJsonElement(payload).asObject()
        if (chunk["error"] is JsonObject) throw ProviderException(ProviderError.STREAM_ERROR)
        chunk.string("id")?.let { generationId = it }
        chunk.string("provider")?.let { provider = it }
        (chunk["usage"] as? JsonObject)?.let(::readUsage)
        val choice = (chunk["choices"] as? JsonArray)?.firstOrNull()?.asObject()
        choice?.string("finish_reason")?.let { finish = finishReason(it) }
        val delta = choice?.get("delta") as? JsonObject
        (delta?.get("tool_calls") as? JsonArray)?.forEach(::addToolCallFragment)
        return delta?.string("content")?.takeIf { it.isNotEmpty() }
    }

    /** The closing events. A stream that ended without a finish reason was cut off: STREAM_ERROR. */
    fun finish(): List<ProviderEvent> {
        val reason = finish ?: throw ProviderException(ProviderError.STREAM_ERROR)
        val calls = toolCalls.values.map { it.toCall() }
        val done = ProviderEvent.Done(
            reason,
            inputTokens,
            outputTokens,
            costUsd,
            provider,
            generationId,
            cachedInputTokens,
            cacheWriteTokens,
        )
        return if (calls.isEmpty()) listOf(done) else listOf(ProviderEvent.ToolCalls(calls), done)
    }

    private fun readUsage(usage: JsonObject) {
        inputTokens = usage.int("prompt_tokens")
        outputTokens = usage.int("completion_tokens")
        // `cost` is a JSON float (USD). Its literal text goes straight into BigDecimal: no Double rounding. A negative
        // or unreadable cost counts as not reported: the gateway then prices the call from the token counts.
        costUsd = (usage["cost"] as? JsonPrimitive)?.takeUnless { it is JsonNull }?.content?.toBigDecimalOrNull()
            ?.takeIf { it.signum() >= 0 }
        // Prompt caching (M10 S4): `prompt_tokens_details.cached_tokens` = read from the cache, `cache_write_tokens`
        // = written to it. Both are part of prompt_tokens. Missing or negative = 0.
        val details = usage["prompt_tokens_details"] as? JsonObject
        cachedInputTokens = details?.int("cached_tokens")?.coerceAtLeast(0) ?: 0
        cacheWriteTokens = details?.int("cache_write_tokens")?.coerceAtLeast(0) ?: 0
    }

    private fun addToolCallFragment(element: JsonElement) {
        val fragment = element.asObject()
        val index = requireNotNull(fragment.int("index")) { "tool call without index" }
        val parts = toolCalls.getOrPut(index) { ToolCallParts() }
        fragment.string("id")?.takeIf { it.isNotEmpty() }?.let { parts.id = it }
        val function = fragment["function"] as? JsonObject
        function?.string("name")?.takeIf { it.isNotEmpty() }?.let { parts.name = it }
        function?.string("arguments")?.let { parts.arguments.append(it) }
    }

    private class ToolCallParts {
        var id: String? = null
        var name: String? = null
        val arguments = StringBuilder()

        fun toCall() = AiToolCall(
            id = requireNotNull(id) { "tool call without id" },
            name = requireNotNull(name) { "tool call without name" },
            argumentsJson = arguments.toString().ifEmpty { EMPTY_ARGUMENTS },
        )
    }

    private companion object {
        const val EMPTY_ARGUMENTS = "{}"

        fun finishReason(wire: String): FinishReason = when (wire) {
            "length" -> FinishReason.LENGTH
            "tool_calls" -> FinishReason.TOOL_CALLS
            "content_filter" -> FinishReason.CONTENT_FILTER
            "error" -> throw ProviderException(ProviderError.STREAM_ERROR)
            else -> FinishReason.STOP // "stop" and any provider-specific value
        }
    }
}

private fun JsonElement.asObject(): JsonObject = requireNotNull(this as? JsonObject) { "expected a JSON object" }

private fun JsonObject.string(key: String): String? = (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content

private fun JsonObject.int(key: String): Int? = (this[key] as? JsonPrimitive)?.takeUnless { it is JsonNull }?.intOrNull
