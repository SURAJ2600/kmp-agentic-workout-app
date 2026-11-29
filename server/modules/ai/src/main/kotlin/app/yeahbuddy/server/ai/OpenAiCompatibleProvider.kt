// A local OpenAI-compatible server, i.e. Ollama (`ollama serve`, http://localhost:11434/v1), for trying the coach
// with a real (small) model on a laptop with no OpenRouter key. DEV ONLY: AiWiring refuses to start with
// OLLAMA_BASE_URL set outside local/dev. Route ids are `ollama/<name>` (e.g. `ollama/qwen3:4b`); the prefix is
// stripped before the call. No auth header, no OpenRouter `provider` block, no cache markers; usage is asked for
// with `stream_options.include_usage`. The base URL comes from config only, never from a request (no SSRF).
package app.yeahbuddy.server.ai

import io.ktor.client.HttpClient
import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

/** [baseUrl] includes `/v1`, e.g. `http://localhost:11434/v1`. */
class OpenAiCompatibleProvider(
    private val client: HttpClient,
    private val baseUrl: String,
    private val modelPrefix: String = OLLAMA_PREFIX,
) : AiProvider {

    override fun stream(model: String, request: AiRequest, maxOutputTokens: Int): Flow<ProviderEvent> {
        val body = openAiCompatibleBody(model.removePrefix(modelPrefix), request, maxOutputTokens).toString()
        return streamChatCompletions(client, "${baseUrl.trimEnd('/')}/chat/completions", body) {}
    }

    companion object {
        const val OLLAMA_PREFIX = "ollama/"
    }
}

internal fun openAiCompatibleBody(model: String, request: AiRequest, maxOutputTokens: Int): JsonObject =
    buildJsonObject {
        chatCompletionsFields(model, request, maxOutputTokens, cacheSystem = false)
        putJsonObject("stream_options") { put("include_usage", true) }
    }
