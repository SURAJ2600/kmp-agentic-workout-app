// Smoke test: the worker service starts and answers /healthz (in-memory server, no network or DB).
// What installServiceBasics() adds is tested once in :server:core (ServiceBasicsTest).
package app.yeahbuddy.server.worker

import io.ktor.client.request.get
import io.ktor.http.HttpStatusCode
import io.ktor.server.config.MapApplicationConfig
import io.ktor.server.testing.testApplication
import kotlin.test.Test
import kotlin.test.assertEquals

class WorkerHealthTest {

    @Test
    fun healthz_returnsOk() = testApplication {
        environment { config = MapApplicationConfig() }
        application { module() }

        assertEquals(HttpStatusCode.OK, client.get("/healthz").status)
    }
}
