// The memory chips under the coach's replies (docs/plans/M11-interfaces.md §2), ALWAYS built from the memory events in
// the database, never from what a turn streamed: the live stream, a replay, the history page and GET one message all
// call [forReplies], so they show the same chips. A retried turn that found its fact already saved shows the one chip
// of the first try; an undone save (hard-deleted) or a merged-away memory shows none (plan M11 §4 row 5).
package app.yeahbuddy.server.companion

import app.yeahbuddy.model.companion.MemoryCardDto
import app.yeahbuddy.server.memory.MemoryStore
import app.yeahbuddy.server.memory.cardsFor
import java.util.UUID

class MemoryCards(private val store: MemoryStore) {

    /** [uid]'s memory cards by reply id, for [replyTo] = reply id -> the user message it answers. */
    suspend fun forReplies(uid: String, replyTo: Map<UUID, UUID>): Map<UUID, List<MemoryCardDto>> {
        val byMessage = store.cardsFor(uid, replyTo.values.toSet())
        return replyTo.mapValues { (_, messageId) -> byMessage[messageId].orEmpty() }.filterValues { it.isNotEmpty() }
    }
}
