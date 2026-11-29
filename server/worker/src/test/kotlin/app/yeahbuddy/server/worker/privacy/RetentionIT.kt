// RetentionJob against a REAL Postgres, connected as app_worker like the worker: chat older than 12 months goes (a
// memory made from it stays, its source_message_id becomes NULL), newer chat stays; export files past expires_at go;
// idempotency keys older than 24 h go, in batches of 1000 until none is left. (Archived memories past the 7-day
// Undo are M11's Sweep: ConsolidationIT.) Skipped automatically when Docker isn't running.
package app.yeahbuddy.server.worker.privacy

import app.yeahbuddy.server.core.db.Database
import app.yeahbuddy.server.core.db.DbConfig
import app.yeahbuddy.server.core.db.TestPostgres
import app.yeahbuddy.server.core.db.TestPostgres.connectAs
import app.yeahbuddy.server.core.db.TestPostgres.owner
import app.yeahbuddy.server.core.db.TestPostgres.queryInt
import app.yeahbuddy.server.core.db.TestPostgres.run
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.BeforeAll
import org.testcontainers.junit.jupiter.Container
import org.testcontainers.junit.jupiter.Testcontainers
import org.testcontainers.postgresql.PostgreSQLContainer
import java.sql.Connection
import java.time.Clock
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals

@Testcontainers(disabledWithoutDocker = true)
class RetentionIT {

    companion object {
        @Container
        @JvmStatic
        val postgres: PostgreSQLContainer = TestPostgres.container()

        private lateinit var db: Database

        @BeforeAll
        @JvmStatic
        fun connect() {
            val worker = DbConfig(postgres.jdbcUrl, "app_worker", TestPostgres.ROLE_PASSWORD)
            db = Database.connect(app = worker, migrate = postgres.owner())
        }

        @AfterAll
        @JvmStatic
        fun close() = db.close()

        private const val BATCH = 1000
        private const val OLD_KEYS = 2_500 // three batches
    }

    private val job by lazy { RetentionJob(db.exposed, Clock.systemUTC(), chatMonths = 12, batch = BATCH) }

    private fun <T> asOwner(block: (Connection) -> T) = postgres.connectAs(postgres.username, postgres.password, block)

    private fun count(sql: String) = asOwner { it.queryInt("SELECT count(*) FROM $sql") }

    @Test
    fun given_oldAndRecentRows_when_run_then_onlyThoseBeyondRetentionAreDeleted_inBatches() = runBlocking<Unit> {
        val uid = "uid-${UUID.randomUUID()}"
        val (oldMessage, recentMessage, memory) = List(3) { UUID.randomUUID() }
        val (expiredExport, liveExport) = List(2) { UUID.randomUUID() }
        asOwner {
            it.seedUser(uid)
            it.run(
                """
                INSERT INTO companion.chat_messages (id, user_id, role, content, status, created_at) VALUES
                    ('$oldMessage', '$uid', 'user', 'old', 'complete', now() - interval '12 months 1 day'),
                    ('$recentMessage', '$uid', 'user', 'recent', 'complete', now() - interval '12 months' + interval '1 day');
                INSERT INTO memory.memories (id, user_id, category, text, entities, source, source_message_id)
                    VALUES ('$memory', '$uid', 'injury', 'Sore knee', '{knee}', 'chat', '$oldMessage');
                INSERT INTO identity.data_requests (id, user_id, kind, status) VALUES
                    ('$expiredExport', '$uid', 'export', 'done'), ('$liveExport', '$uid', 'export', 'done');
                INSERT INTO identity.export_files (request_id, user_id, body, byte_size, expires_at) VALUES
                    ('$expiredExport', '$uid', '\x00', 1, now() - interval '1 minute'),
                    ('$liveExport', '$uid', '\x00', 1, now() + interval '1 day');
                INSERT INTO ops.idempotency_keys (key, user_id, route, request_hash, status_code, created_at)
                    SELECT gen_random_uuid(), '$uid', 'POST /v1/me', 'h', 200, now() - interval '25 hours'
                    FROM generate_series(1, $OLD_KEYS);
                INSERT INTO ops.idempotency_keys (key, user_id, route, request_hash, status_code, created_at)
                    VALUES (gen_random_uuid(), '$uid', 'POST /v1/me', 'h', 200, now() - interval '23 hours');
                """.trimIndent(),
            )
        }

        val result = job.run()

        assertEquals(RetentionJob.Result(chat = 1, exports = 1, idempotencyKeys = OLD_KEYS), result)
        assertEquals(0, count("companion.chat_messages WHERE id = '$oldMessage'"))
        assertEquals(1, count("companion.chat_messages WHERE id = '$recentMessage'"))
        assertEquals(1, count("memory.memories WHERE id = '$memory' AND source_message_id IS NULL"))
        assertEquals(0, count("identity.export_files WHERE request_id = '$expiredExport'"))
        assertEquals(1, count("identity.export_files WHERE request_id = '$liveExport'"))
        assertEquals(1, count("ops.idempotency_keys WHERE user_id = '$uid'"))
        assertEquals(RetentionJob.Result(0, 0, 0), job.run()) // nothing left to do
    }
}
