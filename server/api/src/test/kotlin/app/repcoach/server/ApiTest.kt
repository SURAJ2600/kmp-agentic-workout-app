// Fast HTTP tests: the API runs in-memory via testApplication, with a fake DB check (no Postgres needed).
package app.repcoach.server

import app.repcoach.model.ConfigResponse
import app.repcoach.model.api.Error
import app.repcoach.model.api.ErrorCode
import app.repcoach.server.core.AppConfig
import app.repcoach.server.core.BuildInfo
import app.repcoach.server.core.auth.ApiAuth
import app.repcoach.server.core.auth.AppCheckMode
import app.repcoach.server.core.auth.IdTokenVerifier
import app.repcoach.server.core.auth.InvalidIdTokenException
import app.repcoach.server.core.http.SERVER_VERSION_HEADER
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpStatusCode
import io.ktor.server.config.MapApplicationConfig
import io.ktor.server.testing.ApplicationTestBuilder
import io.ktor.server.testing.testApplication
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ApiTest {

    private val links = AppConfig.Links(
        terms = "https://example.invalid/terms",
        privacy = "https://example.invalid/privacy",
        support = "mailto:help@example.invalid",
    )

    // No route uses auth yet: a verifier that rejects everything is enough here.
    private val noAuth = ApiAuth(
        idTokens = object : IdTokenVerifier {
            override suspend fun verify(idToken: String, checkRevoked: Boolean) = throw InvalidIdTokenException("no")
        },
        appCheckMode = AppCheckMode.OFF,
        appCheckTokens = { false },
    )

    private fun testApi(dbUp: Boolean = true, block: suspend ApplicationTestBuilder.() -> Unit) = testApplication {
        // Empty config so Ktor does NOT auto-load application.conf (which would connect to a real DB).
        environment { config = MapApplicationConfig() }
        application {
            configureApi(
                AppConfig(minIosVersion = "1.2.0", minAndroidVersion = "1.3.0", links = links),
                isDbUp = { dbUp },
                auth = noAuth,
            )
        }
        block()
    }

    @Test
    fun healthz_isLiveness_andStaysOkWhileDbIsDown() = testApi(dbUp = false) {
        val response = client.get("/healthz")
        assertEquals(HttpStatusCode.OK, response.status)
        assertEquals("""{"status":"ok","version":"${BuildInfo.current.full}"}""", response.bodyAsText())
    }

    @Test
    fun readyz_reportsDbUp() = testApi(dbUp = true) {
        val response = client.get("/readyz")
        assertEquals(HttpStatusCode.OK, response.status)
        assertEquals("""{"status":"ok","version":"${BuildInfo.current.full}","db":"up"}""", response.bodyAsText())
    }

    @Test
    fun readyz_reportsDbDown_with503() = testApi(dbUp = false) {
        val response = client.get("/readyz")
        assertEquals(HttpStatusCode.ServiceUnavailable, response.status)
        assertEquals(
            """{"status":"unavailable","version":"${BuildInfo.current.full}","db":"down"}""",
            response.bodyAsText(),
        )
    }

    @Test
    fun config_returnsSharedConfigResponse() = testApi {
        val response = client.get("/v1/config")
        assertEquals(HttpStatusCode.OK, response.status)

        val config = Json.decodeFromString<ConfigResponse>(response.bodyAsText())
        assertEquals("1.2.0", config.minAppVersion.ios)
        assertEquals("1.3.0", config.minAppVersion.android)
        assertEquals("https://example.invalid/terms", config.links.terms)
        assertEquals("https://example.invalid/privacy", config.links.privacy)
        assertEquals("mailto:help@example.invalid", config.links.support)
        assertEquals(BuildInfo.current.full, response.headers[SERVER_VERSION_HEADER])
    }

    @Test
    fun unknownRoute_returnsErrorShape_withEchoedRequestId() = testApi {
        val response = client.get("/nope") { header("X-Request-Id", "req-123") }
        assertEquals(HttpStatusCode.NotFound, response.status)
        assertEquals("req-123", response.headers["X-Request-Id"])
        assertTrue(response.bodyAsText().contains(""""code":"not_found""""))
        assertTrue(response.bodyAsText().contains(""""requestId":"req-123""""))
    }

    @Test
    fun wrongMethodOnConfig_returns405_withContractErrorAndEchoedRequestId() = testApi {
        val response = client.post("/v1/config") { header("X-Request-Id", "req-405") }

        assertEquals(HttpStatusCode.MethodNotAllowed, response.status)
        // Decodes as the OpenAPI Error model, so the code is one the contract (and the apps) know.
        val error = Json.decodeFromString<Error>(response.bodyAsText()).error
        assertEquals(ErrorCode.validation_failed, error.code)
        assertEquals("req-405", error.requestId)
        assertEquals("req-405", response.headers["X-Request-Id"])
    }
}
