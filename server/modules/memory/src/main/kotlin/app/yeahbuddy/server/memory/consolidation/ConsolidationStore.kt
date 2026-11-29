// The nightly job's database side. Everything that touches memory.* goes through MemoryStore's choke point:
//   input  -> MemoryStore.read  (consent checked in the read's transaction)
//   apply  -> MemoryStore.write (profile lock -> consent re-checked -> the whole batch -> mark moved, ONE transaction)
// What may be read (plan §3d, "a block must stick"): only COMPLETE user messages (never assistant text, never a
// blocked or failed message) newer than the mark. The mark is the later of consolidation_state.consolidated_until
// (moved by clear-all and withdrawal) and the current consent grant, so a wipe is never rebuilt from older chat.
// Apply refuses a batch when the mark moved after the read (a clear-all or withdrawal happened meanwhile), skips a
// row whose revision changed or that the user edited, and adds go through saveInTx (fingerprint dedupe + markers).
// Logs: none here (ConsolidationJob logs ids and counts).
package app.yeahbuddy.server.memory.consolidation

import app.yeahbuddy.model.account.ConsentKinds
import app.yeahbuddy.model.companion.MessageRole
import app.yeahbuddy.model.companion.MessageStatus
import app.yeahbuddy.model.memory.MemoryCategory
import app.yeahbuddy.server.core.db.readCommitted
import app.yeahbuddy.server.identity.Consents
import app.yeahbuddy.server.identity.HealthAiConsent
import app.yeahbuddy.server.memory.Actor
import app.yeahbuddy.server.memory.ConsolidationState
import app.yeahbuddy.server.memory.EntityVocabulary
import app.yeahbuddy.server.memory.Fingerprint
import app.yeahbuddy.server.memory.Memories
import app.yeahbuddy.server.memory.MemoryAction
import app.yeahbuddy.server.memory.MemoryRecord
import app.yeahbuddy.server.memory.MemoryRows
import app.yeahbuddy.server.memory.MemoryRules
import app.yeahbuddy.server.memory.MemoryStore
import app.yeahbuddy.server.memory.SaveOutcome
import app.yeahbuddy.server.memory.snapshot
import app.yeahbuddy.server.memory.toRecord
import org.jetbrains.exposed.v1.core.JoinType
import org.jetbrains.exposed.v1.core.SortOrder
import org.jetbrains.exposed.v1.core.Table
import org.jetbrains.exposed.v1.core.and
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.core.greater
import org.jetbrains.exposed.v1.core.isNull
import org.jetbrains.exposed.v1.core.java.javaUUID
import org.jetbrains.exposed.v1.core.less
import org.jetbrains.exposed.v1.core.or
import org.jetbrains.exposed.v1.javatime.timestampWithTimeZone
import org.jetbrains.exposed.v1.jdbc.Database
import org.jetbrains.exposed.v1.jdbc.insertIgnore
import org.jetbrains.exposed.v1.jdbc.select
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.update
import java.time.Clock
import java.time.Duration
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.time.temporal.ChronoUnit

/** Read-only view of companion.chat_messages (the companion module depends on this one, not the other way round). */
internal object UserChat : Table("companion.chat_messages") {
    val id = javaUUID("id")
    val userId = text("user_id")
    val role = text("role")
    val status = text("status")
    val content = text("content")
    val createdAt = timestampWithTimeZone("created_at")
}

sealed interface Applied {
    data class Done(val ops: Int) : Applied

    data object ConsentRequired : Applied

    /** The mark moved after the read (clear-all or withdrawal): the batch was thrown away. */
    data object Stale : Applied
}

class ConsolidationStore(private val db: Database, private val store: MemoryStore, private val clock: Clock) {

    /** Up to [limit] users with a complete user message after their mark and a current consent. */
    suspend fun dueUsers(limit: Int): List<String> = db.readCommitted {
        UserChat.join(ConsolidationState, JoinType.LEFT, UserChat.userId, ConsolidationState.userId)
            .select(UserChat.userId)
            .withDistinct()
            .where {
                (UserChat.role eq MessageRole.USER) and (UserChat.status eq MessageStatus.COMPLETE) and
                    (
                        ConsolidationState.consolidatedUntil.isNull() or
                            (UserChat.createdAt greater ConsolidationState.consolidatedUntil)
                        )
            }
            .orderBy(UserChat.userId)
            .limit(limit)
            .map { it[UserChat.userId] }
            .filter { HealthAiConsent.isCurrent(this, it) }
    }

    /** Holds [uid] for LEASE so two runs never pay for the same user; false = another run holds them. */
    suspend fun claim(uid: String): Boolean = db.readCommitted {
        val now = now()
        ConsolidationState.insertIgnore {
            it[userId] = uid
            it[consolidatedUntil] = NEVER
            it[createdAt] = now
            it[updatedAt] = now
        }
        ConsolidationState.update({
            (ConsolidationState.userId eq uid) and
                (ConsolidationState.leaseUntil.isNull() or (ConsolidationState.leaseUntil less now))
        }) {
            it[leaseUntil] = now.plus(LEASE)
            it[updatedAt] = now
        } == 1
    }

    /** Lets go of [uid] without moving the mark (the messages are read again next night). */
    suspend fun release(uid: String, outcome: String): Unit = db.readCommitted {
        ConsolidationState.update({ ConsolidationState.userId eq uid }) {
            it[leaseUntil] = null
            it[lastOutcome] = outcome
            it[updatedAt] = now()
        }
    }

    /** [uid]'s active memories and the user messages after the mark; null without a current consent. */
    suspend fun input(uid: String): ConsolidationInput? = store.read(uid, null) { now ->
        val stored = storedMark(uid)
        val from = listOfNotNull(stored, consentGrantedAt(uid)).maxOrNull()
        val memories = Memories.selectAll()
            .where {
                (Memories.userId eq uid) and (Memories.status eq Memories.STATUS_ACTIVE) and
                    (Memories.expiresAt.isNull() or (Memories.expiresAt greater now))
            }
            .orderBy(Memories.createdAt to SortOrder.ASC, Memories.id to SortOrder.ASC)
            .map { it.toRecord() }
        ConsolidationInput(memories, messagesAfter(uid, from), stored)
    }

    /** Applies [plan] in one transaction and moves the mark to [ConsolidationInput.readUntil]. */
    suspend fun apply(uid: String, input: ConsolidationInput, plan: List<PlannedOp>, outcome: String): Applied =
        store.write(uid, Applied.ConsentRequired) { now ->
            if (storedMark(uid)?.toInstant() != input.storedMark?.toInstant()) return@write Applied.Stale
            val done = plan.count { applyOne(uid, it, now) }
            ConsolidationState.update({ ConsolidationState.userId eq uid }) {
                input.readUntil?.let { until -> it[consolidatedUntil] = until }
                it[leaseUntil] = null
                it[lastOutcome] = outcome
                it[updatedAt] = now
            }
            Applied.Done(done)
        }

    // ---- inside the apply transaction ----

    private fun applyOne(uid: String, op: PlannedOp, now: OffsetDateTime): Boolean = when (op) {
        is PlannedOp.Add ->
            store.saveInTx(uid, op.draft, Actor.CONSOLIDATION, op.cited.id, op.cited.at, now) is SaveOutcome.Saved

        is PlannedOp.Update -> unchanged(uid, op.target)?.let { rewrite(uid, it, op.text, now) } ?: false

        is PlannedOp.Deactivate -> unchanged(uid, op.target)?.let {
            archive(uid, it, MemoryAction.FORGOTTEN, Actor.CONSOLIDATION, now)
            true
        } ?: false

        is PlannedOp.Merge -> {
            val rows = (listOf(op.keep) + op.drop).mapNotNull { unchanged(uid, it) }
            val allUnchanged = rows.size == op.drop.size + 1
            if (allUnchanged) {
                rewrite(uid, rows.first(), op.text, now)
                rows.drop(1).forEach { archive(uid, it, MemoryAction.MERGED, Actor.CONSOLIDATION, now) }
            }
            allUnchanged
        }
    }

    /** [seen] as it is now, if it is still active, at the revision we read, and not edited by the user. */
    private fun unchanged(uid: String, seen: MemoryRecord): MemoryRecord? = Memories.selectAll()
        .where { (Memories.userId eq uid) and (Memories.id eq seen.id) }
        .singleOrNull()
        ?.toRecord()
        ?.takeIf {
            it.status == Memories.STATUS_ACTIVE && it.revision == seen.revision && it.userEditedAt == null
        }

    /** New wording. An injury keeps its body areas whatever the new words say (the plan check reads them). */
    private fun rewrite(uid: String, current: MemoryRecord, text: String, now: OffsetDateTime): Boolean {
        if (text == current.text) return false
        val fromText = EntityVocabulary.fromText(text)
        val entities = if (current.category == MemoryCategory.INJURY) {
            MemoryRules.capEntities(current.entities + fromText)
        } else {
            fromText
        }
        Memories.update({ (Memories.userId eq uid) and (Memories.id eq current.id) }) {
            it[Memories.text] = text
            it[Memories.entities] = entities
            it[fingerprint] = Fingerprint.of(uid, text)
            it[revision] = current.revision + 1
            it[updatedAt] = now
        }
        MemoryRows.event(uid, current.id, MemoryAction.UPDATED, Actor.CONSOLIDATION, now, before = current.snapshot())
        return true
    }

    private fun storedMark(uid: String): OffsetDateTime? =
        ConsolidationState.select(ConsolidationState.consolidatedUntil)
            .where { ConsolidationState.userId eq uid }
            .singleOrNull()
            ?.get(ConsolidationState.consolidatedUntil)

    /** When the current health_ai consent was given (the caller already checked it is current). */
    private fun consentGrantedAt(uid: String): OffsetDateTime? = Consents.select(Consents.createdAt)
        .where { (Consents.userId eq uid) and (Consents.kind eq ConsentKinds.HEALTH_AI) }
        .orderBy(Consents.createdAt to SortOrder.DESC, Consents.id to SortOrder.DESC)
        .limit(1)
        .singleOrNull()
        ?.get(Consents.createdAt)

    /** Complete user messages after [from], oldest first, within MESSAGES_MAX and MESSAGE_CHARS_MAX. */
    private fun messagesAfter(uid: String, from: OffsetDateTime?): List<UserMessage> {
        val mine = (UserChat.userId eq uid) and (UserChat.role eq MessageRole.USER) and
            (UserChat.status eq MessageStatus.COMPLETE)
        var chars = 0
        return UserChat.select(UserChat.id, UserChat.content, UserChat.createdAt)
            .where(if (from == null) mine else mine and (UserChat.createdAt greater from))
            .orderBy(UserChat.createdAt to SortOrder.ASC, UserChat.id to SortOrder.ASC)
            .limit(ConsolidationPrompt.MESSAGES_MAX)
            .map { UserMessage(it[UserChat.id], it[UserChat.content], it[UserChat.createdAt]) }
            .takeWhile { message ->
                val first = chars == 0
                chars += message.text.length
                first || chars <= ConsolidationPrompt.MESSAGE_CHARS_MAX
            }
    }

    private fun now(): OffsetDateTime =
        OffsetDateTime.now(clock).withOffsetSameInstant(ZoneOffset.UTC).truncatedTo(ChronoUnit.MICROS)

    companion object {
        /** A run's hold on one user: longer than one gateway call (100 s) plus the apply. */
        val LEASE: Duration = Duration.ofMinutes(5)

        /** The mark of a user the job has never read ("from the start", still limited by the consent grant). */
        val NEVER: OffsetDateTime = OffsetDateTime.of(1970, 1, 1, 0, 0, 0, 0, ZoneOffset.UTC)
    }
}

/** Archives [current] (hidden at once; Sweep purges it after UNDO_DAYS) with one history row. */
internal fun archive(uid: String, current: MemoryRecord, action: String, actor: Actor, now: OffsetDateTime) {
    Memories.update({ (Memories.userId eq uid) and (Memories.id eq current.id) }) {
        it[status] = Memories.STATUS_ARCHIVED
        it[archivedAt] = now
        it[revision] = current.revision + 1
        it[updatedAt] = now
    }
    MemoryRows.event(uid, current.id, action, actor, now, before = current.snapshot())
}
