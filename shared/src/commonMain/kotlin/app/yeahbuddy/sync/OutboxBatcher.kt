// Turns outbox entries into push batches. Thirty edits to one set become ONE change (the row as it is now, under the
// newest change id), parents go before children (SyncEntity.level), and a batch stays under the server's limits with
// room to spare: at most 500 changes and about 256 KB (the server allows 1 MB). If the server still answers 413, the
// engine asks [OutboxBatcher.halve] for a smaller batch. A coalesced change remembers every outbox id it stands for,
// so after the push exactly those are deleted; an edit made while the push was in flight has a new id and stays for
// the next run.
package app.yeahbuddy.sync

import app.yeahbuddy.db.Outbox
import app.yeahbuddy.model.sync.SyncChange
import app.yeahbuddy.model.sync.SyncEntity
import kotlinx.serialization.json.Json

/** One row waiting to be pushed: [changeId] is its newest outbox entry, [outboxIds] all of its entries. */
internal data class PendingRow(
    val entity: SyncEntity,
    val rowId: String,
    val changeId: String,
    val outboxIds: List<String>,
)

internal class OutboxBatcher(private val maxChanges: Int = MAX_CHANGES, private val maxBytes: Int = MAX_BYTES) {
    /**
     * One [PendingRow] per (table, row) in [entries] (oldest first, as the outbox query returns them), parents first;
     * rows on the same level keep the order of their oldest entry.
     */
    fun coalesce(entries: List<Outbox>): List<PendingRow> = entries
        .groupBy { it.table_name to it.row_id } // keeps first-appearance order, and entry order inside a group
        .mapNotNull { (key, group) ->
            val entity = SyncEntity.fromLocalTable(key.first) ?: return@mapNotNull null
            PendingRow(entity, key.second, changeId = group.last().change_id, outboxIds = group.map { it.change_id })
        }
        .sortedBy { it.entity.level } // stable

    /**
     * How many of [changes] (from the front) the next batch takes: at most [limit] (and [maxChanges]) changes and
     * [maxBytes] of JSON, but always at least one so a large row still goes out.
     */
    fun nextBatchSize(changes: List<SyncChange>, limit: Int = maxChanges): Int {
        var bytes = 0
        return changes.asSequence().take(minOf(limit, maxChanges)).takeWhile { change ->
            val size = Json.encodeToString(SyncChange.serializer(), change).encodeToByteArray().size + 1
            (bytes == 0 || bytes + size <= maxBytes).also { fits -> if (fits) bytes += size }
        }.count()
    }

    /** The batch size to try after a 413 for a batch of [sent] changes; 0 when even one change was too big. */
    fun halve(sent: Int): Int = sent / 2

    companion object {
        const val MAX_CHANGES = 500
        const val MAX_BYTES = 256 * 1024
    }
}
