// M11 migration V014 against a REAL Postgres: least privilege on the memory tables (E3: history is append-only for the
// app), the cascades that erase history with its memory or account, the chat-message foreign keys (SET NULL), the
// CHECKs, and the fingerprint backfill (SQL and Kotlin must agree). Skipped automatically when Docker isn't running.
package app.yeahbuddy.server.memory

import app.yeahbuddy.server.core.db.Database
import app.yeahbuddy.server.core.db.TestPostgres
import app.yeahbuddy.server.core.db.TestPostgres.CHECK_VIOLATION
import app.yeahbuddy.server.core.db.TestPostgres.INSUFFICIENT_PRIVILEGE
import app.yeahbuddy.server.core.db.TestPostgres.api
import app.yeahbuddy.server.core.db.TestPostgres.assertSqlState
import app.yeahbuddy.server.core.db.TestPostgres.connectAs
import app.yeahbuddy.server.core.db.TestPostgres.owner
import app.yeahbuddy.server.core.db.TestPostgres.queryInt
import app.yeahbuddy.server.core.db.TestPostgres.run
import org.flywaydb.core.Flyway
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.BeforeAll
import org.testcontainers.junit.jupiter.Container
import org.testcontainers.junit.jupiter.Testcontainers
import org.testcontainers.postgresql.PostgreSQLContainer
import java.sql.Connection
import java.sql.DriverManager
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals

@Testcontainers(disabledWithoutDocker = true)
class MemoryMigrationIT {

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

    private fun newUser(): String = "uid-${UUID.randomUUID()}".also { uid ->
        asOwner { it.run("INSERT INTO identity.users (id) VALUES ('$uid')") }
    }

    private fun newMessage(uid: String): UUID = UUID.randomUUID().also { id ->
        asOwner {
            it.run(
                "INSERT INTO companion.chat_messages (id, user_id, role, status) " +
                    "VALUES ('$id', '$uid', 'user', 'complete')",
            )
        }
    }

    private fun insertMemory(uid: String, id: UUID = UUID.randomUUID(), message: UUID? = null, text: String = "t") =
        "INSERT INTO memory.memories (id, user_id, category, text, source, source_message_id) " +
            "VALUES ('$id', '$uid', 'injury', '$text', 'chat', ${message?.let { "'$it'" } ?: "NULL"})"

    private fun insertEvent(uid: String, memory: UUID, message: UUID? = null, action: String = "created") =
        "INSERT INTO memory.memory_events (id, user_id, memory_id, action, actor, source_message_id, before) " +
            "VALUES (gen_random_uuid(), '$uid', '$memory', '$action', 'companion', " +
            "${message?.let { "'$it'" } ?: "NULL"}, '{\"text\":\"old\"}')"

    private fun insertMarker(uid: String, reason: String = "deleted") =
        "INSERT INTO memory.forgotten (id, user_id, fingerprint, topic, reason) " +
            "VALUES (gen_random_uuid(), '$uid', '${"a".repeat(64)}', 'injury:knee', '$reason')"

    private fun insertState(uid: String) =
        "INSERT INTO memory.consolidation_state (user_id, consolidated_until) VALUES ('$uid', now())"

    private fun Connection.count(sql: String) = queryInt("SELECT count(*) FROM $sql")

    @Test
    fun appApi_appendsHistory_butCanNeverRewriteOrDeleteIt() {
        val uid = newUser()
        val memory = UUID.randomUUID()

        asApi { conn ->
            conn.run(insertMemory(uid, memory))
            conn.run(insertEvent(uid, memory))
            assertEquals(1, conn.count("memory.memory_events WHERE user_id = '$uid'"))
            assertSqlState(INSUFFICIENT_PRIVILEGE) { conn.run("UPDATE memory.memory_events SET action = 'undone'") }
            assertSqlState(INSUFFICIENT_PRIVILEGE) { conn.run("DELETE FROM memory.memory_events") }
            conn.run(insertMarker(uid))
            assertSqlState(INSUFFICIENT_PRIVILEGE) { conn.run("UPDATE memory.forgotten SET reason = 'undone'") }
            conn.run("DELETE FROM memory.forgotten WHERE user_id = '$uid'") // the withdrawal wipe
            conn.run(insertState(uid))
            conn.run("UPDATE memory.consolidation_state SET consolidated_until = now() WHERE user_id = '$uid'")
        }
    }

    @Test
    fun appWorker_rewritesMemories_appendsHistory_readsMarkersAndChat() {
        val uid = newUser()
        val memory = UUID.randomUUID()
        val message = newMessage(uid)

        asRole("app_worker") { conn ->
            conn.run(insertMemory(uid, memory))
            conn.run("UPDATE memory.memories SET text = 'merged' WHERE id = '$memory'")
            conn.run(insertEvent(uid, memory, action = "merged"))
            assertSqlState(INSUFFICIENT_PRIVILEGE) { conn.run("UPDATE memory.memory_events SET action = 'undone'") }
            assertSqlState(INSUFFICIENT_PRIVILEGE) { conn.run("DELETE FROM memory.memory_events") }
            assertEquals(0, conn.count("memory.forgotten WHERE user_id = '$uid'"))
            assertSqlState(INSUFFICIENT_PRIVILEGE) { conn.run(insertMarker(uid)) }
            conn.run(insertState(uid))
            conn.run("UPDATE memory.consolidation_state SET lease_until = now() WHERE user_id = '$uid'")
            assertEquals(1, conn.count("companion.chat_messages WHERE id = '$message'"))
            // V016 (M17) lets the worker delete chat past its retention; it still can never rewrite a message.
            assertSqlState(INSUFFICIENT_PRIVILEGE) { conn.run("UPDATE companion.chat_messages SET content = 'x'") }
            conn.run("DELETE FROM memory.memories WHERE id = '$memory'") // a merge drops the other row
        }
    }

    @Test
    fun newMemoryTables_areClosedToAdminAndReadonly() {
        listOf("app_admin", "app_readonly").forEach { role ->
            asRole(role) { conn ->
                listOf("memory_events", "forgotten", "consolidation_state").forEach { table ->
                    assertSqlState(INSUFFICIENT_PRIVILEGE) { conn.count("memory.$table") }
                }
            }
        }
    }

    @Test
    fun deletingAMemory_erasesItsHistory_andDeletingTheUser_erasesEverything() {
        val uid = newUser()
        val kept = UUID.randomUUID()
        val removed = UUID.randomUUID()
        asApi { conn ->
            conn.run(insertMemory(uid, kept))
            conn.run(insertMemory(uid, removed))
            conn.run(insertEvent(uid, kept))
            conn.run(insertEvent(uid, removed))

            conn.run("DELETE FROM memory.memories WHERE id = '$removed'") // app_api has no DELETE on events

            assertEquals(1, conn.count("memory.memory_events WHERE user_id = '$uid'"))
            conn.run(insertMarker(uid))
            conn.run(insertState(uid))
        }

        asRole("app_privacy") { it.run("DELETE FROM identity.users WHERE id = '$uid'") }

        asOwner { conn ->
            listOf("memories", "memory_events", "forgotten", "consolidation_state").forEach { table ->
                assertEquals(0, conn.count("memory.$table WHERE user_id = '$uid'"), table)
            }
        }
    }

    @Test
    fun deletingAChatMessage_keepsItsMemoriesAndHistory_withoutTheLink() {
        val uid = newUser()
        val message = newMessage(uid)
        val memory = UUID.randomUUID()
        asApi { conn ->
            conn.run(insertMemory(uid, memory, message))
            conn.run(insertEvent(uid, memory, message))
        }

        asRole("app_privacy") { it.run("DELETE FROM companion.chat_messages WHERE id = '$message'") }

        asOwner { conn ->
            assertEquals(1, conn.count("memory.memories WHERE id = '$memory' AND source_message_id IS NULL"))
            assertEquals(
                1,
                conn.count("memory.memory_events WHERE memory_id = '$memory' AND source_message_id IS NULL"),
            )
        }
    }

    @Test
    fun checks_rejectBadValues() {
        val uid = newUser()
        val memory = UUID.randomUUID()
        asApi { conn ->
            conn.run(insertMemory(uid, memory, text = "x".repeat(300)))
            assertSqlState(CHECK_VIOLATION) { conn.run(insertMemory(uid, text = "")) }
            assertSqlState(CHECK_VIOLATION) { conn.run(insertMemory(uid, text = "x".repeat(301))) }
            val seventeen = (1..17).joinToString(",") { "e$it" }
            assertSqlState(CHECK_VIOLATION) {
                conn.run("UPDATE memory.memories SET entities = '{$seventeen}' WHERE id = '$memory'")
            }
            assertSqlState(CHECK_VIOLATION) { conn.run("UPDATE memory.memories SET revision = 0 WHERE id = '$memory'") }
            assertSqlState(CHECK_VIOLATION) {
                conn.run("UPDATE memory.memories SET fingerprint = 'not-hex' WHERE id = '$memory'")
            }
            assertSqlState(CHECK_VIOLATION) { conn.run(insertEvent(uid, memory, action = "edited")) }
            assertSqlState(CHECK_VIOLATION) {
                conn.run(
                    "INSERT INTO memory.memory_events (id, user_id, memory_id, action, actor, before) " +
                        "VALUES (gen_random_uuid(), '$uid', '$memory', 'updated', 'companion', '[1]')",
                )
            }
            assertSqlState(CHECK_VIOLATION) { conn.run(insertMarker(uid, reason = "expired")) }
            assertSqlState(CHECK_VIOLATION) {
                conn.run(
                    "INSERT INTO memory.consolidation_state (user_id, consolidated_until, last_outcome) " +
                        "VALUES ('$uid', now(), 'Bad Outcome!')",
                )
            }
        }
    }

    @Test
    fun rowsFromBeforeV014_getTheFingerprintKotlinComputes() {
        // A second database migrated in two halves: up to V013, add an M04-era memory, then V014 (as in production).
        val dbName = "backfill_v014"
        asOwner { it.run("CREATE DATABASE $dbName") }
        val url = "jdbc:postgresql://${postgres.host}:${postgres.firstMappedPort}/$dbName"
        fun migrate(target: String) = Flyway.configure()
            .dataSource(url, postgres.username, postgres.password)
            .locations("classpath:db/migration")
            .target(target)
            .load()
            .migrate()
        val text = "  Left KNEE — sore on deep squats!! (2x/week)  "

        migrate("13")
        DriverManager.getConnection(url, postgres.username, postgres.password).use { conn ->
            conn.run("INSERT INTO identity.users (id) VALUES ('old-user')")
            conn.run(
                "INSERT INTO memory.memories (id, user_id, category, text, source, source_message_id) " +
                    "VALUES (gen_random_uuid(), 'old-user', 'injury', '$text', 'onboarding', gen_random_uuid())",
            )
        }
        migrate("latest")

        DriverManager.getConnection(url, postgres.username, postgres.password).use { conn ->
            val expected = Fingerprint.of("old-user", text)
            assertEquals(
                1,
                conn.count(
                    "memory.memories WHERE user_id = 'old-user' AND fingerprint = '$expected' " +
                        "AND revision = 1 AND source_message_id IS NULL", // a dangling message id is cleared
                ),
            )
        }
    }
}
