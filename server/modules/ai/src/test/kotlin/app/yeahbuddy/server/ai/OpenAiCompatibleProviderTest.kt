// The dev-only Ollama provider against a fake OpenAI-compatible server (Ktor MockEngine — Ollama is never needed):
// the exact request (prefix stripped, no auth, no OpenRouter provider block, usage asked for), the shared SSE parsing
// and error mapping, and PrefixRoutingProvider sending only `ollama/…` ids there.
package app.yeahbuddy.server.ai

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.HttpRequestData
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.TextContent
import io.ktor.http.headersOf
import io.ktor.utils.io.ByteReadChannel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

class OpenAiCompatibleProviderTest {

    private val requests = mutableListOf<HttpRequestData>()

    private fun ollama(status: HttpStatusCode = HttpStatusCode.OK, vararg lines: String) = OpenAiCompatibleProvider(
        client = HttpClient(
            MockEngine { request ->
                requests += request
                respond(
                    content = ByteReadChannel(lines.joinToString("\n", postfix = "\n")),
                    status = status,
                    headers = headersOf(HttpHeaders.ContentType, ContentType.Text.EventStream.toString()),
                )
            },
        ),
        baseUrl = "http://localhost:11434/v1/",
    )

    private val prompt = AiRequest(listOf(AiMessage.System("rules", cache = true), AiMessage.User("hi")))

    @Test
    fun `posts to chat completions with the prefix stripped, no auth, no provider block, usage asked for`() = runTest {
        ollama(lines = arrayOf("""data: {"choices":[{"delta":{},"finish_reason":"stop"}]}""", "data: [DONE]"))
            .stream("ollama/qwen3:4b", prompt, 600).toList()

        val sent = requests.single()
        assertEquals("http://localhost:11434/v1/chat/completions", sent.url.toString())
        assertNull(sent.headers[HttpHeaders.Authorization])
        val expected = Json.parseToJsonElement(
            """{"model":"qwen3:4b",
               "messages":[{"role":"system","content":"rules"},{"role":"user","content":"hi"}],
               "stream":true,"max_tokens":600,"stream_options":{"include_usage":true}}""",
        )
        assertEquals(expected, Json.parseToJsonElement((sent.body as TextContent).text))
    }

    @Test
    fun `streams text and usage like OpenRouter`() = runTest {
        val events = ollama(
            lines = arrayOf(
                """data: {"id":"chatcmpl-1","choices":[{"delta":{"content":"Hi"}}]}""",
                """data: {"id":"chatcmpl-1","choices":[{"delta":{},"finish_reason":"stop"}]}""",
                """data: {"id":"chatcmpl-1","choices":[],"usage":{"prompt_tokens":40,"completion_tokens":2}}""",
                "data: [DONE]",
            ),
        ).stream("ollama/qwen3:4b", prompt, 600).toList()

        assertEquals(
            listOf(
                ProviderEvent.Text("Hi"),
                ProviderEvent.Done(FinishReason.STOP, 40, 2, null, null, "chatcmpl-1"),
            ),
            events,
        )
    }

    @Test
    fun `a model that is not pulled (404) is NO_ENDPOINT, so the route's fallback runs`() {
        val error = assertFailsWith<ProviderException> {
            runTest { ollama(HttpStatusCode.NotFound).stream("ollama/missing", prompt, 600).toList() }
        }
        assertEquals(ProviderError.NO_ENDPOINT, error.code)
    }

    @Test
    fun `prefix routing sends ollama ids to Ollama and every other id to the default provider`() = runTest {
        val seen = mutableListOf<String>()
        fun recording(name: String) = object : AiProvider {
            override fun stream(model: String, request: AiRequest, maxOutputTokens: Int): Flow<ProviderEvent> {
                seen += "$name:$model"
                return flowOf()
            }
        }
        val routing = PrefixRoutingProvider(recording("default"), mapOf("ollama/" to recording("ollama")))

        listOf("ollama/qwen3:4b", "google/gemini-3-flash", "local/coach", "xollama/x").forEach {
            routing.stream(it, prompt, 10).toList()
        }

        assertEquals(
            listOf(
                "ollama:ollama/qwen3:4b",
                "default:google/gemini-3-flash",
                "default:local/coach",
                "default:xollama/x",
            ),
            seen,
        )
    }
}
