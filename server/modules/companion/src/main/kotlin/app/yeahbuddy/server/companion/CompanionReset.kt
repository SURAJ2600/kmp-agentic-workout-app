// POST /v1/companion/reset (plan M17 S4): the user starts over with the coach. Name, style, chat, cards, reports and
// the conversation summary are hard-deleted; memories stay unless asked (their link to a deleted message becomes NULL,
// V014), and the workout log always stays. Order matters:
//   account active? -> cancel the user's running turns and wait for their final save -> one transaction under the
//   profile lock and the chat-claim lock: delete, move the nightly mark (and clear memories when asked).
// Cancelling first means no turn writes a reply into the emptied chat; the claim lock means no new message is claimed
// while the delete runs (it waits, then finds no companion: 409 companion_required). Moving the mark under the same
// lock as the nightly job's apply means it can't rebuild memories from the deleted chat (M10 rule 1: a block must
// stick).
// Deliberately NOT behind HealthAiConsent: removing your own data never needs consent (like memory deletes), and a
// user who withdrew consent must still be able to reset. So the account status is checked here instead.
// Logs: counts only, never the uid next to content.
package app.yeahbuddy.server.companion

import app.yeahbuddy.server.companion.turn.TurnRunner
import app.yeahbuddy.server.companion.turn.lockChatClaims
import app.yeahbuddy.server.core.db.readCommitted
import app.yeahbuddy.server.identity.requireActiveAccount
import app.yeahbuddy.server.memory.MemoryStore
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.jdbc.Database
import org.jetbrains.exposed.v1.jdbc.deleteWhere
import org.slf4j.LoggerFactory

class CompanionReset(private val db: Database, private val turns: TurnRunner, private val memories: MemoryStore) {

    /** Resets [uid]'s companion; also clears every memory when [deleteMemory]. Nothing there is fine (idempotent). */
    suspend fun reset(uid: String, deleteMemory: Boolean) {
        db.readCommitted { requireActiveAccount(this, uid) }
        turns.cancelFor(uid)
        var messages = 0
        memories.resetChat(uid, clearMemories = deleteMemory) {
            lockChatClaims(uid)
            Companions.deleteWhere { Companions.userId eq uid }
            ConversationSummaries.deleteWhere { ConversationSummaries.userId eq uid }
            messages = ChatMessages.deleteWhere { ChatMessages.userId eq uid }
        }
        log.info("companion_reset messages={} memoryCleared={}", messages, deleteMemory)
    }

    private companion object {
        val log = LoggerFactory.getLogger(CompanionReset::class.java)
    }
}
