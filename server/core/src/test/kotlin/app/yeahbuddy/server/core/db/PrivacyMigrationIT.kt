// M17 migration V016 against a REAL Postgres: the export file table (only the worker writes it, it cascades with
// the account and its request) and the narrow extra rights the privacy and worker roles need for the export,
// hard-delete and retention jobs (plan M17 §5: `app_privacy` only gets what the runbook needs). Skipped
// automatically when Docker isn't running.
package app.yeahbuddy.server.core.db

import app.yeahbuddy.server.core.db.TestPostgres.INSUFFICIENT_PRIVILEGE
import app.yeahbuddy.server.core.db.TestPostgres.api
import app.yeahbuddy.server.core.db.TestPostgres.assertSqlState
import app.yeahbuddy.server.core.db.TestPostgres.connectAs
import app.yeahbuddy.server.core.db.TestPostgres.owner
import app.yeahbuddy.server.core.db.TestPostgres.queryInt
import app.yeahbuddy.server.core.db.TestPostgres.run
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.BeforeAll
import org.testcontainers.junit.jupiter.Container
import org.testcontainers.junit.jupiter.Testcontainers
import org.testcontainers.postgresql.PostgreSQLContainer
import java.sql.Connection
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals

@Testcontainers(disabledWithoutDocker = true)
class PrivacyMigrationIT {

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

    private fun newRequest(uid: String, kind: String = "export"): UUID = UUID.randomUUID().also { id ->
        asOwner { it.run("INSERT INTO identity.data_requests (id, user_id, kind) VALUES ('$id', '$uid', '$kind')") }
    }

    private fun insertFile(uid: String, request: UUID) =
        "INSERT INTO identity.export_files (request_id, user_id, body, byte_size, expires_at) " +
            "VALUES ('$request', '$uid', '\\x7b7d'::bytea, 2, now() + interval '7 days')"

    private fun Connection.count(sql: String) = queryInt("SELECT count(*) FROM $sql")

    @Test
    fun appPrivacy_marksRequestsDone_butCannotChangeWhatWasAsked() {
        val uid = newUser()
        val request = newRequest(uid, kind = "deletion")

        asRole("app_privacy") { conn ->
            conn.run(
                "UPDATE identity.data_requests SET status = 'done', completed_at = now(), error = NULL " +
                    "WHERE id = '$request'",
            )
            assertSqlState(INSUFFICIENT_PRIVILEGE) {
                conn.run("UPDATE identity.data_requests SET kind = 'export' WHERE id = '$request'")
            }
            assertSqlState(INSUFFICIENT_PRIVILEGE) {
                conn.run("UPDATE identity.data_requests SET user_id = 'someone-else' WHERE id = '$request'")
            }
        }
        asOwner { assertEquals(1, it.count("identity.data_requests WHERE id = '$request' AND status = 'done'")) }
    }

    @Test
    fun appPrivacy_writesTheSystemAuditRow_andDeletesIdempotencyKeys() {
        val uid = newUser()
        asOwner {
            it.run(
                "INSERT INTO ops.idempotency_keys (key, user_id, route, request_hash, status_code) " +
                    "VALUES (gen_random_uuid(), '$uid', 'DELETE /v1/me', 'h', 202)",
            )
        }

        asRole("app_privacy") { conn ->
            conn.run(
                "INSERT INTO admin.audit_log (admin_id, action, entity_type, entity_id) " +
                    "VALUES (NULL, 'user.deleted', 'user', 'deleted:abc')",
            )
            conn.run("DELETE FROM ops.idempotency_keys WHERE user_id = '$uid'")
            assertSqlState(INSUFFICIENT_PRIVILEGE) { conn.run("SELECT count(*) FROM admin.audit_log") }
            assertSqlState(INSUFFICIENT_PRIVILEGE) { conn.run("UPDATE ai.ai_calls SET task = 'chat'") }
        }
        asOwner { assertEquals(0, it.count("ops.idempotency_keys WHERE user_id = '$uid'")) }
    }

    @Test
    fun appWorker_readsTheCompanionForExports_andDeletesOldChatAndFiles() {
        val uid = newUser()
        val message = UUID.randomUUID()
        val request = newRequest(uid)
        asOwner {
            it.run(
                "INSERT INTO companion.chat_messages (id, user_id, role, status) " +
                    "VALUES ('$message', '$uid', 'user', 'complete')",
            )
        }

        asRole("app_worker") { conn ->
            listOf("companions", "cards", "message_reports", "conversation_summaries").forEach { table ->
                conn.count("companion.$table WHERE user_id = '$uid'")
            }
            conn.run(insertFile(uid, request))
            conn.run("UPDATE identity.data_requests SET status = 'done' WHERE id = '$request'")
            conn.run("DELETE FROM identity.export_files WHERE request_id = '$request'")
            conn.run("DELETE FROM companion.chat_messages WHERE id = '$message'")
            conn.run("DELETE FROM ops.idempotency_keys WHERE user_id = '$uid'")
        }
        asOwner { assertEquals(0, it.count("companion.chat_messages WHERE id = '$message'")) }
    }

    @Test
    fun appApi_readsExportFiles_butNeverWritesThem() {
        val uid = newUser()
        val request = newRequest(uid)

        asApi { conn ->
            assertSqlState(INSUFFICIENT_PRIVILEGE) { conn.run(insertFile(uid, request)) }
        }
        asOwner { it.run(insertFile(uid, request)) }
        asApi { conn ->
            assertEquals(1, conn.count("identity.export_files WHERE request_id = '$request'"))
            assertSqlState(INSUFFICIENT_PRIVILEGE) {
                conn.run("UPDATE identity.export_files SET byte_size = 0 WHERE request_id = '$request'")
            }
        }
    }

    @Test
    fun exportFiles_goWithTheirRequest_andWithTheAccount() {
        val uid = newUser()
        val first = newRequest(uid)
        val second = newRequest(uid)
        asOwner { conn ->
            conn.run(insertFile(uid, first))
            conn.run(insertFile(uid, second))

            conn.run("DELETE FROM identity.data_requests WHERE id = '$first'")
            assertEquals(1, conn.count("identity.export_files WHERE user_id = '$uid'"))
            conn.run("DELETE FROM identity.users WHERE id = '$uid'")
            assertEquals(0, conn.count("identity.export_files WHERE user_id = '$uid'"))
        }
    }

    @Test
    fun guestPurge_andChatRetention_haveTheirIndexes() {
        asOwner { conn ->
            assertEquals(
                1,
                conn.count(
                    "pg_indexes WHERE schemaname = 'identity' AND indexname = 'ix_users_guest_activity' " +
                        "AND indexdef LIKE '%anonymous%'",
                ),
            )
            assertEquals(
                1,
                conn.count("pg_indexes WHERE schemaname = 'companion' AND indexname = 'ix_chat_messages_created'"),
            )
            assertEquals(
                1,
                conn.count("pg_indexes WHERE schemaname = 'identity' AND indexname = 'ix_export_files_expires'"),
            )
        }
    }
}
