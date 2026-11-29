// What the nightly model may ask for, and the rules our code applies before anything is written (M11-interfaces §4).
// The model only PROPOSES ops; this file decides which survive. Pure Kotlin: no DB, no model.
//   - at most ADDS_MAX adds and OPS_MAX ops (the rest of the reply is ignored);
//   - every ref must be one we sent ([m1] / [u1]); an op with a bad ref is dropped whole;
//   - "locked" (user-edited) memories are left alone, and each memory is touched by one op at most;
//   - an injury is never deactivated or merged (Q7: only you, or the coach in chat with a chip, can remove one);
//   - every add cites the user messages it came from; no citation = dropped (the marker check needs its time).
// Forgotten markers, fingerprint dedupe, consent and revisions are checked at apply time (ConsolidationStore).
package app.yeahbuddy.server.memory.consolidation

import app.yeahbuddy.model.memory.MemoryCategory
import app.yeahbuddy.model.memory.MemorySource
import app.yeahbuddy.server.memory.MemoryDraft
import app.yeahbuddy.server.memory.MemoryRecord
import app.yeahbuddy.server.memory.MemoryRules
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import java.time.OffsetDateTime
import java.util.UUID

/** A user chat message the job may read (complete, role user, newer than the mark). */
data class UserMessage(val id: UUID, val text: String, val at: OffsetDateTime)

/**
 * What one user's run reads, inside the consent check. `memories[i]` is ref `m{i+1}`, `messages[i]` is `u{i+1}`.
 * [storedMark] is consolidation_state.consolidated_until as read; apply refuses to run if it has moved since
 * (a clear-all or withdrawal happened meanwhile).
 */
data class ConsolidationInput(
    val memories: List<MemoryRecord>,
    val messages: List<UserMessage>,
    val storedMark: OffsetDateTime?,
) {
    /** The mark after this run: the newest message read. */
    val readUntil: OffsetDateTime? get() = messages.lastOrNull()?.at
}

/** An op that passed the rules; the targets are the rows as read (their revision is re-checked at apply). */
sealed interface PlannedOp {
    /** [cited] = the OLDEST message the model cited: a marker newer than it blocks the add. */
    data class Add(val draft: MemoryDraft, val cited: UserMessage) : PlannedOp

    data class Update(val target: MemoryRecord, val text: String) : PlannedOp

    data class Deactivate(val target: MemoryRecord) : PlannedOp

    data class Merge(val keep: MemoryRecord, val drop: List<MemoryRecord>, val text: String) : PlannedOp
}

object ConsolidationOps {
    const val ADDS_MAX = 5
    const val OPS_MAX = 10

    private val json = Json { ignoreUnknownKeys = true }

    // Declared before SCHEMA: object properties initialise in order.
    private val OP_FIELDS =
        listOf("op", "category", "text", "entities", "severity", "expiresInDays", "from", "ref", "keep", "drop")

    /** The reply's JSON Schema (AiRequest.jsonSchema; strict mode: every field required, nullable when optional). */
    val SCHEMA: JsonObject = buildJsonObject {
        put("type", "object")
        putJsonObject("properties") {
            putJsonObject("ops") {
                put("type", "array")
                putJsonObject("items") {
                    put("type", "object")
                    putJsonObject("properties") {
                        putJsonObject("op") { putStrings("enum", listOf("add", "update", "deactivate", "merge")) }
                        nullable("category", "string")
                        nullable("text", "string")
                        stringArray("entities")
                        nullable("severity", "string")
                        nullable("expiresInDays", "integer")
                        stringArray("from")
                        nullable("ref", "string")
                        nullable("keep", "string")
                        stringArray("drop")
                    }
                    putStrings("required", OP_FIELDS)
                    put("additionalProperties", false)
                }
            }
        }
        putStrings("required", listOf("ops"))
        put("additionalProperties", false)
    }

    /** The reply's ops, or null when it isn't `{"ops":[…]}` JSON. */
    fun parse(reply: String): List<JsonObject>? = runCatching {
        json.parseToJsonElement(reply).jsonObject["ops"]?.jsonArray?.map { it.jsonObject }
    }.getOrNull()

    /** The ops that pass every rule in the file comment, in the model's order. */
    fun plan(ops: List<JsonObject>, input: ConsolidationInput): List<PlannedOp> {
        val memories = input.memories.withIndex().associate { (i, m) -> "m${i + 1}" to m }
        val messages = input.messages.withIndex().associate { (i, m) -> "u${i + 1}" to m }
        val touched = mutableSetOf<UUID>()
        var adds = 0

        fun editable(ref: String?): MemoryRecord? =
            memories[ref]?.takeIf { it.userEditedAt == null && it.id !in touched }

        return ops.take(OPS_MAX).mapNotNull { op ->
            val planned = when (op.string("op")) {
                "add" -> if (adds < ADDS_MAX) add(op, messages) else null
                "update" -> editable(op.string("ref"))?.let { target -> text(op)?.let { PlannedOp.Update(target, it) } }
                "deactivate" -> editable(op.string("ref"))?.takeUnless(::isInjury)?.let(PlannedOp::Deactivate)
                "merge" -> merge(op, ::editable)
                else -> null
            }
            if (planned is PlannedOp.Add) adds++
            planned?.let { touched += targets(it).map(MemoryRecord::id) }
            planned
        }
    }

    private fun targets(op: PlannedOp): List<MemoryRecord> = when (op) {
        is PlannedOp.Add -> emptyList()
        is PlannedOp.Update -> listOf(op.target)
        is PlannedOp.Deactivate -> listOf(op.target)
        is PlannedOp.Merge -> listOf(op.keep) + op.drop
    }

    private fun add(op: JsonObject, messages: Map<String, UserMessage>): PlannedOp.Add? {
        val refs = op.strings("from")
        val cited = refs.mapNotNull(messages::get).takeIf { it.size == refs.size }?.minByOrNull { it.at }
        val category = op.string("category").orEmpty()
        val text = op.string("text").orEmpty()
        val days = (op["expiresInDays"] as? JsonPrimitive)?.intOrNull
        if (cited == null || MemoryRules.invalidField(text, category, days) != null) return null // blank = invalid
        val draft = MemoryDraft(
            category = category,
            text = text,
            entities = op.strings("entities"),
            severity = op.string("severity"),
            expiresInDays = days,
            source = MemorySource.CONSOLIDATION,
        )
        return PlannedOp.Add(draft, cited)
    }

    private fun merge(op: JsonObject, editable: (String?) -> MemoryRecord?): PlannedOp.Merge? {
        val refs = listOf(op.string("keep")) + op.strings("drop")
        val rows = refs.mapNotNull(editable)
        val text = text(op)
        val allowed =
            refs.size >= 2 && refs.toSet().size == refs.size && rows.size == refs.size && rows.none(::isInjury)
        return if (allowed && text != null) PlannedOp.Merge(rows.first(), rows.drop(1), text) else null
    }

    private fun text(op: JsonObject): String? = op.string("text")?.let(MemoryRules::cleanText)

    private fun isInjury(memory: MemoryRecord) = memory.category == MemoryCategory.INJURY

    private fun JsonObject.string(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull

    private fun JsonObject.strings(key: String): List<String> =
        (this[key] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.orEmpty()

    private fun JsonObjectBuilder.nullable(name: String, type: String) =
        putJsonObject(name) { putStrings("type", listOf(type, "null")) }

    private fun JsonObjectBuilder.stringArray(name: String) = putJsonObject(name) {
        put("type", "array")
        putJsonObject("items") { put("type", "string") }
    }

    private fun JsonObjectBuilder.putStrings(name: String, values: List<String>) =
        putJsonArray(name) { values.forEach { add(JsonPrimitive(it)) } }
}
