// GuestPurgeJob against a REAL Postgres, logged in as app_privacy like the worker: an anonymous account inactive for
// 31 days is fully gone (training, applied_changes and every other user table; ai_calls anonymised; one `user.purged`
// audit row); 29 days, or a real (google) account inactive for 31 days, stays; a guest who became active between
// "who is due" and the DELETE is skipped (0 rows). Skipped automatically when Docker isn't running.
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
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@Testcontainers(disabledWithoutDocker = true)
class GuestPurgeIT {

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

    private val job by lazy {
        GuestPurgeJob(db.exposed, AccountRows(anonymiser), Clock.systemUTC(), inactiveDays = 30, batch = 1000)
    }

    private fun <T> asOwner(block: (Connection) -> T) = postgres.connectAs(postgres.username, postgres.password, block)

    private fun count(sql: String) = asOwner { it.queryInt("SELECT count(*) FROM $sql") }

    /** A user with data in every table, signed in with [provider], last active [daysAgo] days ago. */
    private fun account(provider: String, daysAgo: Int): String {
        val uid = "uid-${UUID.randomUUID()}"
        asOwner {
            it.seedEverything(uid, it.seedExercise())
            it.run(
                "UPDATE identity.users SET auth_provider = '$provider', " +
                    "email = ${if (provider == "anonymous") "NULL" else "email"}, " +
                    "last_active_at = now() - interval '$daysAgo days' WHERE id = '$uid'",
            )
        }
        return uid
    }

    @Test
    fun given_guestInactive31Days_when_run_then_fullyGone_andRecentGuestsAndRealAccountsStay() = runBlocking<Unit> {
        val idle = account("anonymous", daysAgo = 31)
        val recent = account("anonymous", daysAgo = 29)
        val real = account("google", daysAgo = 31)

        val result = job.run()

        assertEquals(JobRunResponse(processed = 1, failed = 0), result)
        assertEquals(0, count("identity.users WHERE id = '$idle'"))
        SEEDED_TABLES.forEach {
            assertEquals(0, count("$it WHERE user_id = '$idle'"), "$it still has the guest's rows")
        }
        assertEquals(2, count("ai.ai_calls WHERE user_id = '${anonymiser.anonId(idle)}'"))
        assertEquals(
            1,
            count("admin.audit_log WHERE action = 'user.purged' AND entity_id = '${anonymiser.anonId(idle)}'"),
        )
        listOf(recent, real).forEach { uid ->
            assertEquals(1, count("identity.users WHERE id = '$uid'"))
            assertTrue(count("training.workouts WHERE user_id = '$uid'") > 0)
            assertTrue(count("sync.applied_changes WHERE user_id = '$uid'") > 0)
        }
    }

    @Test
    fun given_guestActiveAgainMidRun_when_purged_then_zeroRows_andNothingTouched() {
        val guest = account("anonymous", daysAgo = 40)
        assertTrue(guest in job.candidates())

        asOwner { it.run("UPDATE identity.users SET last_active_at = now() WHERE id = '$guest'") } // POST /v1/me

        assertFalse(job.purge(guest))
        assertEquals(1, count("identity.users WHERE id = '$guest'"))
        assertEquals(2, count("ai.ai_calls WHERE user_id = '$guest'"))
        assertEquals(1, count("ops.idempotency_keys WHERE user_id = '$guest'"))
    }
}
