// The ONE door to memory.* (plan M11 §4 row 3, "one consent choke point"). The coach's prompt and tools, the plan
// check, /v1/memories and the nightly job all come through here, so the health_ai consent is checked in exactly two
// places: [read] (inside the read's transaction) and [write] (lock the profile row -> check -> write, the M04 rule,
// so a withdrawal can never slip between the check and the write). Deletes need no consent: you may always remove
// your own data. Every query filters by the caller's uid (someone else's id is simply not found).
// A user's delete leaves a text-free marker (memory.forgotten) in the same transaction, so a retried chat turn or the
// nightly job can't bring the memory back (plan §4 row 1).
// Saving or changing an injury or equipment memory calls [MemoryStore]'s onSafetyFact hook inside the same
// transaction (the companion withdraws the user's unstarted plan cards there, Q23).
// Logs: none here. Callers log ids and counts only, never text, and never a category next to a uid.
package app.yeahbuddy.server.memory

import app.yeahbuddy.model.memory.MemoryCategory
import app.yeahbuddy.model.memory.MemoryLimits
import app.yeahbuddy.model.memory.MemorySource
import app.yeahbuddy.server.core.db.readCommitted
import app.yeahbuddy.server.identity.HealthAiConsent
import app.yeahbuddy.server.identity.HealthDataLock
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import org.jetbrains.exposed.v1.core.ResultRow
import org.jetbrains.exposed.v1.core.SortOrder
import org.jetbrains.exposed.v1.core.and
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.core.greater
import org.jetbrains.exposed.v1.core.inList
import org.jetbrains.exposed.v1.core.isNull
import org.jetbrains.exposed.v1.core.or
import org.jetbrains.exposed.v1.jdbc.Database
import org.jetbrains.exposed.v1.jdbc.JdbcTransaction
import org.jetbrains.exposed.v1.jdbc.batchInsert
import org.jetbrains.exposed.v1.jdbc.deleteWhere
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.update
import org.jetbrains.exposed.v1.jdbc.upsert
import java.time.Clock
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.time.temporal.ChronoUnit
import java.util.UUID
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid
import kotlin.uuid.toJavaUuid

/** One memory row as the module's callers see it. */
data class MemoryRecord(
    val id: UUID,
    val category: String,
    val text: String,
    val entities: List<String>,
    val severity: String?,
    val source: String,
    val sourceMessageId: UUID?,
    val status: String,
    val expiresAt: OffsetDateTime?,
    val revision: Int,
    val userEditedAt: OffsetDateTime?,
    val createdAt: OffsetDateTime,
    val updatedAt: OffsetDateTime,
)

/** A new fact. [entities] go through EntityVocabulary (unknown ones dropped) and are joined with the text's own. */
data class MemoryDraft(
    val category: String,
    val text: String,
    val entities: List<String> = emptyList(),
    val severity: String? = null,
    val expiresInDays: Int? = null,
    val source: String = MemorySource.CHAT,
)

/** What to change; null = keep. A new [text] re-computes the entities from it. */
data class MemoryChange(
    val text: String? = null,
    val category: String? = null,
    val severity: String? = null,
    val expiresInDays: Int? = null,
)

sealed interface MemoryRead {
    /** Active, unexpired memories, newest first. */
    data class Ok(val memories: List<MemoryRecord>) : MemoryRead

    data object ConsentRequired : MemoryRead
}

sealed interface SaveOutcome {
    data class Saved(val memory: MemoryRecord, val eventId: UUID) : SaveOutcome

    /** The same words are already an active memory (e.g. a retried turn): nothing written. */
    data class AlreadySaved(val memory: MemoryRecord) : SaveOutcome

    /** The user removed this (marker newer than the message it came from): don't save it again. */
    data object Blocked : SaveOutcome

    /** MemoryLimits.ACTIVE_MAX active memories already (Q17). */
    data object LimitReached : SaveOutcome

    data object ConsentRequired : SaveOutcome

    /** [field] isn't allowed (empty text, unknown category, expiry out of range). Never echoes the value. */
    data class Invalid(val field: String) : SaveOutcome
}

sealed interface UpdateOutcome {
    data class Updated(val memory: MemoryRecord, val eventId: UUID) : UpdateOutcome

    data class Unchanged(val memory: MemoryRecord) : UpdateOutcome

    /** No active memory with that id for this user. */
    data object NotFound : UpdateOutcome

    /** [current]'s revision isn't the one the caller saw. */
    data class Conflict(val current: MemoryRecord) : UpdateOutcome

    data object ConsentRequired : UpdateOutcome

    data class Invalid(val field: String) : UpdateOutcome
}

sealed interface UndoOutcome {
    /** Done, now or by an earlier call; [memory] is the memory as it is now (null: the undo removed it). */
    data class Undone(val memory: MemoryRecord?) : UndoOutcome

    /** No such memory for this user, or [eventId] isn't one of its changes. */
    data object NotFound : UndoOutcome

    /** The change is no longer the memory's latest, is older than UNDO_DAYS, or can't be undone. */
    data object Stale : UndoOutcome

    data object ConsentRequired : UndoOutcome
}

/**
 * [onSafetyFact] runs inside the transaction that saves or changes an injury or equipment memory, with that write's
 * time (Q23: the companion withdraws [uid]'s plan cards proposed before it). It must only use that transaction.
 */
// One door for every memory.* read/write (the consent choke point, plan §4 row 3): splitting it would spread the
// consent and lock rules over several classes, so the function count is allowed to pass detekt's limit here.
@Suppress("TooManyFunctions")
class MemoryStore(
    private val db: Database,
    private val clock: Clock = Clock.systemUTC(),
    private val onSafetyFact: (uid: String, at: OffsetDateTime) -> Unit = { _, _ -> },
) {
    private companion object {
        /** Changes the user can undo from a chat card (Q9); the nightly job's own changes are not undone here. */
        val UNDOABLE = setOf(MemoryAction.CREATED, MemoryAction.UPDATED, MemoryAction.FORGOTTEN)

        /** Categories the plan check reads: a change makes older plan cards out of date. */
        val SAFETY_FACTS = setOf(MemoryCategory.INJURY, MemoryCategory.EQUIPMENT)
    }

    /** [uid]'s active, unexpired memories, newest first; ConsentRequired without a current health_ai consent. */
    suspend fun active(uid: String): MemoryRead = read(uid, MemoryRead.ConsentRequired) { now ->
        MemoryRead.Ok(
            Memories.selectAll()
                .where {
                    (Memories.userId eq uid) and (Memories.status eq Memories.STATUS_ACTIVE) and
                        (Memories.expiresAt.isNull() or (Memories.expiresAt greater now))
                }
                .orderBy(Memories.createdAt to SortOrder.DESC, Memories.id to SortOrder.DESC)
                .map { it.toRecord() },
        )
    }

    /**
     * Saves [draft] for [uid]. Same words already active -> AlreadySaved; a marker (same fingerprint, or same topic
     * when there are entities) newer than [sourceMessageAt] (when the user message [sourceMessageId] was sent) ->
     * Blocked (a message sent after the delete may save again, Q11; no message = any marker blocks); ACTIVE_MAX
     * reached -> LimitReached.
     */
    suspend fun save(
        uid: String,
        draft: MemoryDraft,
        actor: Actor,
        sourceMessageId: UUID?,
        sourceMessageAt: OffsetDateTime?,
    ): SaveOutcome {
        MemoryRules.invalidField(draft.text, draft.category, draft.expiresInDays)?.let {
            return SaveOutcome.Invalid(it)
        }
        return write(uid, SaveOutcome.ConsentRequired) { now ->
            saveInTx(uid, draft, actor, sourceMessageId, sourceMessageAt, now)
        }
    }

    /**
     * [save]'s write, inside the caller's [write] transaction (the nightly job applies a whole batch in one).
     * [draft] must already pass MemoryRules.invalidField.
     */
    internal fun saveInTx(
        uid: String,
        draft: MemoryDraft,
        actor: Actor,
        sourceMessageId: UUID?,
        sourceMessageAt: OffsetDateTime?,
        now: OffsetDateTime = now(),
    ): SaveOutcome {
        val text = checkNotNull(MemoryRules.cleanText(draft.text))
        val entities = MemoryRules.capEntities(
            draft.entities.mapNotNull(EntityVocabulary::normalise) + EntityVocabulary.fromText(text),
        )
        val fingerprint = Fingerprint.of(uid, text)
        val topic = Fingerprint.topic(draft.category, entities).takeIf { entities.isNotEmpty() }
        val existing = activeWithFingerprint(uid, fingerprint)

        return when {
            existing != null -> SaveOutcome.AlreadySaved(existing)

            isBlocked(uid, fingerprint, topic, sourceMessageAt) -> SaveOutcome.Blocked

            activeCount(uid) >= MemoryLimits.ACTIVE_MAX -> SaveOutcome.LimitReached

            else -> {
                val memory = MemoryRecord(
                    id = MemoryRows.newId(),
                    category = draft.category,
                    text = text,
                    entities = entities,
                    severity = MemoryRules.severityFor(draft.category, draft.severity),
                    source = draft.source,
                    sourceMessageId = sourceMessageId,
                    status = Memories.STATUS_ACTIVE,
                    expiresAt = draft.expiresInDays?.let { now.plusDays(it.toLong()) },
                    revision = 1,
                    userEditedAt = null,
                    createdAt = now,
                    updatedAt = now,
                )
                MemoryRows.insert(uid, listOf(memory))
                safetyFactChanged(uid, now, memory.category)
                val eventId = MemoryRows.event(uid, memory.id, MemoryAction.CREATED, actor, now, sourceMessageId)
                SaveOutcome.Saved(memory, eventId)
            }
        }
    }

    /**
     * Changes [uid]'s active memory [id]. [expectedRevision] (the revision the caller saw; null = don't check) guards
     * against a stale edit. [Actor.USER] marks it user-edited (the nightly job then leaves it alone). [sourceMessageId]
     * = the user message the coach was answering (its chat card hangs there).
     */
    suspend fun update(
        uid: String,
        id: UUID,
        change: MemoryChange,
        actor: Actor,
        expectedRevision: Int?,
        sourceMessageId: UUID? = null,
    ): UpdateOutcome {
        MemoryRules.invalidField(change.text, change.category, change.expiresInDays)?.let {
            return UpdateOutcome.Invalid(it)
        }
        val text = change.text?.let(MemoryRules::cleanText)

        return write(uid, UpdateOutcome.ConsentRequired) { now ->
            val current = activeRow(uid, id) ?: return@write UpdateOutcome.NotFound
            if (expectedRevision != null && expectedRevision != current.revision) {
                return@write UpdateOutcome.Conflict(current)
            }
            val category = change.category ?: current.category
            val next = current.copy(
                category = category,
                text = text ?: current.text,
                entities = text?.takeIf { it != current.text }?.let(EntityVocabulary::fromText) ?: current.entities,
                severity = MemoryRules.severityFor(category, change.severity ?: current.severity),
                expiresAt = change.expiresInDays?.let { now.plusDays(it.toLong()) } ?: current.expiresAt,
            )
            if (next == current) return@write UpdateOutcome.Unchanged(current)

            val updated = next.copy(
                revision = current.revision + 1,
                userEditedAt = if (actor == Actor.USER) now else current.userEditedAt,
                updatedAt = now,
            )
            MemoryRows.rewrite(uid, updated)
            safetyFactChanged(uid, now, current.category, category)
            val eventId = MemoryRows.event(
                uid = uid,
                memoryId = id,
                action = MemoryAction.UPDATED,
                actor = actor,
                now = now,
                sourceMessageId = sourceMessageId,
                before = current.snapshot(),
            )
            UpdateOutcome.Updated(updated, eventId)
        }
    }

    /** Archives [uid]'s active memory [id] (hidden at once, kept UNDO_DAYS for Undo, then purged by the night job). */
    suspend fun forget(uid: String, id: UUID, actor: Actor, sourceMessageId: UUID?): UpdateOutcome =
        write(uid, UpdateOutcome.ConsentRequired) { now ->
            val current = activeRow(uid, id) ?: return@write UpdateOutcome.NotFound
            val archived = current.copy(
                status = Memories.STATUS_ARCHIVED,
                revision = current.revision + 1,
                updatedAt = now,
            )
            Memories.update({ (Memories.userId eq uid) and (Memories.id eq id) }) {
                it[status] = archived.status
                it[archivedAt] = now
                it[revision] = archived.revision
                it[updatedAt] = now
            }
            val eventId = MemoryRows.event(
                uid = uid,
                memoryId = id,
                action = MemoryAction.FORGOTTEN,
                actor = actor,
                now = now,
                sourceMessageId = sourceMessageId,
                before = current.snapshot(),
            )
            UpdateOutcome.Updated(archived, eventId)
        }

    /** Hard-deletes [uid]'s memory [id] (and its history) and leaves a marker. No consent needed. False = not found. */
    suspend fun delete(uid: String, id: UUID): Boolean = locked(uid) { now ->
        val current = row(uid, id) ?: return@locked false
        MemoryRows.markers(uid, listOf(current), Forgotten.REASON_DELETED, now)
        Memories.deleteWhere { (Memories.userId eq uid) and (Memories.id eq id) } == 1
    }

    /** Hard-deletes all of [uid]'s memories (a marker each) and moves the nightly mark to now. No consent needed. */
    suspend fun deleteAll(uid: String): Unit = locked(uid) { now -> clearAll(uid, now) }

    /**
     * Companion reset (M17 S4), one transaction under the profile lock: [deleteChat] removes the companion's rows,
     * then the nightly mark moves to now (a consolidation run that read the old chat finds the mark moved and applies
     * nothing), and with [clearMemories] every memory goes too, as in [deleteAll]. No consent needed: it only deletes.
     */
    suspend fun resetChat(uid: String, clearMemories: Boolean, deleteChat: JdbcTransaction.() -> Unit): Unit =
        locked(uid) { now ->
            deleteChat()
            if (clearMemories) clearAll(uid, now) else MemoryRows.moveMark(uid, now)
        }

    private fun clearAll(uid: String, now: OffsetDateTime) {
        val all = Memories.selectAll().where { Memories.userId eq uid }.map { it.toRecord() }
        MemoryRows.markers(uid, all, Forgotten.REASON_CLEARED, now)
        Memories.deleteWhere { Memories.userId eq uid }
        MemoryRows.moveMark(uid, now)
    }

    /**
     * Undoes change [eventId] (a memory card's id) of [uid]'s memory [id], while it is still the memory's latest
     * change and at most UNDO_DAYS old (Q9). A save -> the memory is deleted with an "undone" marker (no consent
     * needed, like any delete); an update or a forget -> the version before it comes back (consent needed, checked
     * after the profile lock like every write). Undoing the same change again -> Undone (first call wins).
     */
    suspend fun undo(uid: String, id: UUID, eventId: UUID): UndoOutcome = locked(uid) { now ->
        val current = row(uid, id) ?: return@locked UndoOutcome.NotFound
        val change = change(uid, id, eventId) ?: return@locked UndoOutcome.NotFound
        if (change.action != MemoryAction.CREATED && !HealthAiConsent.isCurrent(this, uid)) {
            return@locked UndoOutcome.ConsentRequired
        }
        when {
            isUndone(uid, eventId) -> UndoOutcome.Undone(current.takeIf { it.status == Memories.STATUS_ACTIVE })

            change.action !in UNDOABLE || latestChangeId(uid, id) != eventId ||
                change.at < now.minusDays(MemoryLimits.UNDO_DAYS.toLong()) -> UndoOutcome.Stale

            change.action == MemoryAction.CREATED -> {
                MemoryRows.markers(uid, listOf(current), Forgotten.REASON_UNDONE, now)
                Memories.deleteWhere { (Memories.userId eq uid) and (Memories.id eq id) }
                UndoOutcome.Undone(null)
            }

            else -> UndoOutcome.Undone(restore(uid, current, change, now))
        }
    }

    /** Calls [onSafetyFact] (in the write's transaction) when any of [categories] is one the plan check reads. */
    private fun safetyFactChanged(uid: String, now: OffsetDateTime, vararg categories: String) {
        if (categories.any { it in SAFETY_FACTS }) onSafetyFact(uid, now)
    }

    // ---- the choke point ----

    /** A read: the consent is checked inside the read's own transaction. */
    internal suspend fun <T> read(uid: String, denied: T, block: JdbcTransaction.(OffsetDateTime) -> T): T =
        db.readCommitted {
            if (!HealthAiConsent.isCurrent(this, uid)) denied else block(now())
        }

    /** A write: profile lock -> consent check -> write, one transaction (HealthAiConsent's file comment). */
    internal suspend fun <T> write(uid: String, denied: T, block: JdbcTransaction.(OffsetDateTime) -> T): T =
        locked(uid) { now -> if (!HealthAiConsent.isCurrent(this, uid)) denied else block(now) }

    /** Under the profile lock, without a consent check: deletes only. */
    internal suspend fun <T> locked(uid: String, block: JdbcTransaction.(OffsetDateTime) -> T): T = db.readCommitted {
        val now = now()
        HealthDataLock.lock(this, uid, now)
        block(now)
    }

    /** UTC, in microseconds (what timestamptz keeps), so a record built here equals the same row read back. */
    private fun now(): OffsetDateTime =
        OffsetDateTime.now(clock).withOffsetSameInstant(ZoneOffset.UTC).truncatedTo(ChronoUnit.MICROS)

    // ---- queries (inside a transaction, always by uid) ----

    /** One history row, as undo needs it. */
    private data class Change(val id: UUID, val action: String, val before: JsonObject?, val at: OffsetDateTime)

    private fun change(uid: String, memoryId: UUID, eventId: UUID): Change? = MemoryEvents.selectAll()
        .where { (MemoryEvents.userId eq uid) and (MemoryEvents.memoryId eq memoryId) and (MemoryEvents.id eq eventId) }
        .singleOrNull()
        ?.let {
            Change(it[MemoryEvents.id], it[MemoryEvents.action], it[MemoryEvents.before], it[MemoryEvents.createdAt])
        }

    private fun latestChangeId(uid: String, memoryId: UUID): UUID? = MemoryEvents.selectAll()
        .where { (MemoryEvents.userId eq uid) and (MemoryEvents.memoryId eq memoryId) }
        .orderBy(MemoryEvents.createdAt to SortOrder.DESC, MemoryEvents.id to SortOrder.DESC)
        .limit(1)
        .singleOrNull()
        ?.get(MemoryEvents.id)

    private fun isUndone(uid: String, eventId: UUID): Boolean = MemoryEvents.selectAll()
        .where { (MemoryEvents.userId eq uid) and (MemoryEvents.undoes eq eventId) }
        .limit(1)
        .any()

    /** Puts back [change]'s `before` version of [current] (an update or a forget) and records the undo. */
    private fun restore(uid: String, current: MemoryRecord, change: Change, now: OffsetDateTime): MemoryRecord? {
        val restored = current.restoredFrom(checkNotNull(change.before)).copy(
            revision = current.revision + 1,
            updatedAt = now,
        )
        MemoryRows.rewrite(uid, restored)
        val undo = MemoryRows.NewEvent(
            memoryId = current.id,
            action = MemoryAction.UNDONE,
            actor = Actor.USER,
            before = current.snapshot(),
            undoes = change.id,
        )
        MemoryRows.events(uid, listOf(undo), now)
        return restored.takeIf { it.status == Memories.STATUS_ACTIVE }
    }

    private fun row(uid: String, id: UUID): MemoryRecord? =
        Memories.selectAll().where { (Memories.userId eq uid) and (Memories.id eq id) }.singleOrNull()?.toRecord()

    private fun activeRow(uid: String, id: UUID): MemoryRecord? = row(uid, id)?.takeIf {
        it.status == Memories.STATUS_ACTIVE
    }

    private fun activeWithFingerprint(uid: String, fingerprint: String): MemoryRecord? = Memories.selectAll()
        .where {
            (Memories.userId eq uid) and (Memories.status eq Memories.STATUS_ACTIVE) and
                (Memories.fingerprint eq fingerprint)
        }
        .limit(1)
        .singleOrNull()
        ?.toRecord()

    private fun activeCount(uid: String): Long = Memories.selectAll()
        .where { (Memories.userId eq uid) and (Memories.status eq Memories.STATUS_ACTIVE) }
        .count()

    /** A marker for this fingerprint (or [topic]) newer than [messageTime] (null = any marker). */
    private fun isBlocked(uid: String, fingerprint: String, topic: String?, messageTime: OffsetDateTime?): Boolean {
        val sameFact = if (topic == null) {
            Forgotten.fingerprint eq fingerprint
        } else {
            (Forgotten.fingerprint eq fingerprint) or (Forgotten.topic eq topic)
        }
        val mine = (Forgotten.userId eq uid) and sameFact
        val where = if (messageTime == null) mine else mine and (Forgotten.createdAt greater messageTime)
        return Forgotten.selectAll().where(where).limit(1).any()
    }
}

/** Row writes shared by MemoryStore and MemoryHealthData (all inside the caller's transaction). */
internal object MemoryRows {
    // UUIDv7: time-ordered, so new rows land at the end of the index (DB design: ids are generated in Kotlin).
    @OptIn(ExperimentalUuidApi::class)
    fun newId(): UUID = Uuid.generateV7().toJavaUuid()

    /** A history row to write; [id] is the memory card's id. */
    data class NewEvent(
        val memoryId: UUID,
        val action: String,
        val actor: Actor,
        val sourceMessageId: UUID? = null,
        val before: JsonObject? = null,
        /** The event this one undoes (action `undone`). */
        val undoes: UUID? = null,
        val id: UUID = newId(),
    )

    /** New memory rows (fingerprint computed here). */
    fun insert(uid: String, memories: List<MemoryRecord>) {
        Memories.batchInsert(memories, shouldReturnGeneratedValues = false) { memory ->
            this[Memories.id] = memory.id
            this[Memories.userId] = uid
            this[Memories.category] = memory.category
            this[Memories.text] = memory.text
            this[Memories.entities] = memory.entities
            this[Memories.severity] = memory.severity
            this[Memories.confidence] = 1.0f
            this[Memories.memorySource] = memory.source
            this[Memories.sourceMessageId] = memory.sourceMessageId
            this[Memories.status] = memory.status
            this[Memories.expiresAt] = memory.expiresAt
            this[Memories.revision] = memory.revision
            this[Memories.userEditedAt] = memory.userEditedAt
            this[Memories.fingerprint] = Fingerprint.of(uid, memory.text)
            this[Memories.createdAt] = memory.createdAt
            this[Memories.updatedAt] = memory.updatedAt
        }
    }

    /** Writes [memory]'s changeable fields over its row (fingerprint re-computed; active clears archived_at). */
    fun rewrite(uid: String, memory: MemoryRecord) {
        Memories.update({ (Memories.userId eq uid) and (Memories.id eq memory.id) }) {
            it[category] = memory.category
            it[text] = memory.text
            it[entities] = memory.entities
            it[severity] = memory.severity
            it[status] = memory.status
            if (memory.status == Memories.STATUS_ACTIVE) it[archivedAt] = null
            it[expiresAt] = memory.expiresAt
            it[fingerprint] = Fingerprint.of(uid, memory.text)
            it[revision] = memory.revision
            it[userEditedAt] = memory.userEditedAt
            it[updatedAt] = memory.updatedAt
        }
    }

    fun events(uid: String, events: List<NewEvent>, now: OffsetDateTime) {
        MemoryEvents.batchInsert(events, shouldReturnGeneratedValues = false) { event ->
            this[MemoryEvents.id] = event.id
            this[MemoryEvents.userId] = uid
            this[MemoryEvents.memoryId] = event.memoryId
            this[MemoryEvents.action] = event.action
            this[MemoryEvents.actor] = event.actor.wire
            this[MemoryEvents.sourceMessageId] = event.sourceMessageId
            this[MemoryEvents.before] = event.before
            this[MemoryEvents.undoes] = event.undoes
            this[MemoryEvents.createdAt] = now
        }
    }

    /** One history row; returns its id. */
    fun event(
        uid: String,
        memoryId: UUID,
        action: String,
        actor: Actor,
        now: OffsetDateTime,
        sourceMessageId: UUID? = null,
        before: JsonObject? = null,
    ): UUID = NewEvent(memoryId, action, actor, sourceMessageId, before).also { events(uid, listOf(it), now) }.id

    /** One text-free marker per memory in [removed]. */
    fun markers(uid: String, removed: List<MemoryRecord>, reason: String, now: OffsetDateTime) {
        Forgotten.batchInsert(removed, shouldReturnGeneratedValues = false) { memory ->
            this[Forgotten.id] = newId()
            this[Forgotten.userId] = uid
            this[Forgotten.fingerprint] = Fingerprint.of(uid, memory.text)
            this[Forgotten.topic] = Fingerprint.topic(memory.category, memory.entities)
            this[Forgotten.reason] = reason
            this[Forgotten.createdAt] = now
        }
    }

    /** The nightly job reads chat only after [now] from here on, so a wipe is never rebuilt from older chat. */
    fun moveMark(uid: String, now: OffsetDateTime) {
        ConsolidationState.upsert(onUpdateExclude = listOf(ConsolidationState.createdAt)) {
            it[userId] = uid
            it[consolidatedUntil] = now
            it[createdAt] = now
            it[updatedAt] = now
        }
    }
}

/** The previous version, kept in memory_events.before for Undo (erased with the memory, E3). */
internal fun MemoryRecord.snapshot(): JsonObject = buildJsonObject {
    put("category", category)
    put("text", text)
    putJsonArray("entities") { entities.forEach { add(JsonPrimitive(it)) } }
    put("severity", severity)
    put("status", status)
    put("expiresAt", expiresAt?.toString())
    put("revision", revision)
}

/** This memory with the fields [snapshot] keeps set back to [before]'s (id, source and history stay). */
internal fun MemoryRecord.restoredFrom(before: JsonObject): MemoryRecord = copy(
    category = before.getValue("category").jsonPrimitive.content,
    text = before.getValue("text").jsonPrimitive.content,
    entities = before.getValue("entities").jsonArray.map { it.jsonPrimitive.content },
    severity = before["severity"]?.jsonPrimitive?.contentOrNull,
    status = before.getValue("status").jsonPrimitive.content,
    expiresAt = before["expiresAt"]?.jsonPrimitive?.contentOrNull?.let(OffsetDateTime::parse),
)

internal fun ResultRow.toRecord() = MemoryRecord(
    id = this[Memories.id],
    category = this[Memories.category],
    text = this[Memories.text],
    entities = this[Memories.entities],
    severity = this[Memories.severity],
    source = this[Memories.memorySource],
    sourceMessageId = this[Memories.sourceMessageId],
    status = this[Memories.status],
    expiresAt = this[Memories.expiresAt],
    revision = this[Memories.revision],
    userEditedAt = this[Memories.userEditedAt],
    createdAt = this[Memories.createdAt],
    updatedAt = this[Memories.updatedAt],
)
