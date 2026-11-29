// installServiceBasics() is what api, admin and worker all start with: /healthz, /readyz, the shared error
// shape and the HTTP settings from the service's own config. Tested once here; each service keeps a smoke test.
package app.yeahbuddy.server.core

import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.server.config.MapApplicationConfig
import io.ktor.server.testing.ApplicationTestBuilder
import io.ktor.server.testing.testApplication
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ServiceBasicsTest {

    private fun service(vararg config: Pair<String, String>, block: suspend ApplicationTestBuilder.() -> Unit) =
        testApplication {
            environment { this.config = MapApplicationConfig(*config) }
            application { installServiceBasics() }
            block()
        }

    @Test
    fun healthz_returnsOkWithVersion_andNoDbField() = service {
        val response = client.get("/healthz")

        assertEquals(HttpStatusCode.OK, response.status)
        assertEquals("""{"status":"ok","version":"${BuildInfo.current.full}"}""", response.bodyAsText())
    }

    @Test
    fun readyz_withoutDatabase_isReady() = service {
        val response = client.get("/readyz")

        assertEquals(HttpStatusCode.OK, response.status)
        assertEquals("""{"status":"ok","version":"${BuildInfo.current.full}"}""", response.bodyAsText())
    }

    @Test
    fun unknownRoute_usesSharedErrorShape() = service {
        val response = client.get("/nope")

        assertEquals(HttpStatusCode.NotFound, response.status)
        assertTrue(response.bodyAsText().contains(""""code":"not_found""""))
    }

    @Test
    fun httpSettings_comeFromTheServiceConfig() = service("cors.allowedOrigins" to "http://localhost:4173") {
        val response = client.get("/healthz") { header(HttpHeaders.Origin, "http://localhost:4173") }

        assertEquals("http://localhost:4173", response.headers[HttpHeaders.AccessControlAllowOrigin])
    }
}
