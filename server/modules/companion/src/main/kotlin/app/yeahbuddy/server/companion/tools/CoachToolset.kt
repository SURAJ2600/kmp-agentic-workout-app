// The real coach tools (docs/plans/M10-interfaces.md §5), made fresh for each turn. Who the user is ([ToolTurn.uid])
// is a constructor value taken from the token, never a tool argument, so the model can't read or write another
// user's data. Every argument the model wrote is validated; a bad one gets {"error": "..."} so it can try again.
// Results are compact JSON of at most 1,500 characters. Never log arguments or results (they quote the user).
// Injuries and gear (M11 S3b) are read FRESH from SafetyFacts each time search or propose runs, never frozen at turn
// start: an injury the coach saved a moment ago in the same turn already protects the plan (C5).
package app.yeahbuddy.server.companion.tools

import app.yeahbuddy.model.companion.CompanionStreamEvent
import app.yeahbuddy.server.ai.AiTool
import app.yeahbuddy.server.companion.CardRepository
import app.yeahbuddy.server.companion.MemoryCards
import app.yeahbuddy.server.companion.safety.EquipmentRules
import app.yeahbuddy.server.companion.safety.PlanSafety
import app.yeahbuddy.server.memory.MemoryStore
import app.yeahbuddy.server.memory.SafetyFacts
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import java.time.OffsetDateTime
import java.time.ZoneId
import java.util.UUID

/** What the tools of one turn know: the user (from the token), the reply the cards belong to, and their facts. */
data class ToolTurn(
    val uid: String,
    val replyId: UUID,
    val zone: ZoneId,
    val units: String,
    /** A current health_ai consent: without it get_history reads nothing (training history is health data). */
    val consented: Boolean,
    /** This turn's memory refs ("m1"… in <user_facts>); the memory tools resolve and hand them out. */
    val memoryRefs: MemoryRefs = MemoryRefs(),
    /** The user message being answered: memory changes record it, their chips hang on its reply. */
    val sourceMessageId: UUID? = null,
    /** When that message was sent: a "deleted" marker newer than this blocks a re-save (Q11). */
    val sourceMessageAt: OffsetDateTime? = null,
)

class CoachToolset(
    private val exercises: ExerciseSearch,
    private val history: HistoryReader,
    private val cards: CardRepository,
    private val memories: MemoryStore,
) {
    private val memoryCards = MemoryCards(memories)
    private val safetyFacts = SafetyFacts(memories)

    fun forTurn(turn: ToolTurn): List<CoachTool> {
        val safety: SafetyLookup = { EquipmentRules.planSafety(safetyFacts.of(turn.uid)) }
        return listOf(
            SearchExercisesTool(exercises, safety),
            GetHistoryTool(history, turn),
            ProposeWorkoutTool(exercises, cards, turn, safety),
            SaveMemoryTool(memories, memoryCards, turn),
            UpdateMemoryTool(memories, memoryCards, turn),
            ForgetMemoryTool(memories, memoryCards, turn),
        )
    }
}

/** The user's injuries and gear as they are NOW (a fresh, consent-checked read). */
typealias SafetyLookup = suspend () -> PlanSafety

/**
 * Items gain "flags" (["injury"], ["no_equipment"]) when the exercise loads an injured area or needs gear the user
 * lacks, and safe ones come first within the page. Flagged ones are NOT hidden or replaced by other matches: the plan
 * check swaps or cautions them in code, and the M10 caution evals rely on seeing them.
 */
class SearchExercisesTool(private val search: ExerciseSearch, private val safety: SafetyLookup = { PlanSafety.NONE }) :
    CoachTool {
    override val definition: AiTool = ToolSchemas.search

    override suspend fun call(argumentsJson: String, context: ToolContext): String = ToolArgs.guard {
        val args = ToolArgs.parse(argumentsJson)
        val query = ExerciseQuery(
            text = args.text("query", ToolSchemas.QUERY_MAX),
            pplTag = args.oneOf("pplTag", ToolSchemas.PPL_TAGS),
            bodyPart = args.oneOf("bodyPart", ToolSchemas.BODY_PARTS),
            equipment = args.text("equipment", ToolSchemas.EQUIPMENT_MAX),
            limit = args.int("limit", 1..ToolSchemas.SEARCH_LIMIT_MAX) ?: ExerciseQuery.DEFAULT_LIMIT,
        )
        val user = safety()
        val found = search.search(query)
            .map { it to user.flags(it) }
            .sortedBy { (_, flags) -> flags.isNotEmpty() } // stable: featured, then name, within each group
            .map { (exercise, flags) ->
                buildJsonObject {
                    put("id", exercise.id.toString())
                    put("name", exercise.name)
                    put("equipment", exercise.equipment)
                    putJsonArray("primaryMuscles") { exercise.primaryMuscles.forEach { add(it) } }
                    putJsonArray("contraindications") { exercise.contraindications.forEach { add(it) } }
                    if (flags.isNotEmpty()) putJsonArray("flags") { flags.forEach { add(it) } }
                }
            }
        // Fewer results rather than a cut-off JSON document.
        var kept = found
        while (kept.isNotEmpty() && result(kept).length > ToolArgs.MAX_RESULT_CHARS) kept = kept.dropLast(1)
        result(kept)
    }

    private fun result(items: List<JsonObject>) =
        buildJsonObject { put("exercises", buildJsonArray { items.forEach { add(it) } }) }.toString()
}

class GetHistoryTool(private val history: HistoryReader, private val turn: ToolTurn) : CoachTool {
    override val definition: AiTool = ToolSchemas.history

    override suspend fun call(argumentsJson: String, context: ToolContext): String = ToolArgs.guard {
        if (!turn.consented) return@guard ToolArgs.error(NO_CONSENT)
        val args = ToolArgs.parse(argumentsJson)
        val request = HistoryRequest(
            days = args.int("days", 1..HistoryRequest.MAX_DAYS) ?: HistoryRequest.DEFAULT_DAYS,
            exerciseId = args.text("exerciseId", UUID_CHARS)?.let {
                runCatching { UUID.fromString(it) }.getOrNull() ?: ToolArgs.bad("exerciseId must be an id")
            },
        )
        HistoryReader.encode(history.read(turn.uid, request, turn.zone, turn.units))
    }

    private companion object {
        const val UUID_CHARS = 36
        const val NO_CONSENT = "no_consent"
    }
}

class ProposeWorkoutTool(
    private val exercises: ExerciseSearch,
    private val cards: CardRepository,
    private val turn: ToolTurn,
    private val safety: SafetyLookup,
) : CoachTool {
    override val definition: AiTool = ToolSchemas.propose

    override suspend fun call(argumentsJson: String, context: ToolContext): String = ToolArgs.guard {
        val plan = when (val parsed = PlanValidator.parse(argumentsJson)) {
            is PlanValidator.Parsed.Invalid -> ToolArgs.bad(parsed.message)
            is PlanValidator.Parsed.Ok -> parsed.plan
        }
        val user = safety()
        val named = exercises.withAlternatives(plan.exercises.map { it.exerciseId })
        // Somewhere to look for a safe swap when the admin's alternatives aren't safe (or there are none, C1).
        val catalog = if (user.isOpen) {
            named
        } else {
            exercises.candidates(named.values.map { it.bodyPart }.toSet()).associateBy { it.id } + named
        }
        val built = when (val result = PlanValidator.build(plan, catalog, user)) {
            is PlanValidator.Built.Invalid -> ToolArgs.bad(result.message)
            is PlanValidator.Built.Ok -> result
        }
        val card = cards.save(turn.uid, turn.replyId, built.card)
        context.sink.emit(CompanionStreamEvent.Card(card))
        buildJsonObject {
            put("cardId", card.id)
            put("shown", true)
            putJsonArray("cautions") { built.cautions.forEach { add(it) } }
            if (built.swapped.isNotEmpty()) {
                putJsonArray("swapped") {
                    built.swapped.forEach {
                        addJsonObject {
                            put("from", it.from)
                            put("to", it.to)
                            put("reason", it.reason)
                        }
                    }
                }
            }
            if (built.removed.isNotEmpty()) {
                putJsonArray("removed") {
                    built.removed.forEach {
                        addJsonObject {
                            put("name", it.name)
                            put("reason", it.reason)
                        }
                    }
                }
            }
        }.toString()
    }
}

/** Reading the model's arguments: wrong types and out-of-range values are errors, missing optional ones are null. */
internal class ToolArgs private constructor(private val obj: JsonObject) {

    class Bad(override val message: String) : Exception(message)

    fun text(key: String, max: Int): String? = value(key)?.let {
        val text = (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content?.trim()
            ?: bad("$key must be text")
        if (text.length > max) bad("$key must be at most $max characters")
        text.ifEmpty { null }
    }

    fun oneOf(key: String, allowed: List<String>): String? =
        text(key, MAX_WORD)?.also { if (it !in allowed) bad("$key must be one of ${allowed.joinToString()}") }

    fun int(key: String, range: IntRange): Int? = value(key)?.let {
        (it as? JsonPrimitive)?.takeIf { p -> !p.isString }?.intOrNull?.takeIf { n -> n in range }
            ?: bad("$key must be a whole number in $range")
    }

    /** Text items (trimmed), at most [maxItems], each at most [maxLength] characters; missing = none. */
    fun texts(key: String, maxItems: Int, maxLength: Int): List<String> = value(key)?.let { element ->
        val items = (element as? JsonArray)?.takeIf { it.size <= maxItems }
            ?: bad("$key must be a list of at most $maxItems")
        items.map { item ->
            (item as? JsonPrimitive)?.takeIf { it.isString && it.content.length <= maxLength }?.content?.trim()
                ?: bad("$key items must be text of at most $maxLength characters")
        }
    }.orEmpty()

    /** A nested object's arguments; missing = null. */
    fun obj(key: String): ToolArgs? = value(key)?.let {
        (it as? JsonObject)?.let(::ToolArgs)
            ?: bad("$key must be an object")
    }

    private fun value(key: String) = obj[key]?.takeUnless { it is JsonNull }

    companion object {
        const val MAX_RESULT_CHARS = 1_500
        private const val MAX_WORD = 40

        /** The arguments, or [Bad] when they aren't a JSON object. */
        fun parse(json: String): ToolArgs = try {
            Json.parseToJsonElement(json) as? JsonObject
        } catch (_: SerializationException) {
            null
        }?.let(::ToolArgs) ?: bad("arguments must be a JSON object")

        fun bad(message: String): Nothing = throw Bad(message)

        /** Runs a tool body; a [Bad] argument becomes `{"error":"…"}` for the model. */
        inline fun guard(body: () -> String): String = try {
            body()
        } catch (e: Bad) {
            error(e.message)
        }

        fun error(message: String): String = buildJsonObject { put("error", message) }.toString()
    }
}
