// Test double for IdempotencyStore: same answers as the Postgres store (claim tokens included), minus the 24-hour
// expiry and the lease takeover.
package app.yeahbuddy.server.core.http

import java.util.UUID

class InMemoryIdempotencyStore : IdempotencyStore {
    private data class Row(val route: String, val hash: String, val token: UUID, val response: StoredResponse?)

    private val rows = mutableMapOf<Pair<String, UUID>, Row>()
    private val lock = Any()

    override suspend fun claim(userId: String, key: UUID, route: String, requestHash: String): IdempotencyClaim {
        synchronized(lock) {
            val row = rows[userId to key]
            return when {
                row == null -> IdempotencyClaim.Claimed(UUID.randomUUID()).also {
                    rows[userId to key] = Row(route, requestHash, it.token, null)
                }

                row.route != route || row.hash != requestHash -> IdempotencyClaim.Mismatch

                row.response == null -> IdempotencyClaim.InProgress

                else -> IdempotencyClaim.Replay(row.response)
            }
        }
    }

    override suspend fun complete(userId: String, key: UUID, token: UUID, response: StoredResponse): Boolean =
        synchronized(lock) {
            val row = runningClaim(userId, key, token) ?: return false
            rows[userId to key] = row.copy(response = response)
            true
        }

    override suspend fun release(userId: String, key: UUID, token: UUID): Boolean = synchronized(lock) {
        runningClaim(userId, key, token)?.let { rows.remove(userId to key) } != null
    }

    private fun runningClaim(userId: String, key: UUID, token: UUID) =
        rows[userId to key]?.takeIf { it.token == token && it.response == null }
}
