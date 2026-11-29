// Authenticated routes: Bearer ID token -> principal, 401 bodies, App Check modes (and that it runs before the ID
// token), and the per-user rate limit (60/min -> 429 rate_limited + Retry-After).
package app.yeahbuddy.server.core.auth

import app.yeahbuddy.server.core.http.installPlugins
import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.server.config.MapApplicationConfig
import io.ktor.server.response.respondText
import io.ktor.server.routing.get
import io.ktor.server.routing.routing
import io.ktor.server.testing.ApplicationTestBuilder
import io.ktor.server.testing.testApplication
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.slf4j.LoggerFactory
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class AuthPluginTest {

    private val guest = VerifiedUser(uid = "guest-1", provider = "anonymous", email = null, emailVerified = false)
    private val lifter =
        VerifiedUser(uid = "lifter-1", provider = "google", email = "l@example.test", emailVerified = true)
    private val verifier = FakeIdTokenVerifier(mapOf("guest-token" to guest, "lifter-token" to lifter))

    private val appCheckLogger = LoggerFactory.getLogger(APP_CHECK_LOGGER_NAME) as Logger
    private val appCheckLines = ListAppender<ILoggingEvent>()

    @BeforeTest
    fun attach() {
        appCheckLines.start()
        appCheckLogger.addAppender(appCheckLines)
    }

    @AfterTest
    fun detach() {
        appCheckLogger.detachAppender(appCheckLines)
    }

    private fun authApp(
        appCheckMode: AppCheckMode = AppCheckMode.OFF,
        perMinute: Int = ApiAuth.DEFAULT_REQUESTS_PER_MINUTE,
        block: suspend ApplicationTestBuilder.() -> Unit,
    ) = testApplication {
        environment { config = MapApplicationConfig() }
        application {
            installPlugins()
            installApiAuth(
                ApiAuth(
                    idTokens = verifier,
                    appCheckMode = appCheckMode,
                    appCheckTokens = { it == "good-app-check" },
                    requestsPerMinute = perMinute,
                ),
            )
            routing {
                get("/public") { call.respondText("open") }
                authenticatedUser {
                    get("/me") { call.respondText("${call.user.uid} ${call.user.provider} ${call.user.isGuest}") }
                    get("/sensitive") {
                        call.requireNotRevoked()
                        call.respondText("ok ${call.user.uid}")
                    }
                }
            }
        }
        block()
    }

    private suspend fun ApplicationTestBuilder.getMe(token: String? = "lifter-token", appCheck: String? = null) =
        client.get("/me") {
            token?.let { header(HttpHeaders.Authorization, "Bearer $it") }
            appCheck?.let { header(APP_CHECK_HEADER, it) }
        }

    private suspend fun HttpResponse.errorCode(): String = Json.parseToJsonElement(
        bodyAsText(),
    ).jsonObject.getValue("error").jsonObject.getValue("code").jsonPrimitive.content

    private suspend fun assertError(response: HttpResponse, status: HttpStatusCode, code: String) {
        assertEquals(status, response.status)
        assertEquals(code, response.errorCode())
        val requestId = Json.parseToJsonElement(
            response.bodyAsText(),
        ).jsonObject.getValue("error").jsonObject["requestId"]
        assertNotNull(requestId)
    }

    @Test
    fun validBearerToken_reachesTheRoute_asThatUser() = authApp {
        val response = getMe("lifter-token")

        assertEquals(HttpStatusCode.OK, response.status)
        assertEquals("lifter-1 google false", response.bodyAsText())
        assertEquals("guest-1 anonymous true", getMe("guest-token").bodyAsText())
        assertEquals(false, verifier.lastCheckRevoked)
    }

    @Test
    fun missingHeader_is401Unauthenticated_withBearerChallenge() = authApp {
        val response = getMe(token = null)

        assertError(response, HttpStatusCode.Unauthorized, "unauthenticated")
        assertEquals("Bearer", response.headers[HttpHeaders.WWWAuthenticate])
    }

    @Test
    fun wrongScheme_orEmptyToken_is401() = authApp {
        // A token the verifier WOULD accept, under the wrong scheme, is still refused.
        assertError(
            client.get("/me") { header(HttpHeaders.Authorization, "Basic lifter-token") },
            HttpStatusCode.Unauthorized,
            "unauthenticated",
        )
        assertError(
            client.get("/me") { header(HttpHeaders.Authorization, "Bearer") },
            HttpStatusCode.Unauthorized,
            "unauthenticated",
        )
    }

    @Test
    fun tokenTheVerifierRejects_is401_andIsNeverEchoed() = authApp {
        val response = getMe("forged-token")

        assertError(response, HttpStatusCode.Unauthorized, "unauthenticated")
        assertFalse("forged-token" in response.bodyAsText())
    }

    @Test
    fun publicRoutes_needNoToken() = authApp {
        assertEquals(HttpStatusCode.OK, client.get("/public").status)
    }

    @Test
    fun appCheckOff_ignoresTheHeader() = authApp(AppCheckMode.OFF) {
        assertEquals(HttpStatusCode.OK, getMe(appCheck = null).status)
        assertTrue(appCheckLines.list.isEmpty())
    }

    @Test
    fun appCheckMonitor_logsMissingAndInvalid_butLetsTheRequestThrough() = authApp(AppCheckMode.MONITOR) {
        assertEquals(HttpStatusCode.OK, getMe(appCheck = null).status)
        assertEquals(HttpStatusCode.OK, getMe(appCheck = "fake-app-check").status)
        assertEquals(HttpStatusCode.OK, getMe(appCheck = "good-app-check").status)

        val lines = appCheckLines.list.map { it.formattedMessage }
        assertEquals(listOf("app_check=missing mode=monitor", "app_check=invalid mode=monitor"), lines)
    }

    @Test
    fun appCheckEnforce_rejectsMissingAndInvalid_with401AppCheckFailed() = authApp(AppCheckMode.ENFORCE) {
        assertError(getMe(appCheck = null), HttpStatusCode.Unauthorized, "app_check_failed")
        assertError(getMe(appCheck = "fake-app-check"), HttpStatusCode.Unauthorized, "app_check_failed")
        assertEquals(HttpStatusCode.OK, getMe(appCheck = "good-app-check").status)
    }

    @Test
    fun appCheck_runsBeforeTheIdToken() = authApp(AppCheckMode.ENFORCE) {
        assertError(getMe(token = null, appCheck = null), HttpStatusCode.Unauthorized, "app_check_failed")
        assertError(getMe(token = null, appCheck = "good-app-check"), HttpStatusCode.Unauthorized, "unauthenticated")
    }

    @Test
    fun rateLimit_61stRequestInAMinute_is429WithRetryAfter_perUser() = authApp {
        repeat(60) { assertEquals(HttpStatusCode.OK, getMe("lifter-token").status, "request ${it + 1}") }

        val limited = getMe("lifter-token")
        assertError(limited, HttpStatusCode.TooManyRequests, "rate_limited")
        val retryAfter = assertNotNull(limited.headers[HttpHeaders.RetryAfter]).toLong()
        assertTrue(retryAfter in 1..60, "Retry-After=$retryAfter")

        // Another user has their own budget.
        assertEquals(HttpStatusCode.OK, getMe("guest-token").status)
    }

    @Test
    fun rejectedTokens_doNotSpendAUsersBudget() = authApp(perMinute = 2) {
        repeat(5) { getMe("forged-token") }

        assertEquals(HttpStatusCode.OK, getMe("lifter-token").status)
        assertEquals(HttpStatusCode.OK, getMe("lifter-token").status)
        assertEquals(HttpStatusCode.TooManyRequests, getMe("lifter-token").status)
    }

    @Test
    fun requireNotRevoked_checksRevocation_andRejectsARevokedSession() = authApp {
        val ok = client.get("/sensitive") { header(HttpHeaders.Authorization, "Bearer lifter-token") }
        assertEquals("ok lifter-1", ok.bodyAsText())
        assertEquals(true, verifier.lastCheckRevoked)

        verifier.revoked = setOf("lifter-token")
        // The normal check still passes (the token itself is fine), the sensitive one does not.
        assertEquals(HttpStatusCode.OK, getMe("lifter-token").status)
        val revoked = client.get("/sensitive") { header(HttpHeaders.Authorization, "Bearer lifter-token") }
        assertError(revoked, HttpStatusCode.Unauthorized, "unauthenticated")
    }
}
