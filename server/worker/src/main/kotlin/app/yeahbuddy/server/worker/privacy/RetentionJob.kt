// Retention clean-up (plan M17 §3c, Q6), as app_worker, oldest data first, in batches so no statement locks or
// deletes more than [batch] rows (one short transaction each):
//   chat messages older than [chatMonths] months  (cards and reports cascade; a memory that came from one keeps its
//                                                  text: source_message_id becomes NULL, V014's ON DELETE SET NULL)
//   export files past expires_at                  (the API already refuses them; this frees the space)
//   idempotency keys older than 24 hours          (V004: nothing replays a key after a day)
// Archived memories (7-day Undo) are purged by M11's nightly Sweep. Logs carry counts only.
package app.yeahbuddy.server.worker.privacy

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jetbrains.exposed.v1.jdbc.Database
import java.time.Clock
import java.time.OffsetDateTime

class RetentionJob(
    private val db: Database,
    private val clock: Clock,
    private val chatMonths: Long,
    private val batch: Int,
) {
    /** Rows deleted per area. */
    data class Result(val chat: Int, val exports: Int, val idempotencyKeys: Int) {
        val total: Int get() = chat + exports + idempotencyKeys
    }

    suspend fun run(): Result = withContext(Dispatchers.IO) {
        val now = OffsetDateTime.now(clock)
        Result(
            chat = deleteInBatches(
                "DELETE FROM companion.chat_messages WHERE id IN " +
                    "(SELECT id FROM companion.chat_messages WHERE created_at < ? ORDER BY created_at LIMIT ?)",
                now.minusMonths(chatMonths),
            ),
            exports = deleteInBatches(
                "DELETE FROM identity.export_files WHERE request_id IN " +
                    "(SELECT request_id FROM identity.export_files WHERE expires_at < ? LIMIT ?)",
                now,
            ),
            idempotencyKeys = deleteInBatches(
                "DELETE FROM ops.idempotency_keys WHERE (user_id, key) IN " +
                    "(SELECT user_id, key FROM ops.idempotency_keys WHERE created_at < ? LIMIT ?)",
                now.minusHours(IDEMPOTENCY_HOURS),
            ),
        )
    }

    /** Runs [sql] (`? = cutoff, ? = batch size`) until a batch deletes fewer than [batch] rows; returns the total. */
    private fun deleteInBatches(sql: String, cutoff: OffsetDateTime): Int {
        var total = 0
        do {
            val deleted = db.once { jdbc.update(sql, cutoff, batch) }
            total += deleted
        } while (deleted == batch)
        return total
    }

    private companion object {
        const val IDEMPOTENCY_HOURS = 24L
    }
}
