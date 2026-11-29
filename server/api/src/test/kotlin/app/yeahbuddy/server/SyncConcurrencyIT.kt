// The per-user push lock (docs/plans/M06-sync.md §6.1, §9 "lost updates / out-of-order versions"): every push starts
// with pg_advisory_xact_lock(1, hashtext(uid)). T1 (a raw connection, as app_api) holds that lock; a push for the same
// user (T2) must wait, visibly, in pg_locks, and finish once T1 commits. A push for another user is not blocked.
package app.yeahbuddy.server

import app.yeahbuddy.model.sync.PushRequest
import app.yeahbuddy.model.sync.SyncChange
import app.yeahbuddy.model.sync.WorkoutDto
import app.yeahbuddy.server.core.auth.VerifiedUser
import app.yeahbuddy.server.core.db.Database
import app.yeahbuddy.server.core.db.TestPostgres
import app.yeahbuddy.server.core.db.TestPostgres.api
import app.yeahbuddy.server.core.db.TestPostgres.connectAs
import app.yeahbuddy.server.core.db.TestPostgres.owner
import app.yeahbuddy.server.core.db.TestPostgres.queryInt
import app.yeahbuddy.server.core.db.TestPostgres.run
import app.yeahbuddy.server.training.SyncRepository
import app.yeahbuddy.server.training.SyncService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.BeforeAll
import org.testcontainers.junit.jupiter.Container
import org.testcontainers.junit.jupiter.Testcontainers
import org.testcontainers.postgresql.PostgreSQLContainer
import java.sql.DriverManager
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Instant

@Testcontainers(disabledWithoutDocker = true)
class SyncConcurrencyIT {

    companion object {
        @Container
        @JvmStatic
        val postgres: PostgreSQLContainer = TestPostgres.container()

        private lateinit var db: Database

        @BeforeAll
        @JvmStatic
        fun connect() {
            db = Database.connect(app = postgres.api(), migrate = postgres.owner()) // pushes run as app_api
        }

        @AfterAll
        @JvmStatic
        fun close() = db.close()

        private const val WAIT_MS = 5_000L
        private const val POLL_MS = 50L
    }

    private val run = UUID.randomUUID().toString().take(8)
    private val user = VerifiedUser("lock-$run", "password", null, emailVerified = false)
    private val other = VerifiedUser("lock-other-$run", "password", null, emailVerified = false)
    private val service = SyncService(SyncRepository(db.exposed))

    init {
        postgres.connectAs(postgres.username, postgres.password) {
            it.run("INSERT INTO identity.users (id) VALUES ('${user.uid}'), ('${other.uid}')")
        }
    }

    private fun pushRequest(): PushRequest {
        val t = Instant.parse("2026-11-24T10:00:00Z")
        val w = WorkoutDto(UUID.randomUUID().toString(), t, null, "empty", null, null, null, null, t, false)
        return PushRequest(listOf(SyncChange.of(UUID.randomUUID().toString(), w)))
    }

    /** Pushes waiting for a (1, x) advisory lock right now. pg_locks is readable by every role. */
    private fun waitingPushes(): Int = postgres.connectAs("app_api", TestPostgres.API_PASSWORD) {
        it.queryInt("SELECT count(*) FROM pg_locks WHERE locktype = 'advisory' AND NOT granted AND classid = 1")
    }

    @Test
    fun given_userLockHeld_when_sameUserPushes_then_waitsInPgLocks_untilT1Commits() = runBlocking {
        DriverManager.getConnection(postgres.jdbcUrl, "app_api", TestPostgres.API_PASSWORD).use { t1 ->
            t1.autoCommit = false
            t1.run("SELECT pg_advisory_xact_lock(1, hashtext('${user.uid}'))")

            val t2 = async(Dispatchers.IO) { service.push(user, pushRequest()) }
            var seenWaiting = false
            withTimeout(WAIT_MS) {
                while (!seenWaiting && !t2.isCompleted) {
                    seenWaiting = waitingPushes() == 1
                    if (!seenWaiting) delay(POLL_MS)
                }
            }
            assertTrue(seenWaiting, "T2 must wait for the user's advisory lock")
            assertFalse(t2.isCompleted, "T2 can't finish while T1 holds the lock")

            // Another user's push uses another lock key and goes straight through.
            assertEquals(1, service.push(other, pushRequest()).applied.size)

            t1.commit() // releases the xact lock
            assertEquals(1, withTimeout(WAIT_MS) { t2.await() }.applied.size)
        }
        assertEquals(0, waitingPushes())
    }
}
