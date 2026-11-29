// The 30-day hard delete (plan M17 §3b): every deletion request that is due, one at a time, EXTERNAL FIRST, all in ONE
// transaction as app_privacy:
//   claim the request (queued, due, account `deleting`; FOR UPDATE SKIP LOCKED: two workers never take the same one)
//   -> every AccountEraser (Firebase now). One fails? request stays `queued` with error `eraser_failed`, NOTHING in
//      our database is deleted, and the next run tries again.
//   -> AccountRows.erase: anonymise ai_calls, delete idempotency keys, delete the user (cascades the rest, this
//      request included), one audit row `user.deleted`.
// Running it twice is harmless: the second run finds nothing to claim. If the database step fails, the transaction
// rolls back and tomorrow's run retries (the erasers accept "already gone"). Logs carry request and user ids only.
package app.yeahbuddy.server.worker.privacy

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jetbrains.exposed.v1.jdbc.Database
import org.jetbrains.exposed.v1.jdbc.JdbcTransaction
import org.slf4j.LoggerFactory
import java.time.Clock
import java.time.OffsetDateTime
import java.util.UUID

class HardDeleteJob(
    private val db: Database,
    private val erasers: List<AccountEraser>,
    private val accounts: AccountRows,
    private val clock: Clock,
    private val maxPerRun: Int,
) {
    private val log = LoggerFactory.getLogger(HardDeleteJob::class.java)

    /** Erases every due account; [JobRunResponse.failed] counts requests left queued for the next run. */
    suspend fun runDue(): JobRunResponse = withContext(Dispatchers.IO) {
        val tried = mutableListOf<UUID>() // a request that failed this run is not claimed again until the next one
        var processed = 0
        while (tried.size < maxPerRun) {
            val request = claimAndErase(tried) ?: break
            tried += request.id
            if (request.erased) processed++
        }
        JobRunResponse(processed, tried.size - processed)
    }

    private fun claimAndErase(tried: List<UUID>): Outcome? {
        var claimed: Outcome? = null
        return try {
            db.once {
                claim(tried)?.let { (id, uid) ->
                    claimed = Outcome(id, uid, erased = false)
                    Outcome(id, uid, erased = eraseExternalThenOurs(id, uid))
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (
            @Suppress("TooGenericExceptionCaught") e: Exception, // rolled back: retried on the next run
        ) {
            val request = claimed ?: throw e
            log.error(
                "privacy_hard_delete request={} user={} outcome=db_failed error={}",
                request.id,
                request.uid,
                e::class.simpleName,
            )
            request
        }
    }

    private fun JdbcTransaction.claim(tried: List<UUID>): Pair<UUID, String>? = jdbc.query(
        "SELECT r.id, r.user_id FROM identity.data_requests r JOIN identity.users u ON u.id = r.user_id " +
            "WHERE r.kind = 'deletion' AND r.status = 'queued' AND r.due_at <= ? AND u.status = 'deleting' " +
            "AND NOT (r.id = ANY (?)) ORDER BY r.due_at, r.id LIMIT 1 FOR UPDATE OF r SKIP LOCKED",
        OffsetDateTime.now(clock),
        jdbc.createArrayOf("uuid", tried.toTypedArray()),
    ) { it.getObject("id", UUID::class.java) to it.getString("user_id") }.singleOrNull()

    private fun JdbcTransaction.eraseExternalThenOurs(requestId: UUID, uid: String): Boolean {
        val failure = erasers.firstNotNullOfOrNull { eraser ->
            runCatching { eraser.erase(uid) }.exceptionOrNull()?.let { eraser.name to it }
        }
        if (failure != null) {
            jdbc.update(
                "UPDATE identity.data_requests SET status = 'queued', error = ? WHERE id = ?",
                ERASER_FAILED,
                requestId,
            )
            log.warn(
                "privacy_hard_delete request={} user={} outcome=eraser_failed eraser={} error={}",
                requestId,
                uid,
                failure.first,
                failure.second::class.simpleName,
            )
            return false
        }
        val erased = accounts.erase(jdbc, uid, UserCondition("status = 'deleting'"), AccountRows.USER_DELETED)
        log.info(
            "privacy_hard_delete request={} user={} outcome={}",
            requestId,
            uid,
            if (erased) "deleted" else "skipped",
        )
        return erased
    }

    private data class Outcome(val id: UUID, val uid: String, val erased: Boolean)

    companion object {
        /** data_requests.error while an outside system (Firebase) could not be erased; the request stays queued. */
        const val ERASER_FAILED = "eraser_failed"
    }
}
