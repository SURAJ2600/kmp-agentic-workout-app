// Smoke test without a database: the admin service starts, answers /healthz, and its pages are locked down by the
// admin CSP (own files only, no inline script or style) while keeping every other security header from :server:core.
package app.yeahbuddy.server.admin

import app.yeahbuddy.server.core.auth.FakeIdTokenVerifier
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.server.config.MapApplicationConfig
import io.ktor.server.testing.ApplicationTestBuilder
import io.ktor.server.testing.testApplication
import org.jetbrains.exposed.v1.jdbc.Database
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AdminHealthTest {

    // Exposed connects lazily: nothing here touches the database.
    private val ctx = AdminContext(
        db = AdminDb(Database.connect("jdbc:postgresql://localhost:1/none", user = "x", password = "x")),
        config = AdminConfig(
            publicOrigin = TEST_ORIGIN,
            totpKey = ByteArray(TotpCipher.KEY_BYTES),
            bootstrapEmail = null,
            firebaseWeb = FirebaseWebConfig("demo-api-key", "localhost", "demo-yeahbuddy", "http://localhost:9099"),
            mediaDir = Path.of("build/none"),
        ),
        idTokens = FakeIdTokenVerifier(emptyMap()),
    )

    private fun app(block: suspend ApplicationTestBuilder.() -> Unit) = testApplication {
        environment { config = MapApplicationConfig() }
        application { configureAdmin(ctx) }
        block()
    }

    @Test
    fun healthz_returnsOk() = app {
        assertEquals(HttpStatusCode.OK, client.get("/healthz").status)
    }

    @Test
    fun pages_getTheAdminCsp_andSameOriginReferrer() = app {
        // Every page but /login: own scripts only, nothing framed, no calls anywhere else.
        val headers = client.get("/healthz").headers
        val csp = headers["Content-Security-Policy"].orEmpty()
        assertContains(csp, "script-src 'self';")
        assertContains(csp, "style-src 'self';")
        assertContains(csp, "connect-src 'self';")
        assertContains(csp, "frame-src 'none'")
        assertContains(csp, "frame-ancestors 'none'")
        assertFalse(csp.contains("unsafe") || csp.contains("google"), csp)
        assertEquals("same-origin", headers["Referrer-Policy"]) // keeps the Origin header the CSRF check reads
        assertEquals("DENY", headers["X-Frame-Options"])

        // /login alone may run Google's popup helper and reach / frame the Auth emulator.
        val login = client.get("/login").headers.getAll("Content-Security-Policy").orEmpty()
        assertEquals(1, login.size)
        assertContains(login.single(), "script-src 'self' https://apis.google.com;")
        assertContains(login.single(), "connect-src 'self' http://localhost:9099;")
        assertContains(login.single(), "frame-src http://localhost:9099 https://apis.google.com")
        assertFalse(login.single().contains("unsafe"))
    }

    @Test
    fun loginPage_hasNoInlineScriptOrStyle_andLoadsOnlyVendoredScripts() = app {
        val html = client.get("/login").bodyAsText()

        assertFalse(Regex("<script(?![^>]*\\ssrc=)").containsMatchIn(html), "inline <script>")
        assertFalse(html.contains("style="), "inline style")
        Regex("<script[^>]*src=\"([^\"]+)\"").findAll(html).forEach {
            assertTrue(it.groupValues[1].startsWith("/static/"))
        }
        assertContains(html, "data-emulator=\"http://localhost:9099\"")
    }

    @Test
    fun vendoredFiles_areServed() = app {
        listOf("htmx.min.js", "firebase-app-compat.js", "firebase-auth-compat.js", "login.js", "admin.css").forEach {
            val response = client.get("/static/$it")
            assertEquals(HttpStatusCode.OK, response.status, it)
            assertFalse(response.headers[HttpHeaders.ContentType].isNullOrEmpty(), it)
        }
    }
}
