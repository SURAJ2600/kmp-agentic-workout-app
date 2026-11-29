// Start-up smoke: boots the REAL admin module() the way EngineMain does (the real application.conf, which lists the
// module), with only the database logins pointed at the test Postgres, like ./scripts/dev-up.sh points them at
// Docker. The other admin tests call configureAdmin() with a ready-made context, so they can't catch a wiring bug in
// module() itself.
package app.yeahbuddy.server.admin

import app.yeahbuddy.server.core.db.TestPostgres
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.server.config.ApplicationConfig
import io.ktor.server.config.MapApplicationConfig
import io.ktor.server.config.mergeWith
import io.ktor.server.testing.testApplication
import org.testcontainers.junit.jupiter.Testcontainers
import kotlin.test.Test
import kotlin.test.assertEquals

@Testcontainers(disabledWithoutDocker = true)
class AdminModuleIT {

    @Test
    fun realModule_starts_readyzSeesTheDatabase_andPagesNeedSignIn() = testApplication {
        val postgres = AdminTestDb.postgres
        environment {
            config = ApplicationConfig("application.conf").mergeWith(
                MapApplicationConfig(
                    "db.url" to postgres.jdbcUrl,
                    "db.user" to "app_admin",
                    "db.password" to TestPostgres.ROLE_PASSWORD,
                    "db.migrate.user" to postgres.username,
                    "db.migrate.password" to postgres.password,
                ),
            )
        }
        val client = createClient { followRedirects = false }

        val ready = client.get("/readyz")
        assertEquals(HttpStatusCode.OK, ready.status, ready.bodyAsText())

        assertEquals(HttpStatusCode.OK, client.get("/login").status)
        val exercises = client.get("/exercises")
        assertEquals(HttpStatusCode.Found, exercises.status)
        assertEquals("/login", exercises.headers[HttpHeaders.Location])
    }
}
