// companion.cards: the plan cards under the coach's replies. The payload is the PlanCardDto our code built from
// validated values; status and workout_id live in columns and win over the payload when read back. Every query is
// scoped to the token's user id, so another user's card id behaves like a missing one (404, plan M10 §5 #1).
// M11 (Q23): a new injury or equipment memory withdraws the user's unstarted cards ([dismissProposed]).
package app.yeahbuddy.server.companion

import app.yeahbuddy.model.companion.CardDto
import app.yeahbuddy.model.companion.CardStatus
import app.yeahbuddy.model.companion.PlanCardDto
import app.yeahbuddy.server.core.db.readCommitted
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.jetbrains.exposed.v1.core.ResultRow
import org.jetbrains.exposed.v1.core.SortOrder
import org.jetbrains.exposed.v1.core.and
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.core.inList
import org.jetbrains.exposed.v1.core.less
import org.jetbrains.exposed.v1.jdbc.Database
import org.jetbrains.exposed.v1.jdbc.insert
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.update
import java.time.Clock
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.UUID
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid
import kotlin.uuid.toJavaUuid

class CardRepository(private val db: Database, private val clock: Clock = Clock.systemUTC()) {

    /** Saves [card] (its id is ignored) under [uid]'s reply [messageId]; returns it with the new id. */
    suspend fun save(uid: String, messageId: UUID, card: PlanCardDto): PlanCardDto = db.readCommitted {
        val saved = card.copy(id = newId().toString(), status = CardStatus.PROPOSED, workoutId = null)
        val now = now()
        Cards.insert {
            it[id] = UUID.fromString(saved.id)
            it[userId] = uid
            it[Cards.messageId] = messageId
            it[type] = CardDto.TYPE_PLAN
            it[payload] = json.encodeToJsonElement(PlanCardDto.serializer(), saved).jsonObject
            it[createdAt] = now
            it[updatedAt] = now
        }
        saved
    }

    /** [uid]'s cards under the replies [messageIds], by reply, oldest first. */
    suspend fun cardsOf(uid: String, messageIds: Collection<UUID>): Map<UUID, List<PlanCardDto>> =
        if (messageIds.isEmpty()) {
            emptyMap()
        } else {
            db.readCommitted {
                Cards.selectAll()
                    .where { (Cards.userId eq uid) and (Cards.messageId inList messageIds) }
                    .orderBy(Cards.createdAt to SortOrder.ASC, Cards.id to SortOrder.ASC)
                    .map { it[Cards.messageId] to it.toPlanCard() }
                    .groupBy({ it.first }) { it.second }
            }
        }

    /**
     * Marks [uid]'s card started with [workoutId]. Same workout again = no change; a different one = [Change.CONFLICT].
     * A dismissed card can still be started (the phone already started it). Locks the row, so two confirms can't race.
     */
    suspend fun confirm(uid: String, cardId: UUID, workoutId: UUID): Change = db.readCommitted {
        val row = lockOwn(uid, cardId) ?: return@readCommitted Change.NOT_FOUND
        when (row[Cards.workoutId]) {
            workoutId -> Change.DONE
            null -> setStatus(cardId, CardStatus.STARTED, workoutId)
            else -> Change.CONFLICT
        }
    }

    /** Dismisses [uid]'s card; a started card can't be dismissed ([Change.CONFLICT]). */
    suspend fun dismiss(uid: String, cardId: UUID): Change = db.readCommitted {
        val row = lockOwn(uid, cardId) ?: return@readCommitted Change.NOT_FOUND
        when (row[Cards.status]) {
            CardStatus.STARTED -> Change.CONFLICT
            CardStatus.DISMISSED -> Change.DONE
            else -> setStatus(cardId, CardStatus.DISMISSED, null)
        }
    }

    /**
     * Inside the CALLER's transaction (MemoryStore's write, so the memory and the withdrawal commit together):
     * dismisses [uid]'s still-proposed cards made before [before]. Started cards stay as they are.
     */
    fun dismissProposed(uid: String, before: OffsetDateTime) {
        Cards.update({
            (Cards.userId eq uid) and (Cards.status eq CardStatus.PROPOSED) and (Cards.createdAt less before)
        }) {
            it[status] = CardStatus.DISMISSED
            it[updatedAt] = before
        }
    }

    private fun lockOwn(uid: String, cardId: UUID): ResultRow? =
        Cards.selectAll().where { (Cards.id eq cardId) and (Cards.userId eq uid) }.forUpdate().singleOrNull()

    private fun setStatus(cardId: UUID, status: String, workoutId: UUID?): Change {
        Cards.update({ Cards.id eq cardId }) {
            it[Cards.status] = status
            it[Cards.workoutId] = workoutId
            it[updatedAt] = now()
        }
        return Change.DONE
    }

    private fun ResultRow.toPlanCard(): PlanCardDto =
        json.decodeFromJsonElement(PlanCardDto.serializer(), this[Cards.payload]).copy(
            id = this[Cards.id].toString(),
            status = this[Cards.status],
            workoutId = this[Cards.workoutId]?.toString(),
        )

    private fun now() = OffsetDateTime.now(clock).withOffsetSameInstant(ZoneOffset.UTC)

    enum class Change { DONE, NOT_FOUND, CONFLICT }

    companion object {
        private val json = Json { ignoreUnknownKeys = true }

        @OptIn(ExperimentalUuidApi::class)
        fun newId(): UUID = Uuid.generateV7().toJavaUuid()
    }
}
