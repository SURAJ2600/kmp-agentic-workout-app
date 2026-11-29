// M04 migration against a REAL Postgres: V008 (user_profiles created_at, training days and body-stat CHECKs; the
// memory schema for onboarding injuries). Checks the CHECK constraints at their edges, the created_at backfill, and
// least privilege on health data (the API reads and writes, the privacy job deletes, admin and readonly see nothing).
// Skipped automatically when Docker isn't running.
package app.yeahbuddy.server.core.db

import app.yeahbuddy.server.core.db.TestPostgres.CHECK_VIOLATION
import app.yeahbuddy.server.core.db.TestPostgres.INSUFFICIENT_PRIVILEGE
import app.yeahbuddy.server.core.db.TestPostgres.api
import app.yeahbuddy.server.core.db.TestPostgres.assertSqlState
import app.yeahbuddy.server.core.db.TestPostgres.connectAs
import app.yeahbuddy.server.core.db.TestPostgres.owner
import app.yeahbuddy.server.core.db.TestPostgres.queryInt
import app.yeahbuddy.server.core.db.TestPostgres.run
import org.flywaydb.core.Flyway
import org.jetbrains.exposed.v1.exceptions.ExposedSQLException
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.BeforeAll
import org.testcontainers.junit.jupiter.Container
import org.testcontainers.junit.jupiter.Testcontainers
import org.testcontainers.postgresql.PostgreSQLContainer
import java.sql.Connection
import java.sql.DriverManager
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse

@Testcontainers(disabledWithoutDocker = true)
class OnboardingMigrationsIT {

    companion object {
        @Container
        @JvmStatic
        val postgres: PostgreSQLContainer = TestPostgres.container()

        private lateinit var db: Database

        @BeforeAll
        @JvmStatic
        fun migrateOnce() {
            db = Database.connect(app = postgres.api(), migrate = postgres.owner())
        }

        @AfterAll
        @JvmStatic
        fun close() = db.close()
    }

    private fun <T> asOwner(block: (Connection) -> T) = postgres.connectAs(postgres.username, postgres.password, block)

    private fun <T> asApi(block: (Connection) -> T) = postgres.connectAs("app_api", TestPostgres.API_PASSWORD, block)

    private fun <T> asRole(role: String, block: (Connection) -> T) =
        postgres.connectAs(role, TestPostgres.ROLE_PASSWORD, block)

    private fun newUser(id: String = "uid-${UUID.randomUUID()}"): String {
        asOwner { it.run("INSERT INTO identity.users (id) VALUES ('$id')") }
        return id
    }

    private fun insertInjury(uid: String) =
        "INSERT INTO memory.memories (id, user_id, category, text, entities, source) " +
            "VALUES (gen_random_uuid(), '$uid', 'injury', 'Left knee', '{knee,left}', 'onboarding')"

    @Test
    fun checkViolation_throughTheAppPool_neverEchoesTheRowsValues() {
        // A CHECK error's detail is "Failing row contains (...)": the whole row, health data included. The pool turns
        // the driver's logServerErrorDetail off, so an unhandled error log can't carry it.
        val uid = newUser()
        asApi { it.run("INSERT INTO identity.user_profiles (user_id, birth_year) VALUES ('$uid', 1987)") }

        val error = assertFailsWith<ExposedSQLException> {
            transaction(db.exposed) {
                exec("UPDATE identity.user_profiles SET weight_kg = 987.6 WHERE user_id = '$uid'")
            }
        }

        val text = generateSequence<Throwable>(error) { it.cause }.joinToString(" | ") { it.message.orEmpty() }
        assertContains(text, "user_profiles_weight_check") // the constraint name is still there to debug with
        listOf("Failing row", "987.6", "1987").forEach { assertFalse(it in text, text) }
    }

    @Test
    fun newProfile_getsCreatedAt() {
        val uid = newUser()

        asApi { conn ->
            conn.run("INSERT INTO identity.user_profiles (user_id) VALUES ('$uid')")
            assertEquals(
                1,
                conn.queryInt(
                    "SELECT count(*) FROM identity.user_profiles WHERE user_id = '$uid' AND created_at IS NOT NULL",
                ),
            )
        }
    }

    @Test
    fun existingProfiles_getTheirAccountsCreatedAt() {
        // A second database in the same container, migrated in two halves: up to V007, add an M02-era profile, then
        // the rest. That is what happens to a real database that already has users when V008 runs.
        val dbName = "backfill_v008"
        asOwner { it.run("CREATE DATABASE $dbName") }
        val url = "jdbc:postgresql://${postgres.host}:${postgres.firstMappedPort}/$dbName"
        fun migrate(target: String) = Flyway.configure()
            .dataSource(url, postgres.username, postgres.password)
            .locations("classpath:db/migration")
            .target(target)
            .load()
            .migrate()

        migrate("7")
        DriverManager.getConnection(url, postgres.username, postgres.password).use { conn ->
            conn.run("INSERT INTO identity.users (id, created_at) VALUES ('old-user', '2026-11-01T08:00:00Z')")
            conn.run("INSERT INTO identity.user_profiles (user_id) VALUES ('old-user')")
        }
        migrate("latest")

        DriverManager.getConnection(url, postgres.username, postgres.password).use { conn ->
            assertEquals(
                1,
                conn.queryInt(
                    "SELECT count(*) FROM identity.user_profiles " +
                        "WHERE user_id = 'old-user' AND created_at = '2026-11-01T08:00:00Z'",
                ),
            )
        }
    }

    @Test
    fun profileChecks_acceptTheEdges_andRejectOneStepOutside() {
        val uid = newUser()
        asApi { it.run("INSERT INTO identity.user_profiles (user_id) VALUES ('$uid')") }
        fun set(assignment: String) = "UPDATE identity.user_profiles SET $assignment WHERE user_id = '$uid'"
        val good = listOf(
            "height_cm = 50", "height_cm = 260", "weight_kg = 20", "weight_kg = 400", "birth_year = 1900",
            "training_days = '{1,7}'", "training_days = '{1,2,3,4,5,6,7}'", "training_days = '{}'",
            "training_days = NULL",
        )
        val bad = listOf(
            "height_cm = 49",
            "height_cm = 260.1",
            "weight_kg = 19.99",
            "weight_kg = 401",
            "birth_year = 1899",
            "training_days = '{8}'",
            "training_days = '{0}'",
            "training_days = '{1,2,3,4,5,6,7,1}'",
        )

        asApi { conn ->
            good.forEach { conn.run(set(it)) }
            bad.forEach { assignment -> assertSqlState(CHECK_VIOLATION) { conn.run(set(assignment)) } }
        }
    }

    @Test
    fun memoryChecks_rejectUnknownValues() {
        val uid = newUser()
        fun insert(
            category: String = "injury",
            source: String = "onboarding",
            severity: String = "low",
            status: String = "active",
        ) = "INSERT INTO memory.memories (id, user_id, category, text, source, severity, status) " +
            "VALUES (gen_random_uuid(), '$uid', '$category', 't', '$source', '$severity', '$status')"

        asApi { conn ->
            conn.run(insert())
            assertSqlState(CHECK_VIOLATION) { conn.run(insert(category = "mood")) }
            assertSqlState(CHECK_VIOLATION) { conn.run(insert(source = "guess")) }
            assertSqlState(CHECK_VIOLATION) { conn.run(insert(severity = "extreme")) }
            assertSqlState(CHECK_VIOLATION) { conn.run(insert(status = "deleted")) }
        }
    }

    @Test
    fun memories_appApiReadsAndWrites_andThePrivacyJobDeletes() {
        val uid = newUser()

        asApi { conn ->
            conn.run(insertInjury(uid))
            conn.run("UPDATE memory.memories SET text = 'Left knee, sore on squats' WHERE user_id = '$uid'")
            conn.run("DELETE FROM memory.memories WHERE user_id = '$uid'")
            conn.run(insertInjury(uid))
            assertEquals(
                1,
                conn.queryInt(
                    "SELECT count(*) FROM memory.memories WHERE user_id = '$uid' AND status = 'active' " +
                        "AND confidence = 1.0 AND created_at IS NOT NULL AND updated_at IS NOT NULL",
                ),
            )
        }
        asRole("app_privacy") { conn ->
            assertSqlState(INSUFFICIENT_PRIVILEGE) { conn.run(insertInjury(uid)) }
            conn.run("DELETE FROM memory.memories WHERE user_id = '$uid'")
        }

        asOwner { assertEquals(0, it.queryInt("SELECT count(*) FROM memory.memories WHERE user_id = '$uid'")) }
    }

    @Test
    fun memories_areClosedToAdminAndReadonly() {
        // app_worker gets memory rights in V014 (M11 nightly consolidation): MemoryMigrationIT covers them.
        listOf("app_admin", "app_readonly").forEach { role ->
            asRole(role) { conn ->
                assertSqlState(INSUFFICIENT_PRIVILEGE) { conn.queryInt("SELECT count(*) FROM memory.memories") }
            }
        }
    }

    @Test
    fun deletingAUser_deletesItsMemories() {
        val uid = newUser()
        asApi { it.run(insertInjury(uid)) }

        asRole("app_privacy") { it.run("DELETE FROM identity.users WHERE id = '$uid'") }

        asOwner { assertEquals(0, it.queryInt("SELECT count(*) FROM memory.memories WHERE user_id = '$uid'")) }
    }
}
