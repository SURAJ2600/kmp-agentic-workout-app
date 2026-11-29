// M11 memory chips in the chat ("Saved: Left knee injured" · Undo), split out of CompanionChatStore. A chip is built
// from the server's memory card (stream, poll or history), so a reopened chat shows the server's own undone/canUndo
// (Q9). Undo runs in the app scope (an undo sent just before the chat closed still reaches the server); the server's
// answer wins: done → "Undone", 404 / 409 undo_stale → "This memory changed since…" and no more Undo.
package app.yeahbuddy.companion

import app.yeahbuddy.memory.MemoryErrorCode
import app.yeahbuddy.memory.MemoryRepository
import app.yeahbuddy.memory.MemoryText
import app.yeahbuddy.memory.writeNow
import app.yeahbuddy.model.companion.MemoryCardAction
import app.yeahbuddy.model.companion.MemoryCardDto
import app.yeahbuddy.model.memory.MemoryCategory
import app.yeahbuddy.model.memory.MemoryUndoResponse
import app.yeahbuddy.network.ApiResult
import app.yeahbuddy.network.apiCode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

internal class MemoryChips(
    /** Null = this build can't undo (no Undo button). */
    private val repo: MemoryRepository?,
    private val appScope: CoroutineScope,
    private val scope: CoroutineScope,
    /** Changes the chat's list. */
    private val edit: ((List<ChatItem>) -> List<ChatItem>) -> Unit,
    /** Tells the user why an undo didn't happen. */
    private val notice: suspend (String) -> Unit,
) {
    fun chip(card: MemoryCardDto) = ChatItem.Memory(
        MemoryChipUi(
            cardId = card.id,
            memoryId = card.memoryId,
            text = when (card.action) {
                MemoryCardAction.SAVED -> MemoryText.chipSaved(card.text)
                MemoryCardAction.UPDATED -> MemoryText.chipUpdated(card.text)
                MemoryCardAction.FORGOTTEN -> MemoryText.chipForgot(card.text)
                else -> card.text // an action a newer server added: the fact as-is
            },
            a11yText = MemoryText.chipA11y(card.text),
            state = if (card.undone) ChipState.UNDONE else ChipState.IDLE,
            canUndo = card.canUndo && !card.undone && repo != null,
        ),
    )

    /**
     * [messages] with [card]'s chip at the end (once). A saved or changed injury or gear first withdraws the plan cards
     * still waiting to start (Q23): the server dismissed them, since they were checked against the old facts.
     */
    fun add(messages: List<ChatItem>, card: MemoryCardDto): List<ChatItem> {
        if (messages.any { it is ChatItem.Memory && it.chip.cardId == card.id }) return messages
        val withdraws = card.category in PLAN_FACTS && card.action != MemoryCardAction.FORGOTTEN && !card.undone
        return messages.filterNot { withdraws && it is ChatItem.Plan && it.card.status == PlanCardStatus.PROPOSED } +
            chip(card)
    }

    fun undo(cardId: String, messages: List<ChatItem>) {
        val chip = messages.filterIsInstance<ChatItem.Memory>().firstOrNull { it.chip.cardId == cardId }?.chip
        val memory = repo
        if (chip?.showUndo != true || memory == null) return // a double tap, or not undoable
        set(cardId) { it.copy(state = ChipState.UNDOING) }
        val sent = appScope.writeNow { memory.undo(chip.memoryId, chip.cardId) }
        scope.launch { done(cardId, sent.await()) }
    }

    private suspend fun done(cardId: String, result: ApiResult<MemoryUndoResponse>) {
        val code = result.apiCode()
        when {
            result is ApiResult.Ok -> set(cardId) { it.copy(state = ChipState.UNDONE) }

            // Gone (merged by the nightly tidy-up, deleted) or changed since: the server keeps it as it is now.
            code == MemoryErrorCode.NOT_FOUND || code == MemoryErrorCode.UNDO_STALE -> {
                set(cardId) { it.copy(state = ChipState.IDLE, canUndo = false) }
                notice(MemoryText.UNDO_STALE)
            }

            else -> {
                set(cardId) { it.copy(state = ChipState.IDLE) }
                notice(MemoryText.UNDO_FAILED)
            }
        }
    }

    private fun set(cardId: String, change: (MemoryChipUi) -> MemoryChipUi) = edit { items ->
        items.map { if (it is ChatItem.Memory && it.chip.cardId == cardId) it.copy(chip = change(it.chip)) else it }
    }

    private companion object {
        /** The facts a plan is checked against. */
        val PLAN_FACTS = setOf(MemoryCategory.INJURY, MemoryCategory.EQUIPMENT)
    }
}
