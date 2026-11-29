// The worker's job endpoints are a door to paid AI calls with no caller check until M19 (OIDC). So: they exist only
// with APP_ENV=local, dev/unset start without them, and staging/prod refuse to start at all (plan M11 §5).
package app.yeahbuddy.server.worker

import app.yeahbuddy.server.core.auth.DeployEnv
import io.ktor.client.request.get
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.server.config.MapApplicationConfig
import io.ktor.server.testing.testApplication
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class WorkerWiringTest {

    @Test
    fun jobsEnabled_onlyInLocal_andStagingOrProdRefuse() {
        assertTrue(WorkerWiring.jobsEnabled(DeployEnv.LOCAL))
        assertFalse(WorkerWiring.jobsEnabled(DeployEnv.DEV))
        assertFalse(WorkerWiring.jobsEnabled(null))
        listOf(DeployEnv.STAGING, DeployEnv.PROD).forEach { env ->
            assertFailsWith<IllegalStateException> { WorkerWiring.jobsEnabled(env) }
        }
    }

    @Test
    fun given_staging_when_starting_then_refusesToStart() {
        assertFailsWith<IllegalStateException> {
            testApplication {
                environment { config = MapApplicationConfig("app.env" to "staging") }
                application { module() }
                client.get("/healthz")
            }
        }
    }

    @Test
    fun given_devOrUnset_when_started_then_healthzOnly_andNoJobEndpoints() {
        listOf(MapApplicationConfig("app.env" to "dev"), MapApplicationConfig()).forEach { config ->
            testApplication {
                environment { this.config = config }
                application { module() }

                assertEquals(HttpStatusCode.OK, client.get("/healthz").status)
                assertEquals(HttpStatusCode.NotFound, client.post("/jobs/memory/nightly").status)
                assertEquals(HttpStatusCode.NotFound, client.post("/tasks/memory/consolidate").status)
            }
        }
    }

    @Test
    fun given_localJobs_when_calledFromThisMachine_then_theEndpointsAnswer() = testApplication {
        environment { config = MapApplicationConfig() }
        application { configureWorker(unreachableJobs()) }

        // Reaches the route (validated before any DB or model work).
        val blank = client.post("/tasks/memory/consolidate") {
            contentType(ContentType.Application.Json)
            setBody("""{"userId":"  "}""")
        }
        assertEquals(HttpStatusCode.BadRequest, blank.status)
    }
}
