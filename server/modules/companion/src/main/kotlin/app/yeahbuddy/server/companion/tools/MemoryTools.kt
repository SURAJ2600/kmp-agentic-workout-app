// The coach's memory tools (docs/plans/M11-interfaces.md §3): save_memory, update_memory and forget_memory. They write
// ONLY through MemoryStore (profile lock -> consent check -> write, one transaction), always for the turn's user
// (ToolTurn.uid, from the token). The model names a memory by this turn's ref ("m3"), never by its id, so it can only
// reach memories this user's prompt showed or this turn saved. Each change streams as a chip built from the database
// (MemoryCards), like every later read of it. No extra model calls. Never log arguments, results or memory text.
package app.yeahbuddy.server.companion.tools

import app.yeahbuddy.model.companion.CompanionStreamEvent
import app.yeahbuddy.model.companion.MemoryCardDto
import app.yeahbuddy.model.memory.MemoryCategory
import app.yeahbuddy.model.memory.MemoryLimits
import app.yeahbuddy.server.ai.AiTool
import app.yeahbuddy.server.companion.MemoryCards
import app.yeahbuddy.server.memory.Actor
import app.yeahbuddy.server.memory.EntityVocabulary
import app.yeahbuddy.server.memory.MemoryChange
import app.yeahbuddy.server.memory.MemoryDraft
import app.yeahbuddy.server.memory.MemoryRules
import app.yeahbuddy.server.memory.MemoryStore
import app.yeahbuddy.server.memory.SaveOutcome
import app.yeahbuddy.server.memory.UpdateOutcome
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.util.UUID

/** One turn's refs: "m1"… from the prompt, then the ones save_memory hands out. A turn's tool calls run one by one. */
class MemoryRefs(known: List<UUID> = emptyList()) {
    private val ids = known.toMutableList()
    private var saves = 0

    /** The memory behind [ref], or null when this turn has no such ref. */
    fun idOf(ref: String): UUID? =
        REF.matchEntire(ref)?.groupValues?.get(1)?.toIntOrNull()?.let { ids.getOrNull(it - 1) }

    /** [id]'s ref, handing out the next one when it has none yet. */
    fun refOf(id: UUID): String {
        if (id !in ids) ids += id
        return "m${ids.indexOf(id) + 1}"
    }

    /** Counts one save; false once [MAX_SAVES] were made in this turn. */
    fun takeSave(): Boolean = (saves < MAX_SAVES).also { if (it) saves++ }

    companion object {
        const val MAX_SAVES = 3
        private val REF = Regex("m([1-9][0-9]{0,4})")
    }
}

class SaveMemoryTool(private val store: MemoryStore, private val cards: MemoryCards, private val turn: ToolTurn) :
    CoachTool {
    override val definition: AiTool = ToolSchemas.saveMemory

    override suspend fun call(argumentsJson: String, context: ToolContext): String = ToolArgs.guard {
        if (!turn.consented) return@guard ToolArgs.error(NO_CONSENT)
        val args = ToolArgs.parse(argumentsJson)
        val category = args.oneOf("category", MemoryCategory.ALL) ?: ToolArgs.bad("category is required")
        val text = args.text("text", MemoryLimits.TEXT_MAX) ?: ToolArgs.bad("text is required")
        val gear = args.obj("equipment")?.takeIf { category == MemoryCategory.EQUIPMENT }
        val draft = MemoryDraft(
            category = category,
            text = text,
            entities = args.texts("entities", ToolSchemas.ENTITIES_MAX, MemoryRules.ENTITY_MAX_LENGTH) +
                gear?.gear("has", EntityVocabulary.HAS).orEmpty() +
                gear?.gear("lacks", EntityVocabulary.LACKS).orEmpty(),
            severity = args.oneOf("severity", ToolSchemas.SEVERITIES),
            expiresInDays = args.int("expiresInDays", MemoryLimits.EXPIRES_DAYS),
        )
        if (!turn.memoryRefs.takeSave()) return@guard ToolArgs.error(TOO_MANY_SAVES)
        answer(store.save(turn.uid, draft, Actor.COMPANION, turn.sourceMessageId, turn.sourceMessageAt), context)
    }

    private fun ToolArgs.gear(key: String, prefix: String) =
        texts(key, ToolSchemas.EQUIPMENT.size, MemoryRules.ENTITY_MAX_LENGTH).map { prefix + it }

    private suspend fun answer(outcome: SaveOutcome, context: ToolContext): String = when (outcome) {
        is SaveOutcome.Saved -> {
            cards.stream(turn, context) { it.id == outcome.eventId.toString() }
            status(turn.memoryRefs.refOf(outcome.memory.id), "saved")
        }

        is SaveOutcome.AlreadySaved -> {
            // A retried turn: the chip of the first try (same user message), if this message saved it.
            cards.stream(turn, context) { it.memoryId == outcome.memory.id.toString() }
            status(turn.memoryRefs.refOf(outcome.memory.id), "already_saved")
        }

        SaveOutcome.Blocked -> status(null, "blocked")

        SaveOutcome.LimitReached -> status(null, "limit_reached")

        SaveOutcome.ConsentRequired -> ToolArgs.error(NO_CONSENT)

        is SaveOutcome.Invalid -> ToolArgs.error("${outcome.field} is not allowed")
    }
}

class UpdateMemoryTool(private val store: MemoryStore, private val cards: MemoryCards, private val turn: ToolTurn) :
    CoachTool {
    override val definition: AiTool = ToolSchemas.updateMemory

    override suspend fun call(argumentsJson: String, context: ToolContext): String = ToolArgs.guard {
        if (!turn.consented) return@guard ToolArgs.error(NO_CONSENT)
        val args = ToolArgs.parse(argumentsJson)
        val ref = args.text("ref", ToolSchemas.REF_MAX) ?: ToolArgs.bad("ref is required")
        val id = turn.memoryRefs.idOf(ref) ?: return@guard unknownRef(ref)
        val change = MemoryChange(
            text = args.text("text", MemoryLimits.TEXT_MAX),
            category = args.oneOf("category", MemoryCategory.ALL),
            severity = args.oneOf("severity", ToolSchemas.SEVERITIES),
            expiresInDays = args.int("expiresInDays", MemoryLimits.EXPIRES_DAYS),
        )
        cards.changed(
            store.update(turn.uid, id, change, Actor.COMPANION, null, turn.sourceMessageId),
            ref,
            "updated",
            turn,
            context,
        )
    }
}

class ForgetMemoryTool(private val store: MemoryStore, private val cards: MemoryCards, private val turn: ToolTurn) :
    CoachTool {
    override val definition: AiTool = ToolSchemas.forgetMemory

    override suspend fun call(argumentsJson: String, context: ToolContext): String = ToolArgs.guard {
        if (!turn.consented) return@guard ToolArgs.error(NO_CONSENT)
        val ref = ToolArgs.parse(argumentsJson).text("ref", ToolSchemas.REF_MAX) ?: ToolArgs.bad("ref is required")
        val id = turn.memoryRefs.idOf(ref) ?: return@guard unknownRef(ref)
        cards.changed(
            store.forget(turn.uid, id, Actor.COMPANION, turn.sourceMessageId),
            ref,
            "forgotten",
            turn,
            context,
        )
    }
}

private const val NO_CONSENT = "no_consent"
private const val TOO_MANY_SAVES = "at most ${MemoryRefs.MAX_SAVES} memory saves per message"

private fun unknownRef(ref: String) = ToolArgs.error("unknown ref $ref")

private fun status(ref: String?, status: String): String = buildJsonObject {
    ref?.let { put("ref", it) }
    put("status", status)
}.toString()

/**
 * An update or forget outcome for the model (a change streams its chip); a memory gone since the prompt was built
 * reads as an unknown ref.
 */
private suspend fun MemoryCards.changed(
    outcome: UpdateOutcome,
    ref: String,
    done: String,
    turn: ToolTurn,
    context: ToolContext,
): String = when (outcome) {
    is UpdateOutcome.Updated -> {
        stream(turn, context) { it.id == outcome.eventId.toString() }
        status(ref, done)
    }

    is UpdateOutcome.Unchanged -> status(ref, "unchanged")

    UpdateOutcome.ConsentRequired -> ToolArgs.error(NO_CONSENT)

    is UpdateOutcome.Invalid -> ToolArgs.error("${outcome.field} is not allowed")

    UpdateOutcome.NotFound, is UpdateOutcome.Conflict -> unknownRef(ref)
}

/** Streams the chips of this turn's user message that [matches] accepts, read back from the database. */
private suspend fun MemoryCards.stream(turn: ToolTurn, context: ToolContext, matches: (MemoryCardDto) -> Boolean) {
    val messageId = turn.sourceMessageId ?: return
    forReplies(turn.uid, mapOf(turn.replyId to messageId))[turn.replyId].orEmpty()
        .filter(matches)
        .forEach { context.sink.emit(CompanionStreamEvent.Card(it)) }
}
