// OpenRouterProvider against a fake OpenRouter (Ktor MockEngine — like OkHttp's MockWebServer, but in-process):
// the exact request JSON (privacy prefs, no `user`), the hand-parsed SSE stream, every HTTP status mapping, and
// that a broken body never leaks into an exception message. No real key, no network.
package app.yeahbuddy.server.ai

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.HttpResponseData
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.TextContent
import io.ktor.http.headersOf
import io.ktor.utils.io.ByteReadChannel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import kotlinx.io.IOException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import java.math.BigDecimal
import java.net.SocketTimeoutException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class OpenRouterProviderTest {

    private val requests = mutableListOf<HttpRequestData>()

    private fun provider(answer: suspend MockRequestHandleScope.(HttpRequestData) -> HttpResponseData) =
        OpenRouterProvider(
            client = HttpClient(
                MockEngine { request ->
                    requests += request
                    answer(request)
                },
            ),
            apiKey = "test-key",
            baseUrl = "https://openrouter.test/api/v1/",
            appTitle = "YeahBuddy",
            referer = "https://yeahbuddy.app",
        )

    private fun sseProvider(vararg lines: String) = provider {
        respond(
            content = ByteReadChannel(lines.joinToString("\n", postfix = "\n")),
            status = HttpStatusCode.OK,
            headers = headersOf(HttpHeaders.ContentType, ContentType.Text.EventStream.toString()),
        )
    }

    private fun statusProvider(status: Int, body: String = """{"error":{"code":$status,"message":"nope"}}""") =
        provider { respond(body, HttpStatusCode.fromValue(status)) }

    private val hello = AiRequest(listOf(AiMessage.User("hello")))

    private fun Flow<ProviderEvent>.failure(): ProviderException =
        assertFailsWith<ProviderException> { runTest { toList() } }

    private fun done(
        finish: FinishReason = FinishReason.STOP,
        input: Int? = 10,
        output: Int? = 2,
        cost: BigDecimal? = BigDecimal("0.0000123"),
    ) = ProviderEvent.Done(finish, input, output, cost, "Google", "gen-1")

    private val usageChunk =
        """data: {"id":"gen-1","provider":"Google","choices":[],""" +
            """"usage":{"prompt_tokens":10,"completion_tokens":2,"cost":0.0000123}}"""

    // ---- request ----

    @Test
    fun `sends the exact request JSON with privacy prefs, auth headers and no user field`() = runTest {
        val schema = Json.parseToJsonElement("""{"type":"object"}""").jsonObject
        val params = Json.parseToJsonElement("""{"type":"object","properties":{}}""").jsonObject
        val call = AiToolCall("call_1", "log_set", """{"reps":5}""")
        val request = AiRequest(
            messages = listOf(
                AiMessage.System("be kind"),
                AiMessage.User("hi"),
                AiMessage.Assistant(null, listOf(call)),
                AiMessage.ToolResult("call_1", "ok"),
                AiMessage.Assistant("done"),
            ),
            tools = listOf(AiTool("log_set", "Logs a set", params)),
            temperature = 0.5,
            jsonSchema = schema,
        )
        sseProvider("""data: {"choices":[{"delta":{},"finish_reason":"stop"}]}""").stream("m/x", request, 300).toList()

        val sent = requests.single()
        assertEquals(HttpMethod.Post, sent.method)
        assertEquals("https://openrouter.test/api/v1/chat/completions", sent.url.toString())
        assertEquals("Bearer test-key", sent.headers[HttpHeaders.Authorization])
        assertEquals("YeahBuddy", sent.headers["X-Title"])
        assertEquals("https://yeahbuddy.app", sent.headers["HTTP-Referer"])
        val body = sent.bodyJson()
        val expected = Json.parseToJsonElement(
            """
            {"model":"m/x",
             "messages":[
               {"role":"system","content":"be kind"},
               {"role":"user","content":"hi"},
               {"role":"assistant","content":null,"tool_calls":[
                 {"id":"call_1","type":"function","function":{"name":"log_set","arguments":"{\"reps\":5}"}}]},
               {"role":"tool","content":"ok","tool_call_id":"call_1"},
               {"role":"assistant","content":"done"}],
             "tools":[{"type":"function","function":{"name":"log_set","description":"Logs a set",
               "parameters":{"type":"object","properties":{}}}}],
             "stream":true,"max_tokens":300,"temperature":0.5,
             "response_format":{"type":"json_schema","json_schema":{"name":"response","strict":true,
               "schema":{"type":"object"}}},
             "provider":{"zdr":true,"data_collection":"deny"}}
            """,
        )
        assertEquals(expected, body)
        assertFalse("user" in body)
    }

    @Test
    fun `leaves out tools, temperature and response_format when not asked for`() = runTest {
        sseProvider("""data: {"choices":[{"delta":{},"finish_reason":"stop"}]}""").stream("m/x", hello, 50).toList()

        val expected = Json.parseToJsonElement(
            """{"model":"m/x","messages":[{"role":"user","content":"hello"}],"stream":true,"max_tokens":50,
               "provider":{"zdr":true,"data_collection":"deny"}}""",
        )
        assertEquals(expected, requests.single().bodyJson())
    }

    @Test
    fun `the flow is cold - nothing is sent until it is collected`() {
        sseProvider().stream("m/x", hello, 50)
        assertTrue(requests.isEmpty())
    }

    // ---- prompt caching (M10 S4) ----

    private val cachedPrompt = AiRequest(listOf(AiMessage.System("rules", cache = true), AiMessage.User("hi")))

    /** The `messages` JSON sent for [model]. */
    private fun sentMessages(model: String, request: AiRequest = cachedPrompt): String {
        runTest {
            sseProvider("""data: {"choices":[{"delta":{},"finish_reason":"stop"}]}""").stream(model, request, 50)
                .toList()
        }
        return requests.last().bodyJson()["messages"].toString()
    }

    @ParameterizedTest
    @CsvSource("anthropic/claude-haiku-4.5", "google/gemini-3-flash")
    fun `anthropic and google models get cache_control on the cached system part only`(model: String) {
        val expected = Json.parseToJsonElement(
            """[{"role":"system","content":[{"type":"text","text":"rules","cache_control":{"type":"ephemeral"}}]},
               {"role":"user","content":"hi"}]""",
        )
        assertEquals(expected.toString(), sentMessages(model))
    }

    @ParameterizedTest
    @CsvSource("openai/gpt-5-mini", "meta-llama/llama-4", "x-anthropic/model")
    fun `other models get a plain system string`(model: String) {
        assertEquals("""[{"role":"system","content":"rules"},{"role":"user","content":"hi"}]""", sentMessages(model))
    }

    @Test
    fun `a system block not marked for caching stays a plain string, also for anthropic`() {
        val plain = AiRequest(listOf(AiMessage.System("rules"), AiMessage.User("hi")))
        assertEquals(
            """[{"role":"system","content":"rules"},{"role":"user","content":"hi"}]""",
            sentMessages("anthropic/claude-haiku-4.5", plain),
        )
    }

    @Test
    fun `reads cached and cache-write tokens from prompt_tokens_details`() = runTest {
        val events = sseProvider(
            """data: {"choices":[{"delta":{"content":"x"},"finish_reason":"stop"}]}""",
            """data: {"choices":[],"usage":{"prompt_tokens":2000,"completion_tokens":3,""" +
                """"prompt_tokens_details":{"cached_tokens":1500,"cache_write_tokens":400}}}""",
            "data: [DONE]",
        ).stream("m/x", hello, 50).toList()

        assertEquals(ProviderEvent.Done(FinishReason.STOP, 2000, 3, null, null, null, 1500, 400), events.last())
    }

    @Test
    fun `missing or negative cache counts are 0`() = runTest {
        val events = sseProvider(
            """data: {"choices":[{"delta":{"content":"x"},"finish_reason":"stop"}]}""",
            """data: {"choices":[],"usage":{"prompt_tokens":5,"completion_tokens":3,""" +
                """"prompt_tokens_details":{"cached_tokens":-4}}}""",
            "data: [DONE]",
        ).stream("m/x", hello, 50).toList()

        val done = events.last() as ProviderEvent.Done
        assertEquals(0 to 0, done.cachedInputTokens to done.cacheWriteTokens)
    }

    // ---- stream ----

    @Test
    fun `streams text deltas, skips keep-alive comments and blank lines, stops at DONE`() = runTest {
        val events = sseProvider(
            ": OPENROUTER PROCESSING",
            "",
            """data: {"id":"gen-1","choices":[{"delta":{"role":"assistant","content":"Hel"}}]}""",
            ": OPENROUTER PROCESSING",
            """data: {"id":"gen-1","choices":[{"delta":{"content":""}}]}""",
            """data: {"id":"gen-1","choices":[{"delta":{"content":"lo"},"finish_reason":"stop"}]}""",
            usageChunk,
            "data: [DONE]",
            """data: {"choices":[{"delta":{"content":"after done"}}]}""",
        ).stream("m/x", hello, 50).toList()

        assertEquals(listOf(ProviderEvent.Text("Hel"), ProviderEvent.Text("lo"), done()), events)
    }

    @Test
    fun `keeps usage cost as an exact BigDecimal, also in exponent form`() = runTest {
        val events = sseProvider(
            """data: {"choices":[{"delta":{"content":"x"},"finish_reason":"stop"}]}""",
            """data: {"choices":[],"usage":{"prompt_tokens":1,"completion_tokens":1,"cost":1.5E-5}}""",
            "data: [DONE]",
        ).stream("m/x", hello, 50).toList()

        val cost = (events.last() as ProviderEvent.Done).costUsd
        assertEquals(0, BigDecimal("0.000015").compareTo(cost))
    }

    @ParameterizedTest
    @CsvSource("-1", "-0.000001", "'\"lots\"'", "'\"\"'")
    fun `a negative or unreadable usage cost counts as not reported`(cost: String) = runTest {
        val events = sseProvider(
            """data: {"choices":[{"delta":{"content":"x"},"finish_reason":"stop"}]}""",
            """data: {"choices":[],"usage":{"prompt_tokens":1,"completion_tokens":1,"cost":$cost}}""",
            "data: [DONE]",
        ).stream("m/x", hello, 50).toList()

        assertEquals(ProviderEvent.Done(FinishReason.STOP, 1, 1, null, null, null), events.last())
    }

    @Test
    fun `joins tool-call fragments split across chunks by index`() = runTest {
        val events = sseProvider(
            """data: {"choices":[{"delta":{"tool_calls":[{"index":0,"id":"call_a","type":"function",""" +
                """"function":{"name":"log_set","arguments":""}}]}}]}""",
            """data: {"choices":[{"delta":{"tool_calls":[{"index":1,"id":"call_b","type":"function",""" +
                """"function":{"name":"get_plan"}}]}}]}""",
            """data: {"choices":[{"delta":{"tool_calls":[{"index":0,"function":{"arguments":"{\"reps\""}}]}}]}""",
            """data: {"choices":[{"delta":{"tool_calls":[{"index":0,"function":{"arguments":":5}"}}]}}]}""",
            """data: {"choices":[{"delta":{},"finish_reason":"tool_calls"}]}""",
            usageChunk,
            "data: [DONE]",
        ).stream("m/x", hello, 50).toList()

        val calls = listOf(AiToolCall("call_a", "log_set", """{"reps":5}"""), AiToolCall("call_b", "get_plan", "{}"))
        assertEquals(listOf(ProviderEvent.ToolCalls(calls), done(FinishReason.TOOL_CALLS)), events)
    }

    @Test
    fun `an empty reply cut by length is a normal finish`() = runTest {
        val events = sseProvider(
            """data: {"choices":[{"delta":{"content":""},"finish_reason":"length"}]}""",
            "data: [DONE]",
        ).stream("m/x", hello, 50).toList()

        assertEquals(listOf(ProviderEvent.Done(FinishReason.LENGTH, null, null, null, null, null)), events)
    }

    @Test
    fun `a collector that stops early is not turned into a provider error`() = runTest {
        val events = sseProvider(
            """data: {"choices":[{"delta":{"content":"one"}}]}""",
            """data: {"choices":[{"delta":{"content":"two"},"finish_reason":"stop"}]}""",
            "data: [DONE]",
        ).stream("m/x", hello, 50).take(1).toList()

        assertEquals(listOf(ProviderEvent.Text("one")), events)
    }

    @Test
    fun `an error chunk mid-stream fails with STREAM_ERROR after the text already sent`() = runTest {
        val seen = mutableListOf<ProviderEvent>()
        val failure = assertFailsWith<ProviderException> {
            sseProvider(
                """data: {"choices":[{"delta":{"content":"Hel"}}]}""",
                """data: {"error":{"code":502,"message":"upstream died"},""" +
                    """"choices":[{"delta":{"content":""},"finish_reason":"error"}]}""",
            ).stream("m/x", hello, 50).collect { seen += it }
        }
        assertEquals(ProviderError.STREAM_ERROR, failure.code)
        assertEquals(listOf<ProviderEvent>(ProviderEvent.Text("Hel")), seen)
    }

    @Test
    fun `finish_reason error fails with STREAM_ERROR`() {
        val failure = sseProvider("""data: {"choices":[{"delta":{},"finish_reason":"error"}]}""")
            .stream("m/x", hello, 50).failure()
        assertEquals(ProviderError.STREAM_ERROR, failure.code)
    }

    @Test
    fun `a stream cut off before any finish reason fails with STREAM_ERROR`() {
        val failure = sseProvider("""data: {"choices":[{"delta":{"content":"Hel"}}]}""")
            .stream("m/x", hello, 50).failure()
        assertEquals(ProviderError.STREAM_ERROR, failure.code)
    }

    @Test
    fun `malformed JSON fails with INVALID_RESPONSE and the body never reaches the exception`() {
        val marker = "SECRET-PROMPT-MARKER"
        val failure = sseProvider("""data: {"choices":[{"delta":{"content":"$marker""")
            .stream("m/x", hello, 50).failure()

        assertEquals(ProviderError.INVALID_RESPONSE, failure.code)
        assertEquals("invalid_response", failure.message)
        assertNull(failure.cause)
        assertFalse(marker in failure.stackTraceToString())
    }

    @ParameterizedTest
    @CsvSource(
        "'data: [1,2]'",
        "'data: {\"choices\":[{\"delta\":{\"tool_calls\":[{\"id\":\"c\",\"function\":{\"name\":\"f\"}}]}}]}'",
        "'data: {\"choices\":[{\"delta\":{\"tool_calls\":[{\"index\":0,\"function\":{\"name\":\"f\"}}]}," +
            "\"finish_reason\":\"tool_calls\"}]}'",
    )
    fun `wrongly shaped chunks fail with INVALID_RESPONSE`(line: String) {
        val failure = sseProvider(line, "data: [DONE]").stream("m/x", hello, 50).failure()
        assertEquals(ProviderError.INVALID_RESPONSE, failure.code)
    }

    // ---- HTTP status and transport ----

    @ParameterizedTest
    @CsvSource(
        "400, BAD_REQUEST", "401, UNAUTHORIZED", "402, NO_CREDITS", "403, MODERATION", "404, NO_ENDPOINT",
        "408, TIMEOUT", "429, RATE_LIMITED", "500, SERVER", "502, SERVER", "503, SERVER", "418, BAD_REQUEST",
    )
    fun `maps every HTTP status to our error code, never echoing the body`(status: Int, expected: ProviderError) {
        val marker = "SECRET-PROMPT-MARKER"
        val failure = statusProvider(status, """{"error":{"code":$status,"message":"$marker"}}""")
            .stream("m/x", hello, 50).failure()

        assertEquals(expected, failure.code)
        assertEquals(expected.wire, failure.message)
        assertFalse(marker in failure.stackTraceToString())
    }

    @ParameterizedTest
    @CsvSource(
        "'{\"error\":{\"code\":400,\"message\":\"nope/model is not a valid model ID\"}}'",
        "'{\"error\":{\"code\":\"model_not_found\",\"message\":\"x\"}}'",
    )
    fun `a 400 for an unknown model is MODEL_NOT_FOUND`(body: String) {
        assertEquals(ProviderError.MODEL_NOT_FOUND, statusProvider(400, body).stream("m/x", hello, 50).failure().code)
    }

    @Test
    fun `a 400 with a non-JSON body is BAD_REQUEST`() {
        assertEquals(ProviderError.BAD_REQUEST, statusProvider(400, "<html>").stream("m/x", hello, 50).failure().code)
    }

    @Test
    fun `any other exception is STREAM_ERROR without its message`() {
        val failure = provider {
            throw IllegalStateException("marker: echoed prompt")
        }.stream("m/x", hello, 10).failure()

        assertEquals(ProviderError.STREAM_ERROR, failure.code)
        assertFalse("marker" in failure.message.orEmpty())
        assertNull(failure.cause)
    }

    @Test
    fun `a socket timeout is TIMEOUT and a broken connection is NETWORK`() {
        val timeout = provider { throw SocketTimeoutException("read timed out") }.stream("m/x", hello, 50).failure()
        val network = provider { throw IOException("connection reset") }.stream("m/x", hello, 50).failure()

        assertEquals(ProviderError.TIMEOUT, timeout.code)
        assertEquals(ProviderError.NETWORK, network.code)
    }

    private fun HttpRequestData.bodyJson(): JsonObject = Json.parseToJsonElement((body as TextContent).text).jsonObject
}
