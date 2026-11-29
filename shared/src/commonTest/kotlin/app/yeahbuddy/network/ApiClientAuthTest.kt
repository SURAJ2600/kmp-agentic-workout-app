// ApiClient's authenticated calls on MockEngine: the Bearer header, the client headers, the account endpoints,
// and the 401 rule (refresh the token once, retry once, then give up).
package app.yeahbuddy.network

import app.yeahbuddy.auth.TokenProvider
import app.yeahbuddy.model.account.ConsentKinds
import app.yeahbuddy.model.account.ConsentUpdateItem
import app.yeahbuddy.model.account.ConsentUpdateRequest
import app.yeahbuddy.model.account.UpdateMeRequest
import app.yeahbuddy.model.account.UpsertMeRequest
import app.yeahbuddy.testing.FakeBackend
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.test.runTest
import kotlinx.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ApiClientAuthTest {

    private val backend = FakeBackend()

    /** Hands out "t1", "t2", … : a new token on every forced refresh. Records each ask. */
    private class CountingTokens(var signedIn: Boolean = true) : TokenProvider {
        val asks = mutableListOf<Boolean>()
        private var generation = 1

        override suspend fun idToken(forceRefresh: Boolean): String? {
            asks += forceRefresh
            if (!signedIn) return null
            if (forceRefresh) generation++
            return "t$generation"
        }
    }

    private val unauthenticated = FakeBackend.errorJson("unauthenticated")

    @Test
    fun given_signedIn_when_authenticatedCall_then_bearerTokenAndClientHeadersAreSent() = runTest {
        backend.api(CountingTokens()).getMe()

        val request = backend.requests.single().first
        assertEquals("Bearer t1", request.headers[HttpHeaders.Authorization])
        assertEquals("android", request.headers["X-Platform"])
        assertEquals("0.1.0", request.headers["X-Client-Version"])
    }

    @Test
    fun given_publicCall_when_getConfig_then_noTokenIsAskedOrSent_butClientHeadersAre() = runTest {
        val tokens = CountingTokens()

        backend.api(tokens).getConfig()

        val request = backend.requests.single().first
        assertNull(request.headers[HttpHeaders.Authorization])
        assertEquals("android", request.headers["X-Platform"])
        assertEquals(emptyList(), tokens.asks)
    }

    @Test
    fun given_nobodySignedIn_when_authenticatedCall_then_unauthenticated_andNothingIsSent() = runTest {
        val result = backend.api(CountingTokens(signedIn = false)).getMe()

        val error = assertIs<AppError.Api>(assertIs<ApiResult.Failure>(result).error)
        assertTrue(error.isUnauthenticated)
        assertEquals(401, error.httpStatus)
        assertEquals(emptyList(), backend.requests)
    }

    @Test
    fun given_401Unauthenticated_when_call_then_tokenIsRefreshedOnce_andRetrySucceeds() = runTest {
        val tokens = CountingTokens()
        backend.failNext("GET /v1/me", HttpStatusCode.Unauthorized, unauthenticated)

        val result = backend.api(tokens).getMe()

        assertIs<ApiResult.Ok<*>>(result)
        assertEquals(listOf(false, true), tokens.asks)
        assertEquals(listOf("GET /v1/me t1", "GET /v1/me t2"), backend.events)
    }

    @Test
    fun given_401Twice_when_call_then_givesUpAfterOneRetry_withUnauthenticated() = runTest {
        val tokens = CountingTokens()
        repeat(3) { backend.failNext("GET /v1/me", HttpStatusCode.Unauthorized, unauthenticated) }

        val result = backend.api(tokens).getMe()

        assertTrue(assertIs<AppError.Api>(assertIs<ApiResult.Failure>(result).error).isUnauthenticated)
        assertEquals(2, backend.requests.size)
        assertEquals(listOf(false, true), tokens.asks)
    }

    @Test
    fun given_401WithAnotherCode_when_call_then_noRefresh_noRetry() = runTest {
        // e.g. App Check enforcement: a new ID token wouldn't help.
        val tokens = CountingTokens()
        backend.failNext("GET /v1/me", HttpStatusCode.Unauthorized, FakeBackend.errorJson("app_check_failed"))

        val result = backend.api(tokens).getMe()

        assertEquals("app_check_failed", assertIs<AppError.Api>(assertIs<ApiResult.Failure>(result).error).code)
        assertEquals(listOf(false), tokens.asks)
        assertEquals(1, backend.requests.size)
    }

    @Test
    fun given_403_when_call_then_noRefresh() = runTest {
        val tokens = CountingTokens()
        backend.failNext("GET /v1/me", HttpStatusCode.Forbidden, FakeBackend.errorJson("forbidden"))

        backend.api(tokens).getMe()

        assertEquals(listOf(false), tokens.asks)
    }

    @Test
    fun given_tokenRefreshNeedsNetwork_when_offline_then_offline() = runTest {
        val api = backend.api { throw IOException("no network") }

        assertEquals(AppError.Offline, assertIs<ApiResult.Failure>(api.getMe()).error)
    }

    @Test
    fun given_accountEndpoints_when_called_then_methodsPathsAndBodiesMatchTheContract() = runTest {
        val api = backend.api(CountingTokens())

        api.upsertMe(UpsertMeRequest(timezone = "Europe/Berlin", locale = "de-DE", country = "DE"))
        api.updateMe(UpdateMeRequest(displayName = "Sam"))
        api.registerDevice(app.yeahbuddy.model.account.DeviceRegistration("i", "android"))
        api.updateConsents(ConsentUpdateRequest(listOf(ConsentUpdateItem(ConsentKinds.TERMS, true, "v1"))))
        api.getConsents()

        val sent = backend.requests.map { (request, body) -> Triple(request.method, request.url.encodedPath, body) }
        assertEquals(HttpMethod.Post to "/v1/me", sent[0].first to sent[0].second)
        assertEquals("""{"timezone":"Europe/Berlin","locale":"de-DE","country":"DE"}""", sent[0].third)
        assertEquals(HttpMethod.Patch to "/v1/me", sent[1].first to sent[1].second)
        assertEquals(HttpMethod.Post to "/v1/me/devices", sent[2].first to sent[2].second)
        assertEquals(HttpMethod.Put to "/v1/me/consents", sent[3].first to sent[3].second)
        assertEquals(HttpMethod.Get to "/v1/me/consents", sent[4].first to sent[4].second)
        assertEquals(
            "application/json",
            backend.requests[0].first.body.contentType?.withoutParameters().toString(),
        )
    }

    @Test
    fun given_deleteMe_when_called_then_idempotencyKeyIsSent() = runTest {
        backend.failNext(
            "DELETE /v1/me",
            HttpStatusCode.Accepted,
            """{"id":"r1","kind":"deletion","status":"queued","createdAt":"2026-11-18T09:30:00Z"}""",
        )

        val result = backend.api(CountingTokens()).deleteMe(idempotencyKey = "0193a4f0-0000-7000-8000-0000000000aa")

        assertEquals("r1", assertIs<ApiResult.Ok<app.yeahbuddy.model.account.DataRequestDto>>(result).value.id)
        val request = backend.requests.single().first
        assertEquals(HttpMethod.Delete, request.method)
        assertEquals("0193a4f0-0000-7000-8000-0000000000aa", request.headers["Idempotency-Key"])
    }

    @Test
    fun given_removeDevice_when_204_then_okUnit_andIdIsPathEncoded() = runTest {
        val result = backend.api(CountingTokens()).removeDevice("d 1")

        assertEquals(ApiResult.Ok(Unit), result)
        assertEquals("/v1/me/devices/d%201", backend.requests.single().first.url.encodedPath)
    }
}
