// "Every page needs a full admin session" checked against the REAL route tree: a route added later without
// requireAdmin { } fails here. Then every gated route is called without a cookie, with an unknown / expired cookie,
// for a suspended admin, and before the second step: none may answer, all send the browser to /login or /mfa.
package app.yeahbuddy.server.admin

import io.ktor.client.HttpClient
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.request.header
import io.ktor.client.request.request
import io.ktor.client.statement.HttpResponse
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.Application
import io.ktor.server.application.pluginOrNull
import io.ktor.server.config.MapApplicationConfig
import io.ktor.server.routing.HttpMethodRouteSelector
import io.ktor.server.routing.RoutingNode
import io.ktor.server.routing.RoutingRoot
import io.ktor.server.testing.testApplication
import org.junit.jupiter.api.Test
import org.testcontainers.junit.jupiter.Testcontainers
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.fail

@Testcontainers(disabledWithoutDocker = true)
class AdminRouteGateIT {

    private val h = AdminHarness()

    private data class Endpoint(val method: HttpMethod, val path: String, val gate: String?)

    private fun RoutingNode.endpoints(): List<Endpoint> = children.flatMap { child ->
        val method = (child.selector as? HttpMethodRouteSelector)?.method
        if (method != null) listOf(Endpoint(method, child.path(), child.gate())) else child.endpoints()
    }

    private fun RoutingNode.path(): String = generateSequence(this) { it.parent }.toList().reversed()
        .map { it.selector.toString() }
        .filter { it.startsWith("/") || (!it.startsWith("(") && !it.startsWith("<") && it.isNotEmpty()) }
        .joinToString("") { if (it.startsWith("/")) it else "/$it" }
        .replace(Regex("\\{[^}]+}"), "00000000-0000-7000-8000-000000000000")
        .ifEmpty { "/" }

    private fun RoutingNode.gate(): String? = generateSequence(this) { it.parent }
        .map { it.selector.toString() }
        .firstOrNull { it.startsWith("(admin ") }

    private val public = listOf("/login", "/session", "/healthz", "/readyz", "/static")

    private fun gatedApp(block: suspend (HttpClient, List<Endpoint>) -> Unit) = testApplication {
        environment { config = MapApplicationConfig() }
        lateinit var app: Application
        application {
            configureAdmin(h.ctx)
            app = this
        }
        startApplication()
        val endpoints = app.pluginOrNull(RoutingRoot)!!.endpoints()
        block(createClient { followRedirects = false }, endpoints)
    }

    private fun Endpoint.isPublic() = path == "/" || public.any { path == it || path.startsWith("$it/") }

    private suspend fun HttpClient.call(endpoint: Endpoint, setup: HttpRequestBuilder.() -> Unit = {}): HttpResponse =
        request(endpoint.path) {
            method = endpoint.method
            header(HttpHeaders.Origin, TEST_ORIGIN)
            setup()
        }

    @Test
    fun everyRoute_isPublicOnPurpose_orBehindTheGate() = gatedApp { _, endpoints ->
        assertTrue(endpoints.size > 3, "found the routes: $endpoints")
        endpoints.filterNot { it.isPublic() }.forEach { endpoint ->
            val expected = if (endpoint.path.startsWith("/mfa") || endpoint.path == "/logout") "session" else "admin"
            val gate = endpoint.gate ?: fail("$endpoint has no gate")
            assertTrue(gate.contains(expected), "$endpoint is behind $gate, expected a(n) $expected gate")
        }
    }

    @Test
    fun withoutAValidSession_everyGatedRoute_sendsTheBrowserToLogin() = gatedApp { client, endpoints ->
        val gated = endpoints.filterNot { it.isPublic() }
        val suspended = h.createAdmin(h.email("suspended"), totpSecret = Totp.newSecret())
        val suspendedSession = h.session(suspended)
        h.setAdmin(suspended) { it[AdminUsers.status] = AdminStatus.SUSPENDED }
        val expiring = h.signedIn(name = "expiring")

        val cases: Map<String, HttpRequestBuilder.() -> Unit> = mapOf(
            "no cookie" to {},
            "unknown cookie" to { header(HttpHeaders.Cookie, "${AdminSessionStore.COOKIE}=forged") },
            "suspended admin" to { write(suspendedSession) },
        )
        cases.forEach { (case, setup) ->
            gated.forEach { endpoint ->
                val response = client.call(endpoint, setup)
                assertEquals(HttpStatusCode.Found, response.status, "$case: $endpoint")
                assertEquals("/login", response.headers[HttpHeaders.Location], "$case: $endpoint")
            }
        }
        h.clock.advanceSeconds(h.config.sessionTtl.seconds + 1)
        gated.forEach { endpoint ->
            assertEquals("/login", client.call(endpoint) { write(expiring) }.headers[HttpHeaders.Location], "expired")
        }
    }

    @Test
    fun beforeTheSecondStep_panelRoutes_sendTheBrowserToTheCodePage() = gatedApp { client, endpoints ->
        val enrolled = h.session(h.createAdmin(h.email("enrolled"), totpSecret = Totp.newSecret()), mfa = false)
        val fresh = h.session(h.createAdmin(h.email("fresh")), mfa = false)

        endpoints.filter { it.gate?.contains("admin admin") == true || it.gate?.contains("super_admin") == true }
            .forEach { endpoint ->
                assertEquals(
                    "/mfa",
                    client.call(endpoint) {
                        write(enrolled)
                    }.headers[HttpHeaders.Location],
                    "$endpoint",
                )
                assertEquals("/mfa/setup", client.call(endpoint) { write(fresh) }.headers[HttpHeaders.Location])
            }
    }

    @Test
    fun htmxRequests_getHxRedirect_insteadOfARedirectThatWouldBeSwappedIntoThePage() = gatedApp { client, _ ->
        val response = client.call(Endpoint(HttpMethod.Get, HOME, null)) { header("HX-Request", "true") }

        assertEquals(HttpStatusCode.OK, response.status)
        assertEquals("/login", response.headers["HX-Redirect"])
    }

    @Test
    fun fullSession_opensThePanel() = gatedApp { client, _ ->
        val response = client.call(Endpoint(HttpMethod.Get, HOME, null)) { session(h.signedIn()) }

        assertEquals(HttpStatusCode.OK, response.status)
    }
}
