// GET /v1/catalog on MockEngine: the `since` parameter, the ETag round trip, and 304 as "nothing new" (not an error,
// which every other non-2xx is).
package app.yeahbuddy.network

import app.yeahbuddy.auth.TokenProvider
import app.yeahbuddy.testing.CatalogFixtures
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull

class ApiClientCatalogTest {

    private val signedIn = TokenProvider { "t1" }

    private fun client(engine: MockEngine) = ApiClient(engine, baseUrl = {
        "http://localhost:8080/"
    }, tokens = signedIn)

    @Test
    fun given_200_when_getCatalog_then_sendsSince_andParsesDeltaAndEtag() = runTest {
        var url = ""
        val body = CatalogFixtures.json(CatalogFixtures.delta(7, CatalogFixtures.exercise("e1")))
        val engine = MockEngine { request ->
            url = request.url.toString()
            respond(
                body,
                headers = headersOf(
                    HttpHeaders.ContentType to listOf("application/json"),
                    HttpHeaders.ETag to listOf("\"catalog-7-3\""),
                ),
            )
        }

        val result = client(engine).getCatalog(since = 3, etag = null)

        assertEquals("http://localhost:8080/v1/catalog?since=3", url)
        val updated = assertIs<CatalogFetch.Updated>(assertIs<ApiResult.Ok<CatalogFetch>>(result).value)
        assertEquals(7, updated.delta.version)
        assertEquals("e1", updated.delta.exercises.single().id)
        assertEquals("\"catalog-7-3\"", updated.etag)
    }

    @Test
    fun given_etag_when_getCatalog_then_ifNoneMatchSent_andBearerToken() = runTest {
        var ifNoneMatch: String? = null
        var auth: String? = null
        val engine = MockEngine { request ->
            ifNoneMatch = request.headers[HttpHeaders.IfNoneMatch]
            auth = request.headers[HttpHeaders.Authorization]
            respond("", HttpStatusCode.NotModified)
        }

        client(engine).getCatalog(since = 7, etag = "\"catalog-7-7\"")

        assertEquals("\"catalog-7-7\"", ifNoneMatch)
        assertEquals("Bearer t1", auth)
    }

    @Test
    fun given_noEtag_when_getCatalog_then_noIfNoneMatchHeader() = runTest {
        var ifNoneMatch: String? = "unset"
        val engine = MockEngine { request ->
            ifNoneMatch = request.headers[HttpHeaders.IfNoneMatch]
            respond("", HttpStatusCode.NotModified)
        }

        client(engine).getCatalog(since = 0, etag = null)

        assertNull(ifNoneMatch)
    }

    @Test
    fun given_304_when_getCatalog_then_notModified_notAFailure() = runTest {
        val engine = MockEngine { respond("", HttpStatusCode.NotModified) }

        val result = client(engine).getCatalog(since = 7, etag = "\"catalog-7-7\"")

        assertEquals(ApiResult.Ok(CatalogFetch.NotModified), result)
    }

    @Test
    fun given_304_when_otherEndpoint_then_stillAFailure() = runTest {
        // Only the conditional catalog GET treats 304 as success.
        val engine = MockEngine { respond("", HttpStatusCode.NotModified) }

        val result = client(engine).getMe()

        assertEquals(304, assertIs<AppError.Api>(assertIs<ApiResult.Failure>(result).error).httpStatus)
    }

    @Test
    fun given_400_when_getCatalog_then_apiFailureWithCode() = runTest {
        val engine = MockEngine {
            respond(
                """{"error":{"code":"invalid_request","message":"since must be >= 0","requestId":"r1"}}""",
                HttpStatusCode.BadRequest,
                headersOf(HttpHeaders.ContentType, "application/json"),
            )
        }

        val result = client(engine).getCatalog(since = 0, etag = null)

        assertEquals("invalid_request", assertIs<AppError.Api>(assertIs<ApiResult.Failure>(result).error).code)
    }
}
