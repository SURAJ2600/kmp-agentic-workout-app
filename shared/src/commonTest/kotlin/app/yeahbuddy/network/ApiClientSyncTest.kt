// POST /v1/sync/push and GET /v1/sync/pull on MockEngine: paths, parameters and body, the 30 s timeout that only these
// two calls get, and a 429's Retry-After carried on the error.
package app.yeahbuddy.network

import app.yeahbuddy.auth.TokenProvider
import app.yeahbuddy.model.sync.PullResult
import app.yeahbuddy.model.sync.PushRequest
import app.yeahbuddy.model.sync.PushResult
import app.yeahbuddy.model.sync.SyncChange
import app.yeahbuddy.model.sync.WorkoutDto
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.client.plugins.HttpTimeoutCapability
import io.ktor.client.request.HttpRequestData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.time.Instant

class ApiClientSyncTest {

    private val requests = mutableListOf<Pair<HttpRequestData, String>>()

    private fun client(status: HttpStatusCode = HttpStatusCode.OK, body: String, retryAfter: String? = null) =
        ApiClient(
            MockEngine { request ->
                requests += request to request.body.toByteArray().decodeToString()
                val headers = listOfNotNull(
                    HttpHeaders.ContentType to listOf("application/json"),
                    retryAfter?.let { HttpHeaders.RetryAfter to listOf(it) },
                )
                respond(body, status, headersOf(*headers.toTypedArray()))
            },
            baseUrl = { "http://localhost:8080/" },
            tokens = TokenProvider { "t1" },
        )

    private fun timeoutOf(request: HttpRequestData) = request.getCapabilityOrNull(HttpTimeoutCapability)

    @Test
    fun given_changes_when_pushed_then_postedAsJson_andAnswerParsed() = runTest {
        val now = Instant.parse("2026-11-24T10:00:00Z")
        val change = SyncChange.of("c1", WorkoutDto("w1", now, null, "empty", null, null, null, null, now, false))
        val api = client(body = """{"applied":["c1"],"skipped":[],"rejected":[]}""")

        val result = api.syncPush(PushRequest(listOf(change)))

        assertEquals(
            PushResult(listOf("c1"), emptyList(), emptyList()),
            assertIs<ApiResult.Ok<PushResult>>(result).value,
        )
        val (request, body) = requests.single()
        assertEquals("POST", request.method.value)
        assertEquals("http://localhost:8080/v1/sync/push", request.url.toString())
        assertEquals("Bearer t1", request.headers[HttpHeaders.Authorization])
        assertEquals(PushRequest(listOf(change)), Json.decodeFromString<PushRequest>(body))
    }

    @Test
    fun given_sinceAndLimit_when_pulled_then_bothSent_andPageParsed() = runTest {
        val api = client(
            body = """{"cursor":42,"hasMore":true,"workouts":[],"workoutExercises":[],"sets":[],""" +
                """"personalRecords":[],"userExerciseSettings":[]}""",
        )

        val page = assertIs<ApiResult.Ok<PullResult>>(api.syncPull(since = 7, limit = 500)).value

        assertEquals("http://localhost:8080/v1/sync/pull?since=7&limit=500", requests.single().first.url.toString())
        assertEquals(42L, page.cursor)
        assertEquals(true, page.hasMore)
    }

    @Test
    fun given_syncCalls_when_sent_then_30sTimeout_whileOtherCallsKeep10s() = runTest {
        val api = client(body = "{}")

        api.syncPull(since = 0, limit = 1)
        api.syncPush(PushRequest(emptyList()))
        api.getMe()

        assertEquals(30_000L, timeoutOf(requests[0].first)?.requestTimeoutMillis)
        assertEquals(30_000L, timeoutOf(requests[1].first)?.requestTimeoutMillis)
        assertEquals(10_000L, timeoutOf(requests[2].first)?.requestTimeoutMillis)
    }

    @Test
    fun given_429WithRetryAfter_when_pushed_then_errorCarriesTheSeconds() = runTest {
        val api = client(HttpStatusCode.TooManyRequests, ERROR_429, retryAfter = "120")

        val error = assertIs<AppError.Api>(assertIs<ApiResult.Failure>(api.syncPush(PushRequest(emptyList()))).error)

        assertEquals(429, error.httpStatus)
        assertEquals(120L, error.retryAfterSeconds)
    }

    @Test
    fun given_429WithAnHttpDateRetryAfter_when_pulled_then_noSeconds() = runTest {
        val api = client(HttpStatusCode.TooManyRequests, ERROR_429, retryAfter = "Wed, 21 Oct 2026 07:28:00 GMT")

        val error = assertIs<AppError.Api>(assertIs<ApiResult.Failure>(api.syncPull(0, 1)).error)

        assertNull(error.retryAfterSeconds)
    }

    private companion object {
        const val ERROR_429 = """{"error":{"code":"rate_limited","message":"Slow down","requestId":"r1"}}"""
    }
}
