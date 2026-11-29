// OpenRouter (https://openrouter.ai) over Ktor's HTTP client: one POST /chat/completions with `stream:true`, the reply
// read as SSE (see SseLines.kt). Privacy: zero-data-retention endpoints only, no training, no `user` field, and
// response bodies are never logged or put in an exception (they can echo the prompt). No Ktor Logging plugin here.
package app.yeahbuddy.server.ai

import io.ktor.client.HttpClient
import io.ktor.client.network.sockets.ConnectTimeoutException
import io.ktor.client.plugins.HttpRequestTimeoutException
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.request.accept
import io.ktor.client.request.bearerAuth
import io.ktor.client.request.header
import io.ktor.client.request.preparePost
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.TextContent
import io.ktor.http.isSuccess
import io.ktor.utils.io.readRemaining
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.flow
import kotlinx.io.IOException
import kotlinx.io.readString
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import java.net.SocketTimeoutException

/** [baseUrl] e.g. `https://openrouter.ai/api/v1`; [appTitle] / [referer] identify the app on OpenRouter's side. */
class OpenRouterProvider(
    private val client: HttpClient,
    private val apiKey: String,
    private val baseUrl: String,
    private val appTitle: String,
    private val referer: String,
) : AiProvider {

    override fun stream(model: String, request: AiRequest, maxOutputTokens: Int): Flow<ProviderEvent> {
        val body = openRouterRequestBody(model, request, maxOutputTokens).toString()
        return streamChatCompletions(client, "${baseUrl.trimEnd('/')}/chat/completions", body) {
            bearerAuth(apiKey)
            header("X-Title", appTitle)
            header("HTTP-Referer", referer)
        }
    }
}

/**
 * POSTs an OpenAI-shaped `/chat/completions` body and streams the SSE answer as [ProviderEvent]s (shared by
 * OpenRouter and the dev-only Ollama provider). Cold; every failure is a [ProviderException].
 */
internal fun streamChatCompletions(
    client: HttpClient,
    url: String,
    body: String,
    headers: HttpRequestBuilder.() -> Unit,
): Flow<ProviderEvent> = flow {
    client.preparePost(url) {
        headers()
        accept(ContentType.Text.EventStream)
        setBody(TextContent(body, ContentType.Application.Json))
    }.execute { response ->
        if (!response.status.isSuccess()) throw ProviderException(errorFor(response))
        val stream = OpenRouterStream()
        response.bodyAsChannel().sseDataPayloads().collect { payload ->
            stream.accept(payload)?.let { emit(ProviderEvent.Text(it)) }
        }
        stream.finish().forEach { emit(it) }
    }
}.catch { throw it.toProviderFailure() } // `catch` only sees upstream (HTTP/parse) errors, never the collector's

/** The OpenAI-shaped request body. Never add a `user` field: OpenRouter would forward our user id to the vendor. */
internal fun openRouterRequestBody(model: String, request: AiRequest, maxOutputTokens: Int): JsonObject =
    buildJsonObject {
        chatCompletionsFields(model, request, maxOutputTokens, cacheSystem = supportsCacheControl(model))
        putJsonObject("provider") {
            put("zdr", true) // zero-data-retention endpoints only (a model without one fails with 404 → fallback)
            put("data_collection", "deny") // never an endpoint that trains on or stores prompts
        }
    }

/**
 * Anthropic and Google models cache a prompt prefix only when it is marked with `cache_control` (OpenAI and most
 * others cache automatically and reject unknown fields less gracefully), so only they get the marker.
 */
internal fun supportsCacheControl(model: String): Boolean = CACHE_CONTROL_VENDORS.any(model::startsWith)

private val CACHE_CONTROL_VENDORS = listOf("anthropic/", "google/")

/** model, messages, tools, stream, max_tokens, temperature and response_format: the fields every endpoint takes. */
internal fun JsonObjectBuilder.chatCompletionsFields(
    model: String,
    request: AiRequest,
    maxOutputTokens: Int,
    cacheSystem: Boolean,
) {
    put("model", model)
    putJsonArray("messages") { request.messages.forEach { add(it.toJson(cacheSystem)) } }
    if (request.tools.isNotEmpty()) putJsonArray("tools") { request.tools.forEach { add(it.toJson()) } }
    put("stream", true)
    put("max_tokens", maxOutputTokens)
    request.temperature?.let { put("temperature", it) }
    request.jsonSchema?.let { schema ->
        putJsonObject("response_format") {
            put("type", "json_schema")
            putJsonObject("json_schema") {
                put("name", "response")
                put("strict", true)
                put("schema", schema)
            }
        }
    }
}

private fun AiMessage.toJson(cacheSystem: Boolean): JsonObject = buildJsonObject {
    when (val message = this@toJson) {
        is AiMessage.System ->
            if (cacheSystem && message.cache) cachedSystem(message.text) else role("system", message.text)

        is AiMessage.User -> role("user", message.text)

        is AiMessage.Assistant -> {
            put("role", "assistant")
            put("content", message.text)
            if (message.toolCalls.isNotEmpty()) {
                putJsonArray("tool_calls") { message.toolCalls.forEach { addJsonObject { toolCall(it) } } }
            }
        }

        is AiMessage.ToolResult -> {
            role("tool", message.text)
            put("tool_call_id", message.toolCallId)
        }
    }
}

private fun JsonObjectBuilder.role(role: String, content: String) {
    put("role", role)
    put("content", content)
}

/** The system prompt as one text part with an `ephemeral` cache breakpoint: the provider caches everything up to it. */
private fun JsonObjectBuilder.cachedSystem(text: String) {
    put("role", "system")
    putJsonArray("content") {
        addJsonObject {
            put("type", "text")
            put("text", text)
            putJsonObject("cache_control") { put("type", "ephemeral") }
        }
    }
}

private fun JsonObjectBuilder.toolCall(call: AiToolCall) {
    put("id", call.id)
    put("type", "function")
    putJsonObject("function") {
        put("name", call.name)
        put("arguments", call.argumentsJson)
    }
}

private fun AiTool.toJson(): JsonObject = buildJsonObject {
    put("type", "function")
    putJsonObject("function") {
        put("name", name)
        put("description", description)
        put("parameters", parameters)
    }
}

private const val FIRST_SERVER_ERROR = 500
private const val LAST_SERVER_ERROR = 599
private const val MAX_ERROR_BODY_BYTES = 16_384L

/** Maps a non-2xx answer to our code. The body is only inspected for "unknown model", never logged or kept. */
internal suspend fun errorFor(response: HttpResponse): ProviderError = when (response.status) {
    HttpStatusCode.BadRequest ->
        if (isUnknownModel(response)) ProviderError.MODEL_NOT_FOUND else ProviderError.BAD_REQUEST

    HttpStatusCode.Unauthorized -> ProviderError.UNAUTHORIZED

    HttpStatusCode.PaymentRequired -> ProviderError.NO_CREDITS

    HttpStatusCode.Forbidden -> ProviderError.MODERATION

    HttpStatusCode.NotFound -> ProviderError.NO_ENDPOINT

    HttpStatusCode.RequestTimeout -> ProviderError.TIMEOUT

    HttpStatusCode.TooManyRequests -> ProviderError.RATE_LIMITED

    else ->
        if (response.status.value in FIRST_SERVER_ERROR..LAST_SERVER_ERROR) {
            ProviderError.SERVER
        } else {
            ProviderError.BAD_REQUEST
        }
}

/** OpenRouter answers an unknown model id with 400; its `error.code` / `error.message` tell it apart. */
private suspend fun isUnknownModel(response: HttpResponse): Boolean {
    val text = response.bodyAsChannel().readRemaining(MAX_ERROR_BODY_BYTES).readString()
    val error = runCatching { Json.parseToJsonElement(text) }.getOrNull()?.let { (it as? JsonObject)?.get("error") }
    val fields = error as? JsonObject ?: return false
    val code = (fields["code"] as? JsonPrimitive)?.content
    val message = (fields["message"] as? JsonPrimitive)?.content.orEmpty()
    return code == ProviderError.MODEL_NOT_FOUND.wire || message.contains(UNKNOWN_MODEL_MESSAGE, ignoreCase = true)
}

private const val UNKNOWN_MODEL_MESSAGE = "not a valid model"

/** Turns a transport / parse failure into a [ProviderException]. The original exception is dropped on purpose:
 *  its message can quote the response body (and so the prompt). Cancellation passes through untouched; any other
 *  surprise exception is a broken stream. JVM [Error]s (out of memory…) are not ours to hide. */
internal fun Throwable.toProviderFailure(): Throwable = when (this) {
    is ProviderException, is CancellationException -> this

    is HttpRequestTimeoutException, is ConnectTimeoutException, is SocketTimeoutException ->
        ProviderException(ProviderError.TIMEOUT)

    is IOException -> ProviderException(ProviderError.NETWORK)

    is SerializationException, is IllegalArgumentException ->
        ProviderException(ProviderError.INVALID_RESPONSE)

    is Exception -> ProviderException(ProviderError.STREAM_ERROR)

    else -> this
}
