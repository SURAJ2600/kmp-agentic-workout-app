// Tests ApiClient against Ktor's MockEngine: no real server needed. We check the URL, JSON decoding, and how
// every kind of failure (API error body, HTML error page, no network) becomes one typed ApiResult.
package app.yeahbuddy.network

import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import kotlinx.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs

class ApiClientTest {

    private val jsonHeaders = headersOf(HttpHeaders.ContentType, "application/json")

    private fun client(engine: MockEngine) = ApiClient(engine, baseUrl = { "http://localhost:8080/" })

    @Test
    fun given_200_when_getConfig_then_callsV1Config_andDecodesBody() = runTest {
        var requestedUrl = ""
        val engine = MockEngine { request ->
            requestedUrl = request.url.toString()
            respond(CONFIG_JSON, headers = jsonHeaders)
        }

        val result = client(engine).getConfig()

        assertEquals("http://localhost:8080/v1/config", requestedUrl)
        val config = assertIs<ApiResult.Ok<ServerConfig>>(result).value.config
        assertEquals(50, config.dailyCredits)
        assertEquals("1.0.0", config.minAppVersion.android)
    }

    @Test
    fun given_callCancelled_when_getConfig_then_cancellationIsRethrown_notTurnedIntoAFailure() = runTest {
        // A screen closing cancels its coroutine; that must stop the work, not show "something went wrong".
        val engine = MockEngine { throw CancellationException("screen closed") }

        assertFailsWith<CancellationException> { client(engine).getConfig() }
    }

    @Test
    fun given_serverVersionHeader_when_getConfig_then_versionIsRead() = runTest {
        val engine = MockEngine {
            respond(
                CONFIG_JSON,
                headers = headersOf(
                    HttpHeaders.ContentType to listOf("application/json"),
                    "X-Server-Version" to listOf("0.1.0+abc1234"),
                ),
            )
        }

        val result = client(engine).getConfig()

        assertEquals("0.1.0+abc1234", assertIs<ApiResult.Ok<ServerConfig>>(result).value.serverVersion)
    }

    @Test
    fun given_noServerVersionHeader_when_getConfig_then_versionIsUnknown() = runTest {
        // An older server that doesn't send X-Server-Version yet.
        val engine = MockEngine { respond(CONFIG_JSON, headers = jsonHeaders) }

        val result = client(engine).getConfig()

        assertEquals("unknown", assertIs<ApiResult.Ok<ServerConfig>>(result).value.serverVersion)
    }

    @Test
    fun given_baseUrlChanges_when_nextCall_then_newBaseUrlIsUsed() = runTest {
        val requested = mutableListOf<String>()
        val engine = MockEngine { request ->
            requested += request.url.toString()
            respond(CONFIG_JSON, headers = jsonHeaders)
        }
        var base = "https://one.example.test/"
        val client = ApiClient(engine, baseUrl = { base })

        client.getConfig()
        base = "https://two.example.test/"
        client.getConfig()

        assertEquals(listOf("https://one.example.test/v1/config", "https://two.example.test/v1/config"), requested)
    }

    @Test
    fun given_4xxWithErrorBody_when_getConfig_then_apiErrorWithCodeAndRequestId() = runTest {
        val engine = MockEngine {
            respond(
                """
                    {"error":{"code":"credits_exhausted","message":"Daily credits used","requestId":"req-1",
                     "details":{"resetsAt":"x"}}}
                """.trimIndent(),
                status = HttpStatusCode.PaymentRequired,
                headers = jsonHeaders,
            )
        }

        val result = client(engine).getConfig()

        val error = assertIs<AppError.Api>(assertIs<ApiResult.Failure>(result).error)
        assertEquals("credits_exhausted", error.code)
        assertEquals("Daily credits used", error.message)
        assertEquals("req-1", error.requestId)
        assertEquals(402, error.httpStatus)
    }

    @Test
    fun given_htmlErrorPage_when_getConfig_then_apiErrorUnknownWithStatus_andHeaderRequestId() = runTest {
        // e.g. a load balancer's "502 Bad Gateway" page: no JSON body, but the status still matters.
        val engine = MockEngine {
            respond(
                "<html><body>Internal Server Error</body></html>",
                status = HttpStatusCode.InternalServerError,
                headers = headersOf(HttpHeaders.ContentType to listOf("text/html"), "X-Request-Id" to listOf("req-2")),
            )
        }

        val result = client(engine).getConfig()

        val error = assertIs<AppError.Api>(assertIs<ApiResult.Failure>(result).error)
        assertEquals(AppError.Api.UNKNOWN_CODE, error.code)
        assertEquals(500, error.httpStatus)
        assertEquals("req-2", error.requestId)
    }

    @Test
    fun given_200WithHtmlBody_when_getConfig_then_unexpected() = runTest {
        // A captive portal (hotel Wi-Fi login page) answers 200 with HTML instead of our JSON.
        val engine = MockEngine {
            respond("<html>Log in to Wi-Fi</html>", headers = headersOf(HttpHeaders.ContentType, "text/html"))
        }

        val result = client(engine).getConfig()

        assertIs<AppError.Unexpected>(assertIs<ApiResult.Failure>(result).error)
    }

    @Test
    fun given_networkFailure_when_getConfig_then_offline() = runTest {
        val engine = MockEngine { throw IOException("connection refused") }

        val result = client(engine).getConfig()

        assertEquals(AppError.Offline, assertIs<ApiResult.Failure>(result).error)
    }

    private companion object {
        val CONFIG_JSON = """
            {"minAppVersion":{"ios":"1.0.0","android":"1.0.0"},"helpVersion":1,"catalogVersion":1,
             "dailyCredits":50,"links":{"terms":"t","privacy":"p","support":"s"},"someNewField":true}
        """.trimIndent()
    }
}
