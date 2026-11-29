// Security basics every service gets from installPlugins(): headers, CORS allow-list, body limit,
// strict request ids, path-only 404s and the X-Server-Version header. (/healthz: ServiceBasicsTest.)
package app.yeahbuddy.server.core.http

import app.yeahbuddy.server.core.BuildInfo
import app.yeahbuddy.server.core.HttpConfig
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.options
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.server.config.MapApplicationConfig
import io.ktor.server.request.receive
import io.ktor.server.request.receiveText
import io.ktor.server.response.respond
import io.ktor.server.response.respondText
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.routing
import io.ktor.server.testing.ApplicationTestBuilder
import io.ktor.server.testing.testApplication
import kotlinx.serialization.json.JsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SecurityTest {

    private val allowedOrigin = "http://localhost:4173"
    private val twoMegabytes = ByteArray(2 * 1024 * 1024) { 'a'.code.toByte() }

    private fun securedApp(block: suspend ApplicationTestBuilder.() -> Unit) = testApplication {
        environment { config = MapApplicationConfig() }
        application {
            installPlugins(HttpConfig(corsAllowedOrigins = listOf(allowedOrigin)))
            routing {
                get("/hello") { call.respondText("hi") }
                post("/echo") { call.respondText(call.receiveText().length.toString()) }
                post("/echo-json") { call.respond(call.receive<JsonObject>()) }
            }
        }
        block()
    }

    @Test
    fun responses_haveSecurityHeaders_andNoServerHeader() = securedApp {
        val headers = client.get("/hello").headers

        assertEquals("nosniff", headers["X-Content-Type-Options"])
        assertEquals("no-referrer", headers["Referrer-Policy"])
        assertEquals("DENY", headers["X-Frame-Options"])
        assertEquals("default-src 'none'; frame-ancestors 'none'", headers["Content-Security-Policy"])
        assertTrue(headers["Strict-Transport-Security"].orEmpty().startsWith("max-age="))
        assertNull(headers[HttpHeaders.Server])
    }

    // The admin panel renders HTML, so it passes its own CSP; every other service keeps the locked-down default.
    @Test
    fun pageSecurity_replacesCspAndReferrerPolicy_onlyForTheServiceThatAsks() = testApplication {
        environment { config = MapApplicationConfig() }
        application {
            installPlugins(
                page = PageSecurity("default-src 'self'", "same-origin", mapOf("/login" to "script-src 'self' x")),
            )
            routing {
                get("/page") { call.respondText("<p>hi</p>") }
                get("/login") { call.respondText("<p>sign in</p>") }
            }
        }
        val headers = client.get("/page").headers

        assertEquals("default-src 'self'", headers["Content-Security-Policy"])
        assertEquals(listOf("script-src 'self' x"), client.get("/login").headers.getAll("Content-Security-Policy"))
        assertEquals(listOf("default-src 'self'"), client.get("/login/x").headers.getAll("Content-Security-Policy"))
        assertEquals("same-origin", headers["Referrer-Policy"])
        assertEquals("DENY", headers["X-Frame-Options"])
        assertEquals(API_CONTENT_SECURITY_POLICY, PageSecurity().contentSecurityPolicy)
    }

    @Test
    fun allowedOrigin_getsCorsHeader() = securedApp {
        val response = client.get("/hello") { header(HttpHeaders.Origin, allowedOrigin) }

        assertEquals(allowedOrigin, response.headers[HttpHeaders.AccessControlAllowOrigin])
        assertNull(response.headers[HttpHeaders.AccessControlAllowCredentials])
    }

    @Test
    fun allowedOrigin_preflightForJsonPost_isAllowed() = securedApp {
        val response = client.options("/echo-json") {
            header(HttpHeaders.Origin, allowedOrigin)
            header(HttpHeaders.AccessControlRequestMethod, "POST")
            header(HttpHeaders.AccessControlRequestHeaders, "content-type,x-request-id")
        }

        assertEquals(HttpStatusCode.OK, response.status)
        assertEquals(allowedOrigin, response.headers[HttpHeaders.AccessControlAllowOrigin])
    }

    @Test
    fun disallowedOrigin_getsNoCorsHeader() = securedApp {
        val response = client.get("/hello") { header(HttpHeaders.Origin, "https://evil.example") }

        assertNull(response.headers[HttpHeaders.AccessControlAllowOrigin])
    }

    @Test
    fun bodyOverLimit_returns413_withErrorShapeAndRequestId() = securedApp {
        val response = client.post("/echo") {
            header(HttpHeaders.XRequestId, "req-big-1")
            contentType(ContentType.Text.Plain)
            setBody(twoMegabytes)
        }

        assertEquals(HttpStatusCode.PayloadTooLarge, response.status)
        val body = response.bodyAsText()
        assertTrue(body.contains(""""code":"payload_too_large""""), body)
        assertTrue(body.contains(""""requestId":"req-big-1""""), body)
    }

    @Test
    fun jsonBodyOverLimit_returns413() = securedApp {
        val response = client.post("/echo-json") {
            contentType(ContentType.Application.Json)
            setBody("""{"pad":"${"a".repeat(2 * 1024 * 1024)}"}""")
        }

        assertEquals(HttpStatusCode.PayloadTooLarge, response.status)
        assertTrue(response.bodyAsText().contains(""""code":"payload_too_large""""))
    }

    @Test
    fun bodyUnderLimit_isAccepted() = securedApp {
        val response = client.post("/echo") {
            contentType(ContentType.Text.Plain)
            setBody("x".repeat(1000))
        }

        assertEquals(HttpStatusCode.OK, response.status)
        assertEquals("1000", response.bodyAsText())
    }

    // A raw "\n" can't reach us (HTTP clients and parsers reject it), but a tab is a legal header character.
    @Test
    fun requestId_withControlCharacter_isReplacedByGeneratedId() = securedApp {
        val response = client.get("/hello") { header(HttpHeaders.XRequestId, "a\tb") }

        val echoed = response.headers[HttpHeaders.XRequestId].orEmpty()
        assertNotEquals("a\tb", echoed)
        assertTrue(Regex("[A-Za-z0-9._-]{1,64}").matches(echoed), "generated id: $echoed")
    }

    @Test
    fun requestId_longerThan64_isReplaced() = securedApp {
        val tooLong = "a".repeat(65)
        val echoed = client.get("/hello") { header(HttpHeaders.XRequestId, tooLong) }.headers[HttpHeaders.XRequestId]

        assertNotEquals(tooLong, echoed)
    }

    @Test
    fun requestId_withUnsafeCharacters_isReplaced() = securedApp {
        val unsafe = """x" ,"admin":true"""
        val echoed = client.get("/hello") { header(HttpHeaders.XRequestId, unsafe) }.headers[HttpHeaders.XRequestId]

        assertNotEquals(unsafe, echoed)
    }

    @Test
    fun requestId_valid_isEchoed() = securedApp {
        val echoed = client.get("/hello") {
            header(HttpHeaders.XRequestId, "req-OK_1.2")
        }.headers[HttpHeaders.XRequestId]

        assertEquals("req-OK_1.2", echoed)
    }

    @Test
    fun notFound_messageHasPathButNoQueryString() = securedApp {
        val body = client.get("/email/unsubscribe?token=secret-token-123").bodyAsText()

        assertTrue(body.contains("/email/unsubscribe"), body)
        assertFalse(body.contains("secret-token-123"), body)
        assertFalse(body.contains("token="), body)
    }

    @Test
    fun serverVersionHeader_isOnSuccessAndErrorResponses() = securedApp {
        assertEquals(BuildInfo.current.full, client.get("/hello").headers[SERVER_VERSION_HEADER])
        assertEquals(BuildInfo.current.full, client.get("/missing").headers[SERVER_VERSION_HEADER])
    }
}
