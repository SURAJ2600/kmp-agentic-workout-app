// The Postgres idempotency store (ops.idempotency_keys): claim / replay / mismatch / in-progress, per-user keys,
// release, the 24-hour takeover, that only ONE of many concurrent first requests (or takeovers) wins the claim, and
// that a stale owner whose claim was taken over can no longer complete or release it (claim_token, V010).
package app.yeahbuddy.server.core.db

import app.yeahbuddy.server.core.db.TestPostgres.api
import app.yeahbuddy.server.core.db.TestPostgres.owner
import app.yeahbuddy.server.core.http.ExposedIdempotencyStore
import app.yeahbuddy.server.core.http.IdempotencyClaim
import app.yeahbuddy.server.core.http.StoredResponse
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.BeforeAll
import org.testcontainers.junit.jupiter.Container
import org.testcontainers.junit.jupiter.Testcontainers
import org.testcontainers.postgresql.PostgreSQLContainer
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

@Testcontainers(disabledWithoutDocker = true)
class IdempotencyStoreIT {

    companion object {
        @Container
        @JvmStatic
        val postgres: PostgreSQLContainer = TestPostgres.container()

        private lateinit var db: Database

        @BeforeAll
        @JvmStatic
        fun connect() {
            db = Database.connect(app = postgres.api(), migrate = postgres.owner()) // runs as app_api, like the API
        }

        @AfterAll
        @JvmStatic
        fun close() = db.close()
    }

    private val start = Instant.parse("2026-11-18T10:00:00Z")
    private val store = ExposedIdempotencyStore(db.exposed, Clock.fixed(start, ZoneOffset.UTC))
    private val user = "u-${UUID.randomUUID()}"
    private val key = UUID.randomUUID()
    private val done = StoredResponse(HttpStatusCode.Accepted, buildJsonObject { put("id", JsonPrimitive("r1")) })

    private suspend fun ExposedIdempotencyStore.claimed(route: String = "DELETE /v1/me", hash: String = "h1") =
        assertIs<IdempotencyClaim.Claimed>(claim(user, key, route, hash)).token

    private fun at(offset: Duration) = ExposedIdempotencyStore(db.exposed, Clock.fixed(start + offset, ZoneOffset.UTC))

    @Test
    fun firstClaim_thenInProgress_thenReplayAfterComplete() = runTest {
        val token = store.claimed()
        assertEquals(IdempotencyClaim.InProgress, store.claim(user, key, "DELETE /v1/me", "h1"))

        assertTrue(store.complete(user, key, token, done))

        assertEquals(IdempotencyClaim.Replay(done), store.claim(user, key, "DELETE /v1/me", "h1"))
    }

    @Test
    fun differentBodyOrRoute_isMismatch() = runTest {
        store.complete(user, key, store.claimed(), done)

        assertEquals(IdempotencyClaim.Mismatch, store.claim(user, key, "DELETE /v1/me", "h2"))
        assertEquals(IdempotencyClaim.Mismatch, store.claim(user, key, "POST /v1/me/export", "h1"))
    }

    @Test
    fun keysArePerUser() = runTest {
        store.claim(user, key, "DELETE /v1/me", "h1")

        assertIs<IdempotencyClaim.Claimed>(store.claim("other-$user", key, "DELETE /v1/me", "h1"))
    }

    @Test
    fun release_freesTheKey() = runTest {
        assertTrue(store.release(user, key, store.claimed()))

        assertIs<IdempotencyClaim.Claimed>(store.claim(user, key, "DELETE /v1/me", "h1"))
    }

    @Test
    fun after24Hours_theKeyRunsAgain_evenWithAnotherBody() = runTest {
        store.complete(user, key, store.claimed(), done)
        val later = at(Duration.ofHours(25))
        val justInside = at(Duration.ofHours(23))

        assertEquals(IdempotencyClaim.Replay(done), justInside.claim(user, key, "DELETE /v1/me", "h1"))
        assertIs<IdempotencyClaim.Claimed>(later.claim(user, key, "DELETE /v1/me", "h2"))
        assertEquals(IdempotencyClaim.InProgress, later.claim(user, key, "DELETE /v1/me", "h2"))
    }

    @Test
    fun stuckInProgressClaim_isTakenOverAfterTheLease_butNotBefore() = runTest {
        store.claim(user, key, "DELETE /v1/me", "h1") // the process died here: no complete, no release
        val inside = at(Duration.ofSeconds(119))
        val after = at(Duration.ofSeconds(121))

        assertEquals(IdempotencyClaim.InProgress, inside.claim(user, key, "DELETE /v1/me", "h1"))
        assertIs<IdempotencyClaim.Claimed>(after.claim(user, key, "DELETE /v1/me", "h1"))
        assertEquals(IdempotencyClaim.InProgress, after.claim(user, key, "DELETE /v1/me", "h1")) // the new claim holds
    }

    @Test
    fun completedResponse_isStillReplayedAfterTheLease() = runTest {
        store.complete(user, key, store.claimed(), done)
        val after = at(Duration.ofMinutes(3))

        assertEquals(IdempotencyClaim.Replay(done), after.claim(user, key, "DELETE /v1/me", "h1"))
    }

    @Test
    fun concurrentFirstRequests_exactlyOneClaims() {
        val claims = runBlocking(Dispatchers.IO) {
            (1..10).map { async { store.claim(user, key, "DELETE /v1/me", "h1") } }.awaitAll()
        }

        assertEquals(1, claims.count { it is IdempotencyClaim.Claimed })
        assertEquals(9, claims.count { it == IdempotencyClaim.InProgress })
    }

    // A claims, runs past the lease, B takes over; A then fails. A's release must not free B's live claim, or a
    // retry C would run the action alongside B.
    @Test
    fun staleOwnerRelease_afterTakeover_keepsNewClaim() = runTest {
        val tokenA = store.claimed()
        val later = at(Duration.ofSeconds(121))
        val tokenB = later.claimed()

        assertFalse(store.release(user, key, tokenA))

        assertEquals(IdempotencyClaim.InProgress, later.claim(user, key, "DELETE /v1/me", "h1")) // C waits for B
        assertTrue(later.release(user, key, tokenB))
    }

    // Same race, but A succeeds late: its complete must not overwrite B's running row; C replays B's answer.
    @Test
    fun staleOwnerComplete_afterTakeover_doesNotOverwrite() = runTest {
        val tokenA = store.claimed()
        val later = at(Duration.ofSeconds(121))
        val tokenB = later.claimed()
        val doneByB = StoredResponse(HttpStatusCode.Accepted, buildJsonObject { put("id", JsonPrimitive("r2")) })

        assertFalse(store.complete(user, key, tokenA, done))
        assertEquals(IdempotencyClaim.InProgress, later.claim(user, key, "DELETE /v1/me", "h1"))

        assertTrue(later.complete(user, key, tokenB, doneByB))
        assertEquals(IdempotencyClaim.Replay(doneByB), later.claim(user, key, "DELETE /v1/me", "h1"))
    }

    // A finished claim can't be completed or released again with its old token (status_code is no longer 0).
    @Test
    fun completedClaim_cannotBeReleasedOrCompletedAgain() = runTest {
        val token = store.claimed()
        assertTrue(store.complete(user, key, token, done))

        assertFalse(store.release(user, key, token))
        assertFalse(store.complete(user, key, token, StoredResponse(HttpStatusCode.OK, null)))
        assertEquals(IdempotencyClaim.Replay(done), store.claim(user, key, "DELETE /v1/me", "h1"))
    }

    @Test
    fun concurrentTakeovers_exactlyOneClaims() {
        runBlocking { store.claimed() } // the first owner died; its claim is past the lease for everyone below
        val later = at(Duration.ofSeconds(121))
        val claims = runBlocking(Dispatchers.IO) {
            (1..10).map { async { later.claim(user, key, "DELETE /v1/me", "h1") } }.awaitAll()
        }

        assertEquals(1, claims.count { it is IdempotencyClaim.Claimed })
        assertEquals(9, claims.count { it == IdempotencyClaim.InProgress })
    }

    @Test
    fun noBodyResponses_replayWithoutABody() = runTest {
        val noContent = StoredResponse(HttpStatusCode.NoContent, null)
        store.complete(user, key, store.claimed("DELETE /v1/me/devices/x"), noContent)

        assertEquals(IdempotencyClaim.Replay(noContent), store.claim(user, key, "DELETE /v1/me/devices/x", "h1"))
    }
}
