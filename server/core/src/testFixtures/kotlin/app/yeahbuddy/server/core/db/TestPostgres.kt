// A real Postgres (pgvector image) for integration tests, started by Testcontainers. It runs the same
// infra/local/initdb/01-roles.sh as local Docker, so the login roles (app_api, app_readonly, ...) match.
// The container's own superuser ("test") plays the migrator, unlike app_owner locally:
// migrations must work with either.
package app.yeahbuddy.server.core.db

import org.testcontainers.postgresql.PostgreSQLContainer
import org.testcontainers.utility.DockerImageName
import org.testcontainers.utility.MountableFile
import java.sql.Connection
import java.sql.DriverManager
import java.sql.SQLException
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

object TestPostgres {
    const val API_PASSWORD = "it_api_pw"
    const val ROLE_PASSWORD = "it_role_pw" // every other login role (app_admin, app_privacy, ...)
    private const val SCRIPT_MODE = 0b111_101_101 // 0755: executable, like in the repo

    // Path to infra/local/initdb/01-roles.sh, passed in by server/core/build.gradle.kts.
    private val rolesScript = System.getProperty("yb.initdbRolesScript")
        ?: error("system property yb.initdbRolesScript is not set (run through Gradle)")

    fun container(): PostgreSQLContainer = PostgreSQLContainer(
        DockerImageName.parse("pgvector/pgvector:pg16").asCompatibleSubstituteFor("postgres"),
    )
        .withCopyFileToContainer(
            MountableFile.forHostPath(rolesScript, SCRIPT_MODE),
            "/docker-entrypoint-initdb.d/01-roles.sh",
        )
        .withEnv(mapOf("APP_API_PASSWORD" to API_PASSWORD, "APP_ROLE_PASSWORD" to ROLE_PASSWORD))

    fun PostgreSQLContainer.owner() = DbConfig(jdbcUrl, username, password)

    fun PostgreSQLContainer.api() = DbConfig(jdbcUrl, "app_api", API_PASSWORD)

    fun <T> PostgreSQLContainer.connectAs(user: String, password: String, block: (Connection) -> T): T =
        DriverManager.getConnection(jdbcUrl, user, password).use(block)

    fun Connection.run(sql: String) = createStatement().use { it.execute(sql) }

    fun Connection.queryInt(sql: String): Int = createStatement().use { st ->
        st.executeQuery(sql).use {
            it.next()
            it.getInt(1)
        }
    }

    /** Runs [block] and checks it fails with Postgres error [sqlState] (42501 = no privilege, 23514 = CHECK, ...). */
    fun assertSqlState(sqlState: String, block: () -> Unit) {
        val error = assertFailsWith<SQLException> { block() }
        assertEquals(sqlState, error.sqlState, error.message)
    }

    const val INSUFFICIENT_PRIVILEGE = "42501"
    const val CHECK_VIOLATION = "23514"
    const val UNIQUE_VIOLATION = "23505"
}
