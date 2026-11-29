package app.yeahbuddy.server.memory

import app.yeahbuddy.model.companion.MemoryCardAction
import app.yeahbuddy.model.companion.MemoryCardDto
import app.yeahbuddy.model.memory.MemoryLimits
import org.jetbrains.exposed.v1.core.JoinType
import org.jetbrains.exposed.v1.core.SortOrder
import org.jetbrains.exposed.v1.core.and
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.core.inList
import org.jetbrains.exposed.v1.jdbc.selectAll
import java.time.OffsetDateTime
import java.util.UUID

// Chat memory cards are built from memory_events (never from the live stream), so replay, history and retries show the
// server's truth. A read-only query, kept out of MemoryStore so that class stays the writer.

/** The coach's changes the chat shows as cards, as the card's action. */
private val CARD_ACTIONS = mapOf(
    MemoryAction.CREATED to MemoryCardAction.SAVED,
    MemoryAction.UPDATED to MemoryCardAction.UPDATED,
    MemoryAction.FORGOTTEN to MemoryCardAction.FORGOTTEN,
)

/**
 * The chat cards of the coach's changes made while answering [uid]'s messages [userMessageIds] (companion events
 * whose source is that message), by message, oldest first (docs/plans/M11-interfaces.md §2). A memory deleted since
 * gives no card (its events went with it). canUndo = the change is still the memory's latest, at most UNDO_DAYS
 * old and not undone. No current consent = no cards (their text is health data).
 */
suspend fun MemoryStore.cardsFor(uid: String, userMessageIds: Collection<UUID>): Map<UUID, List<MemoryCardDto>> =
    if (userMessageIds.isEmpty()) {
        emptyMap()
    } else {
        read(uid, emptyMap()) { now -> cards(uid, userMessageIds, now) }
    }

private fun cards(uid: String, userMessageIds: Collection<UUID>, now: OffsetDateTime): Map<UUID, List<MemoryCardDto>> {
    val changes = MemoryEvents.join(Memories, JoinType.INNER, MemoryEvents.memoryId, Memories.id)
        .selectAll()
        .where {
            (MemoryEvents.userId eq uid) and (Memories.userId eq uid) and
                (MemoryEvents.actor eq Actor.COMPANION.wire) and
                (MemoryEvents.sourceMessageId inList userMessageIds) and
                (MemoryEvents.action inList CARD_ACTIONS.keys)
        }
        .orderBy(MemoryEvents.createdAt to SortOrder.ASC, MemoryEvents.id to SortOrder.ASC)
        .toList()
    if (changes.isEmpty()) return emptyMap()
    // Every change of those memories, to see which card is still the latest and which were undone.
    val history = MemoryEvents.selectAll()
        .where {
            (MemoryEvents.userId eq uid) and
                (MemoryEvents.memoryId inList changes.map { it[MemoryEvents.memoryId] })
        }
        .orderBy(MemoryEvents.createdAt to SortOrder.DESC, MemoryEvents.id to SortOrder.DESC)
        .toList()
    val latest = history.distinctBy { it[MemoryEvents.memoryId] }.map { it[MemoryEvents.id] }.toSet()
    val undone = history.mapNotNull { it[MemoryEvents.undoes] }.toSet()
    val undoFrom = now.minusDays(MemoryLimits.UNDO_DAYS.toLong())
    return changes.groupBy({ checkNotNull(it[MemoryEvents.sourceMessageId]) }) { row ->
        val id = row[MemoryEvents.id]
        MemoryCardDto(
            id = id.toString(),
            memoryId = row[MemoryEvents.memoryId].toString(),
            action = CARD_ACTIONS.getValue(row[MemoryEvents.action]),
            text = row[Memories.text],
            category = row[Memories.category],
            undone = id in undone,
            canUndo = id in latest && id !in undone && !row[MemoryEvents.createdAt].isBefore(undoFrom),
        )
    }
}
