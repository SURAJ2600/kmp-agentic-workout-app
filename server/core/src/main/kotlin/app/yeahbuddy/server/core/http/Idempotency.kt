// Safe retries for writes (API Design p7): the app sends `Idempotency-Key: <uuid>`, and a repeat of the same request
// within 24 hours gets the stored response instead of running the action twice (e.g. a DELETE /v1/me retried on a
// flaky gym connection). Like a de-duplicating WorkManager unique-work name, but on the server.
//
//   first request    claim the key (row with status 0 = running) -> run -> store status + body (2xx only)
//   repeat, done     same body -> replay the stored response;  different body -> 409 conflict
//   repeat, running  409 conflict (a concurrent duplicate never runs the action a second time)
//   stuck running    after a 2-minute lease the claim is taken over (the first process died before it could
//                    complete or release, e.g. killed by a deploy), so the key isn't blocked for 24 hours
//   failure          the claim is removed, so the client can retry with the same key
//   after 24 hours   the key is free again (the old row is taken over; the worker purges old rows later)
//   claim lost       every claim gets a random claim_token (a "fencing token"); complete/release only touch the row
//                    while it still carries that token, so a slow request whose claim was taken over can't free or
//                    overwrite the new owner's row (it still answers its own client; a WARN line is logged)
// Keys are per user: two users can't collide or see each other's responses. The header is optional.
package app.yeahbuddy.server.core.http

import app.yeahbuddy.server.core.auth.user
import app.yeahbuddy.server.core.db.readCommitted
import app.yeahbuddy.server.core.ops.IdempotencyKeys
import app.yeahbuddy.server.core.text.sha256Hex
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.ApplicationCall
import io.ktor.server.response.respond
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonElement
import org.jetbrains.exposed.v1.core.and
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.core.less
import org.jetbrains.exposed.v1.core.or
import org.jetbrains.exposed.v1.jdbc.Database
import org.jetbrains.exposed.v1.jdbc.deleteWhere
import org.jetbrains.exposed.v1.jdbc.insertIgnore
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.update
import org.slf4j.LoggerFactory
import java.time.Clock
import java.time.Duration
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.UUID

const val IDEMPOTENCY_KEY_HEADER = "Idempotency-Key"

/** What a handler produced; stored and replayed as is. A null [body] means no body (e.g. 204). */
data class StoredResponse(val status: HttpStatusCode, val body: JsonElement?)

/** The outcome of trying to claim a key. */
sealed interface IdempotencyClaim {
    /**
     * The key is ours: run the action, then [IdempotencyStore.complete] or [IdempotencyStore.release] with [token]
     * (proof that the claim is still ours, not taken over after the lease).
     */
    data class Claimed(val token: UUID) : IdempotencyClaim

    /** Same request already finished: send this again. */
    data class Replay(val response: StoredResponse) : IdempotencyClaim

    /** Same request is still running (concurrent duplicate). */
    data object InProgress : IdempotencyClaim

    /** The key was used for a different route or body. */
    data object Mismatch : IdempotencyClaim
}

interface IdempotencyStore {
    suspend fun claim(userId: String, key: UUID, route: String, requestHash: String): IdempotencyClaim

    /** Stores [response] if the claim [token] still holds the running row; false = the claim was lost. */
    suspend fun complete(userId: String, key: UUID, token: UUID, response: StoredResponse): Boolean

    /** Frees the key if the claim [token] still holds the running row; false = the claim was lost. */
    suspend fun release(userId: String, key: UUID, token: UUID): Boolean

    companion object {
        /** How long a stored response is replayed (API Design). */
        val TTL: Duration = Duration.ofHours(24)

        /**
         * How long a running claim (status 0) blocks the key. Must stay longer than the slowest idempotent route
         * (the HTTP timeouts are seconds; the AI gateway caps a whole call, fallback included, at 100 s), so only a
         * claim whose process died is taken over. If one still overruns, its claim token stops it from freeing or
         * overwriting the new owner's row.
         */
        val IN_PROGRESS_LEASE: Duration = Duration.ofMinutes(2)
    }
}

/**
 * Runs [block] at most once per (caller, Idempotency-Key) and responds with its result, or with the stored
 * one for a repeat. Only inside authenticatedUser { } routes (the key is scoped to `call.user`).
 * [route] names the action (e.g. "DELETE /v1/me"); [requestBody] is the raw body, so a changed body is detected.
 */
suspend fun ApplicationCall.idempotent(
    store: IdempotencyStore,
    route: String,
    requestBody: String,
    block: suspend () -> StoredResponse,
) {
    val header = request.headers[IDEMPOTENCY_KEY_HEADER]
    if (header == null) {
        respondStored(block())
        return
    }
    val key = header.toUuidOrNull()
        ?: return respondError(HttpStatusCode.BadRequest, "validation_failed", "$IDEMPOTENCY_KEY_HEADER must be a UUID")
    val userId = user.uid

    when (val claim = store.claim(userId, key, route, requestHash(route, requestBody))) {
        is IdempotencyClaim.Replay -> respondStored(claim.response)
        IdempotencyClaim.InProgress -> respondConflict("A request with this $IDEMPOTENCY_KEY_HEADER is still running")
        IdempotencyClaim.Mismatch -> respondConflict("$IDEMPOTENCY_KEY_HEADER was already used for a different request")
        is IdempotencyClaim.Claimed -> runClaimed(store, key, claim.token, route, block)
    }
}

/** Runs [block] under our claim, then stores a success or frees the key (error, exception or cancellation). */
private suspend fun ApplicationCall.runClaimed(
    store: IdempotencyStore,
    key: UUID,
    token: UUID,
    route: String,
    block: suspend () -> StoredResponse,
) {
    val userId = user.uid
    var finished = false
    try {
        val response = block()
        // Only successes are kept; after an error response the client may retry the same key.
        if (response.status.isSuccessCode()) {
            finished = true
            if (!store.complete(userId, key, token, response)) logClaimLost(route)
        }
        respondStored(response)
    } finally {
        // Free the key even while cancelling.
        if (!finished && !withContext(NonCancellable) { store.release(userId, key, token) }) logClaimLost(route)
    }
}

private val log = LoggerFactory.getLogger("app.yeahbuddy.server.idempotency")

/** The claim ran past the lease and was taken over: our result is not stored. Route only, never the body. */
private fun logClaimLost(route: String) = log.warn("idempotency_claim_lost route={}", route)

private fun HttpStatusCode.isSuccessCode() = value in HttpStatusCode.OK.value..<HttpStatusCode.MultipleChoices.value

private suspend fun ApplicationCall.respondStored(response: StoredResponse) {
    if (response.body == null) respond(response.status) else respond(response.status, response.body)
}

private suspend fun ApplicationCall.respondConflict(message: String) =
    respondError(HttpStatusCode.Conflict, "conflict", message)

private fun String.toUuidOrNull(): UUID? {
    // UUID.fromString also accepts short forms like "1-2-3-4-5"; insist on the canonical 36 characters.
    if (length != CANONICAL_UUID_LENGTH) return null
    return runCatching { UUID.fromString(this) }.getOrNull()
}

private const val CANONICAL_UUID_LENGTH = 36

/** SHA-256 (hex) of route + body: equal for a true retry, different when anything in the request changed. */
internal fun requestHash(route: String, body: String): String = sha256Hex("$route\n$body")

/** Postgres-backed store (ops.idempotency_keys, V004). The primary key (user_id, key) settles races. */
class ExposedIdempotencyStore(private val db: Database, private val clock: Clock = Clock.systemUTC()) :
    IdempotencyStore {

    override suspend fun claim(userId: String, key: UUID, route: String, requestHash: String): IdempotencyClaim =
        // READ COMMITTED set explicitly (Exposed 1.6.1 defaults to it on Postgres, but a pool or library change must
        // not silently switch it to REPEATABLE READ): two concurrent takeovers of one stale row must end as
        // "one wins, the other sees InProgress", not as a serialization error (the loser's UPDATE re-checks its WHERE
        // against the winner's committed row and matches nothing).
        db.readCommitted {
            val now = OffsetDateTime.now(clock).withOffsetSameInstant(ZoneOffset.UTC)
            // INSERT ... ON CONFLICT DO NOTHING: exactly one of several concurrent first requests gets the row.
            val token = UUID.randomUUID()
            val inserted = IdempotencyKeys.insertIgnore {
                it[IdempotencyKeys.userId] = userId
                it[IdempotencyKeys.key] = key
                it[IdempotencyKeys.route] = route
                it[IdempotencyKeys.requestHash] = requestHash
                it[statusCode] = IdempotencyKeys.IN_PROGRESS
                it[createdAt] = now
                it[claimToken] = token
            }.insertedCount
            if (inserted == 1) return@readCommitted IdempotencyClaim.Claimed(token)

            // Older than 24 h, or a running claim past its lease: take the row over, but only if nobody else just
            // did (conditional update: the winner moves created_at to now, so a second taker's WHERE stops matching).
            val expired = IdempotencyKeys.createdAt less now.minus(IdempotencyStore.TTL)
            val stuck = (IdempotencyKeys.statusCode eq IdempotencyKeys.IN_PROGRESS) and
                (IdempotencyKeys.createdAt less now.minus(IdempotencyStore.IN_PROGRESS_LEASE))
            val takenOver = IdempotencyKeys.update({ rowOf(userId, key) and (expired or stuck) }) {
                it[IdempotencyKeys.route] = route
                it[IdempotencyKeys.requestHash] = requestHash
                it[statusCode] = IdempotencyKeys.IN_PROGRESS
                it[responseBody] = null
                it[createdAt] = now
                it[claimToken] = token
            }
            if (takenOver == 1) return@readCommitted IdempotencyClaim.Claimed(token)

            val row = IdempotencyKeys.selectAll().where { rowOf(userId, key) }.single()
            when {
                row[IdempotencyKeys.route] != route || row[IdempotencyKeys.requestHash] != requestHash ->
                    IdempotencyClaim.Mismatch

                row[IdempotencyKeys.statusCode] == IdempotencyKeys.IN_PROGRESS -> IdempotencyClaim.InProgress

                else -> IdempotencyClaim.Replay(
                    StoredResponse(
                        HttpStatusCode.fromValue(row[IdempotencyKeys.statusCode].toInt()),
                        row[IdempotencyKeys.responseBody],
                    ),
                )
            }
        }

    override suspend fun complete(userId: String, key: UUID, token: UUID, response: StoredResponse): Boolean =
        db.readCommitted {
            IdempotencyKeys.update({ runningClaimOf(userId, key, token) }) {
                it[statusCode] = response.status.value.toShort()
                it[responseBody] = response.body
            } == 1
        }

    override suspend fun release(userId: String, key: UUID, token: UUID): Boolean =
        db.readCommitted { IdempotencyKeys.deleteWhere { runningClaimOf(userId, key, token) } == 1 }

    private fun rowOf(userId: String, key: UUID) = (IdempotencyKeys.userId eq userId) and (IdempotencyKeys.key eq key)

    /** The row only while it is still running under OUR claim (not finished, not taken over by someone else). */
    private fun runningClaimOf(userId: String, key: UUID, token: UUID) = rowOf(userId, key) and
        (IdempotencyKeys.claimToken eq token) and (IdempotencyKeys.statusCode eq IdempotencyKeys.IN_PROGRESS)
}
