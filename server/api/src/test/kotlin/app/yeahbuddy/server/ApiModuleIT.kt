// Start-up smoke: boots the REAL Application.module() the way EngineMain does (the real application.conf, which lists
// the module), with only the database logins pointed at a Testcontainers Postgres, like ./scripts/dev-up.sh points
// them at Docker. The other API tests call configureApi() with ready-made fakes, so they can't catch a wiring bug in
// module() itself (e.g. building a repository before the database is connected).
package app.yeahbuddy.server

import app.yeahbuddy.model.ConfigResponse
import app.yeahbuddy.server.core.db.TestPostgres
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpStatusCode
import io.ktor.server.config.ApplicationConfig
import io.ktor.server.config.MapApplicationConfig
import io.ktor.server.config.mergeWith
import io.ktor.server.testing.testApplication
import kotlinx.serialization.json.Json
import org.testcontainers.junit.jupiter.Container
import org.testcontainers.junit.jupiter.Testcontainers
import org.testcontainers.postgresql.PostgreSQLContainer
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals

@Testcontainers(disabledWithoutDocker = true)
class ApiModuleIT {

    companion object {
        @Container
        @JvmStatic
        val postgres: PostgreSQLContainer = TestPostgres.container()
    }

    @Test
    fun realModule_starts_readyzSeesTheDatabase_andConfigReportsTheCatalogVersion() = testApplication {
        environment {
            config = ApplicationConfig("application.conf").mergeWith(
                MapApplicationConfig(
                    "db.url" to postgres.jdbcUrl,
                    "db.user" to "app_api",
                    "db.password" to TestPostgres.API_PASSWORD,
                    "db.migrate.user" to postgres.username,
                    "db.migrate.password" to postgres.password,
                ),
            )
        }

        val ready = client.get("/readyz")
        assertEquals(HttpStatusCode.OK, ready.status, ready.bodyAsText())

        val config = client.get("/v1/config")
        assertEquals(HttpStatusCode.OK, config.status, config.bodyAsText())
        // A fresh, migrated database has published nothing yet; the point is that the catalog repository answered.
        assertEquals(0, Json.decodeFromString<ConfigResponse>(config.bodyAsText()).catalogVersion)

        // The catalog routes are mounted, behind the real sign-in check.
        val catalog = client.get("/v1/catalog?since=0")
        assertEquals(HttpStatusCode.Unauthorized, catalog.status)
        assertContains(catalog.bodyAsText(), "\"unauthenticated\"")
    }
}
