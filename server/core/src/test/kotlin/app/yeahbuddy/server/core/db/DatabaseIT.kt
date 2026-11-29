// Integration test against a REAL Postgres (pgvector image) started by Testcontainers.
// The container (TestPostgres) runs the same infra/local/initdb/01-roles.sh as local Docker, so the login roles match.
// Checks: Flyway migrations apply as the owner, the app connects as app_api with least privilege,
// and V002 (roles) is safe to re-run. Skipped automatically when Docker isn't running.
package app.yeahbuddy.server.core.db

import app.yeahbuddy.server.core.db.TestPostgres.INSUFFICIENT_PRIVILEGE
import app.yeahbuddy.server.core.db.TestPostgres.api
import app.yeahbuddy.server.core.db.TestPostgres.assertSqlState
import app.yeahbuddy.server.core.db.TestPostgres.connectAs
import app.yeahbuddy.server.core.db.TestPostgres.owner
import app.yeahbuddy.server.core.db.TestPostgres.queryInt
import app.yeahbuddy.server.core.db.TestPostgres.run
import app.yeahbuddy.server.identity.Users
import kotlinx.coroutines.test.runTest
import org.jetbrains.exposed.v1.jdbc.insert
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.junit.jupiter.api.BeforeAll
import org.testcontainers.junit.jupiter.Container
import org.testcontainers.junit.jupiter.Testcontainers
import org.testcontainers.postgresql.PostgreSQLContainer
import java.sql.Connection
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@Testcontainers(disabledWithoutDocker = true)
class DatabaseIT {

    companion object {
        @Container
        @JvmStatic
        val postgres: PostgreSQLContainer = TestPostgres.container()

        private val owner get() = postgres.owner()
        private val api get() = postgres.api()

        // The container is shared by every test in this class, so migrate it once (runs after it has started).
        @BeforeAll
        @JvmStatic
        fun migrateOnce() = Database.connect(app = api, migrate = owner).close()
    }

    private fun <T> connectAs(user: String, password: String, block: (Connection) -> T): T =
        postgres.connectAs(user, password, block)

    private fun assertPermissionDenied(block: () -> Unit) = assertSqlState(INSUFFICIENT_PRIVILEGE, block)

    @Test
    fun migrationsRunAsOwner_andAppApiReadsAndWritesUsers() = runTest {
        val db = Database.connect(app = api, migrate = owner)
        db.use {
            assertTrue(db.isUp())

            transaction(db.exposed) {
                Users.insert {
                    it[id] = "firebase-uid-1"
                    it[email] = "Lifter@Example.com"
                }
                // citext: this lower-case lookup still finds the mixed-case email.
                val count = exec("SELECT count(*) FROM identity.users WHERE email = 'lifter@example.com'") {
                    it.next()
                    it.getInt(1)
                }
                assertEquals(1, count)
                assertEquals(1L, Users.selectAll().count())
                assertEquals(
                    "app_api",
                    exec("SELECT current_user") {
                        it.next()
                        it.getString(1)
                    },
                )
            }
        }
        assertFalse(db.isUp()) // pool closed: readiness must say "down", not throw
    }

    @Test
    fun migrateInitSql_runsOnFlywaysConnection() {
        // On Cloud SQL this is `SET ROLE app_owner`; a statement that must fail proves Flyway really runs it.
        val brokenInit = owner.copy(initSql = "SELECT * FROM no_such_table")

        assertFails { Database.connect(app = api, migrate = brokenInit).close() }
    }

    @Test
    fun appApi_cannotCreateTables() {
        connectAs("app_api", TestPostgres.API_PASSWORD) { conn ->
            assertPermissionDenied { conn.run("CREATE TABLE identity.hack (id int)") }
            assertPermissionDenied { conn.run("CREATE TABLE public.hack (id int)") }
            assertPermissionDenied { conn.run("CREATE SCHEMA hack") }
        }
    }

    @Test
    fun appReadonly_cannotReadUsers() {
        connectAs("app_readonly", TestPostgres.ROLE_PASSWORD) { conn ->
            assertPermissionDenied { conn.queryInt("SELECT count(*) FROM identity.users") }
        }
    }

    @Test
    fun appAdmin_readsButCannotWriteUsers() {
        connectAs("app_admin", TestPostgres.ROLE_PASSWORD) { conn ->
            conn.queryInt("SELECT count(*) FROM identity.users")
            assertPermissionDenied { conn.run("INSERT INTO identity.users (id) VALUES ('admin-wrote-this')") }
        }
    }

    @Test
    fun appPrivacy_canDeleteUsers() {
        connectAs(postgres.username, postgres.password) {
            it.run("INSERT INTO identity.users (id) VALUES ('to-erase')")
        }
        connectAs("app_privacy", TestPostgres.ROLE_PASSWORD) { conn ->
            conn.run("DELETE FROM identity.users WHERE id = 'to-erase'")
            assertPermissionDenied { conn.run("INSERT INTO identity.users (id) VALUES ('privacy-wrote-this')") }
        }
    }

    @Test
    fun rolesMigration_isIdempotent_andKeepsExistingLoginRoles() {
        val v002 = checkNotNull(javaClass.getResource("/db/migration/V002__roles.sql")).readText()

        connectAs(postgres.username, postgres.password) { conn ->
            conn.run(v002) // roles and grants already exist: must not fail
            // app_owner didn't exist in this container, so V002 created it as a group role (no login)...
            assertEquals(0, conn.queryInt("SELECT count(*) FROM pg_roles WHERE rolname = 'app_owner' AND rolcanlogin"))
            assertEquals(1, conn.queryInt("SELECT count(*) FROM pg_roles WHERE rolname = 'app_owner'"))
            // ...while the login roles from 01-roles.sh are left as they were.
            assertEquals(1, conn.queryInt("SELECT count(*) FROM pg_roles WHERE rolname = 'app_api' AND rolcanlogin"))
        }
        connectAs("app_api", TestPostgres.API_PASSWORD) { conn ->
            conn.queryInt("SELECT count(*) FROM identity.users") // grants still work after the re-run
        }
    }
}
