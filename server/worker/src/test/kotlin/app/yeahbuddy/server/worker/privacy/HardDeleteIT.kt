// HardDeleteJob against a REAL Postgres, logged in as app_privacy like the worker. User A (deleting, due) has a row
// in EVERY table with a user_id column (found through information_schema), user B too: after the run A has 0 rows
// everywhere, A's ai_calls carry one `deleted:<hmac>` id, B is untouched and one audit row is written. An eraser
// failure leaves everything in place (request queued, `eraser_failed`); a second run and a not-yet-due request do
// nothing. The guard test fails for any future user_id table that neither cascades from identity.users nor is erased
// by the job. The Firebase case runs against the local Auth emulator (skipped when it isn't running).
// Skipped automatically when Docker isn't running.
package app.yeahbuddy.server.worker.privacy

import app.yeahbuddy.server.core.auth.DeployEnv
import app.yeahbuddy.server.core.auth.FirebaseAdmin
import app.yeahbuddy.server.core.auth.FirebaseConfig
import app.yeahbuddy.server.core.db.Database
import app.yeahbuddy.server.core.db.DbConfig
import app.yeahbuddy.server.core.db.TestPostgres
import app.yeahbuddy.server.core.db.TestPostgres.connectAs
import app.yeahbuddy.server.core.db.TestPostgres.owner
import app.yeahbuddy.server.core.db.TestPostgres.queryInt
import app.yeahbuddy.server.core.db.TestPostgres.run
import com.google.firebase.auth.AuthErrorCode
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseAuthException
import com.google.firebase.auth.UserRecord
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.BeforeAll
import org.testcontainers.junit.jupiter.Container
import org.testcontainers.junit.jupiter.Testcontainers
import org.testcontainers.postgresql.PostgreSQLContainer
import java.net.InetSocketAddress
import java.net.Socket
import java.sql.Connection
import java.time.Clock
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

@Testcontainers(disabledWithoutDocker = true)
class HardDeleteIT {

    companion object {
        @Container
        @JvmStatic
        val postgres: PostgreSQLContainer = TestPostgres.container()

        private lateinit var db: Database

        @BeforeAll
        @JvmStatic
        fun connect() {
            val privacy = DbConfig(postgres.jdbcUrl, "app_privacy", TestPostgres.ROLE_PASSWORD)
            db = Database.connect(app = privacy, migrate = postgres.owner())
        }

        @AfterAll
        @JvmStatic
        fun close() = db.close()

        private val anonymiser = Anonymiser("test-only-anon-key".toByteArray())
    }

    /** Records the uids it erased; throws [failure] instead when set. */
    private class FakeEraser(var failure: Exception? = null) : AccountEraser {
        val erased = CopyOnWriteArrayList<String>()
        override val name = "fake"

        override fun erase(uid: String) {
            failure?.let { throw it }
            erased += uid
        }
    }

    private fun job(vararg erasers: AccountEraser) =
        HardDeleteJob(db.exposed, erasers.toList(), AccountRows(anonymiser), Clock.systemUTC(), maxPerRun = 100)

    private fun <T> asOwner(block: (Connection) -> T) = postgres.connectAs(postgres.username, postgres.password, block)

    private fun count(sql: String) = asOwner { it.queryInt("SELECT count(*) FROM $sql") }

    private fun uid() = "uid-${UUID.randomUUID()}"

    /** [uid] (already `deleting`) asked to be deleted; the request is due [due] (SQL). */
    private fun requestDeletion(uid: String, due: String = "now() - interval '1 day'"): UUID = UUID.randomUUID().also {
        asOwner { c ->
            c.run(
                "INSERT INTO identity.data_requests (id, user_id, kind, status, due_at) " +
                    "VALUES ('$it', '$uid', 'deletion', 'queued', $due)",
            )
        }
    }

    private fun request(id: UUID): String = asOwner { c ->
        c.createStatement().use { st ->
            st.executeQuery("SELECT status || '/' || coalesce(error, '-') FROM identity.data_requests WHERE id = '$id'")
                .use {
                    it.next()
                    it.getString(1)
                }
        }
    }

    /** Every base table with a user_id column, as information_schema lists it. */
    private fun userIdTables(): Set<String> = asOwner { c ->
        c.createStatement().use { st ->
            st.executeQuery(
                "SELECT c.table_schema || '.' || c.table_name FROM information_schema.columns c " +
                    "JOIN information_schema.tables t ON t.table_schema = c.table_schema " +
                    "AND t.table_name = c.table_name AND t.table_type = 'BASE TABLE' " +
                    "WHERE c.column_name = 'user_id' AND c.table_schema NOT IN ('pg_catalog', 'information_schema')",
            ).use { rs -> buildSet { while (rs.next()) add(rs.getString(1)) } }
        }
    }

    @Test
    fun given_dueDeletion_when_run_then_zeroRowsForAEverywhere_aiCallsAnonymised_BUntouched_oneAuditRow() =
        runBlocking {
            val exercise = asOwner { it.seedExercise() }
            val a = asOwner { it.seedEverything(uid(), exercise, status = "deleting") }.uid
            val b = asOwner { it.seedEverything(uid(), exercise) }.uid
            requestDeletion(a)
            val eraser = FakeEraser()

            assertEquals(JobRunResponse(processed = 1, failed = 0), job(eraser).runDue())

            assertEquals(listOf(a), eraser.erased)
            val tables = userIdTables()
            assertEquals(SEEDED_TABLES, tables, "a user_id table is missing from seedEverything (or gone)")
            tables.forEach { table ->
                assertEquals(0, count("$table WHERE user_id = '$a'"), "$table still has rows of A")
                assertTrue(count("$table WHERE user_id = '$b'") > 0, "$table lost B's rows")
            }
            assertEquals(0, count("identity.users WHERE id = '$a'"))
            assertEquals(1, count("identity.users WHERE id = '$b'"))

            val anonId = anonymiser.anonId(a)
            assertTrue(Regex("deleted:[0-9a-f]{64}").matches(anonId))
            assertEquals(2, count("ai.ai_calls WHERE user_id = '$anonId'"), "both of A's calls share one anon id")
            assertEquals(
                1,
                count(
                    "admin.audit_log WHERE admin_id IS NULL AND action = 'user.deleted' AND entity_type = 'user' " +
                        "AND entity_id = '$anonId'",
                ),
            )
            assertEquals(0, count("admin.audit_log WHERE entity_id = '$a'"), "the audit row must not name the uid")

            // Idempotent: a second run (or a second worker) finds nothing to claim.
            assertEquals(JobRunResponse(processed = 0, failed = 0), job(eraser).runDue())
            assertEquals(1, count("admin.audit_log WHERE entity_id = '$anonId'"))
        }

    @Test
    fun given_twoWorkers_when_runAtTheSameTime_then_oneErasesTheAccount_andTheOtherFindsNothing() = runBlocking {
        val a = asOwner { it.seedEverything(uid(), it.seedExercise(), status = "deleting") }.uid
        requestDeletion(a)
        val eraser = FakeEraser()

        // Both claim at once: FOR UPDATE SKIP LOCKED lets only one take the request.
        val results = listOf(job(eraser), job(eraser)).map { async { it.runDue() } }.awaitAll()

        assertEquals(1, results.sumOf { it.processed }, "the account must be processed exactly once: $results")
        assertEquals(0, results.sumOf { it.failed })
        assertEquals(listOf(a), eraser.erased, "Firebase must be asked once")
        assertEquals(0, count("identity.users WHERE id = '$a'"))
        assertEquals(1, count("admin.audit_log WHERE entity_id = '${anonymiser.anonId(a)}'"))
    }

    @Test
    fun given_eraserFails_when_run_then_requestQueuedWithEraserFailed_andNothingDeleted() = runBlocking<Unit> {
        val a = asOwner { it.seedEverything(uid(), it.seedExercise(), status = "deleting") }.uid
        val request = requestDeletion(a)

        val result = job(FakeEraser(failure = IllegalStateException("firebase down"))).runDue()

        assertEquals(1, count("identity.users WHERE id = '$a'"), "A was deleted although Firebase failed")
        assertEquals(JobRunResponse(processed = 0, failed = 1), result)
        assertEquals("queued/${HardDeleteJob.ERASER_FAILED}", request(request))
        SEEDED_TABLES.forEach { assertTrue(count("$it WHERE user_id = '$a'") > 0, "$it lost rows of A") }
        // Not due any more, so the other tests' runs leave it alone.
        asOwner { it.run("UPDATE identity.data_requests SET due_at = now() + interval '1 year' WHERE id = '$request'") }
    }

    @Test
    fun given_requestNotYetDue_when_run_then_untouched() = runBlocking {
        val a = uid()
        asOwner { it.seedUser(a, status = "deleting") }
        val request = requestDeletion(a, due = "now() + interval '1 day'")
        val eraser = FakeEraser()

        assertEquals(JobRunResponse(processed = 0, failed = 0), job(eraser).runDue())

        assertEquals(emptyList(), eraser.erased)
        assertEquals("queued/-", request(request))
        assertEquals(1, count("identity.users WHERE id = '$a'"))
    }

    @Test
    fun guard_everyUserIdTable_cascadesFromUsers_orIsErasedByTheJob() {
        val cascading = asOwner { c ->
            c.createStatement().use { st ->
                st.executeQuery(
                    "SELECT k.table_schema || '.' || k.table_name FROM information_schema.referential_constraints r " +
                        "JOIN information_schema.key_column_usage k ON k.constraint_schema = r.constraint_schema " +
                        "AND k.constraint_name = r.constraint_name " +
                        "JOIN information_schema.constraint_column_usage u " +
                        "ON u.constraint_schema = r.constraint_schema AND u.constraint_name = r.constraint_name " +
                        "WHERE k.column_name = 'user_id' AND r.delete_rule = 'CASCADE' " +
                        "AND u.table_schema = 'identity' AND u.table_name = 'users' AND u.column_name = 'id'",
                ).use { rs -> buildSet { while (rs.next()) add(rs.getString(1)) } }
            }
        }
        val erasedByTheJob = Anonymiser.ANONYMISED_TABLES + AccountRows.DELETED_BY_UID

        val uncovered = userIdTables() - cascading - erasedByTheJob

        assertEquals(
            emptySet(),
            uncovered,
            "Personal data would outlive a deleted account. Give these tables ON DELETE CASCADE to identity.users, " +
                "or add them to Anonymiser.ANONYMISED_TABLES / AccountRows.DELETED_BY_UID (and erase them there).",
        )
    }

    @Test
    fun given_firebaseEmulator_when_due_then_theFirebaseUserIsGone_andAMissingOneCountsAsErased() = runBlocking {
        val host = System.getenv(FirebaseConfig.EMULATOR_HOST_ENV).orEmpty()
        assumeTrue(emulatorUp(host), "Auth emulator not running at '$host'")
        val auth = FirebaseAuth.getInstance(FirebaseAdmin.app(FirebaseConfig("demo-yeahbuddy", host, DeployEnv.LOCAL)))
        val a = uid()
        auth.createUser(UserRecord.CreateRequest().setUid(a))
        asOwner { it.seedUser(a, status = "deleting") }
        requestDeletion(a)
        val eraser = FirebaseAccountEraser(auth)

        assertEquals(JobRunResponse(processed = 1, failed = 0), job(eraser).runDue())

        val gone = assertFailsWith<FirebaseAuthException> { auth.getUser(a) }
        assertEquals(AuthErrorCode.USER_NOT_FOUND, gone.authErrorCode)
        assertEquals(0, count("identity.users WHERE id = '$a'"))
        eraser.erase(a) // already gone: no error
    }

    private fun emulatorUp(host: String): Boolean = host.isNotEmpty() && runCatching {
        val (name, port) = host.split(':')
        Socket().use { it.connect(InetSocketAddress(name, port.toInt()), EMULATOR_CONNECT_MS) }
    }.isSuccess
}

private const val EMULATOR_CONNECT_MS = 1_000
