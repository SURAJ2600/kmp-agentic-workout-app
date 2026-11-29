// The fake model's memory-upkeep script (docs/plans/M11-interfaces.md §10), used by FakeAiProvider when a request
// asks for a JSON reply (AiRequest.jsonSchema: only the nightly consolidation does today). It reads the last user
// message's <memories> and <messages> blocks:
//   [uN] "remember …" with no memory of the same words -> add {diet or preference, the message's words, from [uN]}
//   two memories with the same words                     -> merge (keep the first, drop the second)
//   anything else                                        -> {"ops":[]}
package app.yeahbuddy.server.ai

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

internal object FakeMemoryScript {
    private val line = Regex("^\\[([um]\\d+)] (.*)$")
    private val remember = Regex("\\bremember\\b", RegexOption.IGNORE_CASE)
    private val diet = Regex("vegetarian|vegan|protein|eat", RegexOption.IGNORE_CASE)

    fun reply(messages: List<AiMessage>): String {
        val prompt = (messages.lastOrNull { it is AiMessage.User } as? AiMessage.User)?.text.orEmpty()
        val lines = prompt.lines().mapNotNull { line.find(it.trim())?.destructured?.let { (ref, rest) -> ref to rest } }
        // "[m1] locked diet (vegetarian): I'm vegetarian" -> m1 to "I'm vegetarian"
        val memories = lines.filter { it.first.startsWith("m") }.map { (ref, rest) -> ref to rest.substringAfter(": ") }
        val said = lines.filter { it.first.startsWith("u") }

        val known = memories.map { it.second.lowercase() }.toSet()
        val adds = said.filter { (_, text) -> remember.containsMatchIn(text) && text.lowercase() !in known }
            .map { (ref, text) -> add(ref, text) }
        val merges = memories.groupBy { it.second.lowercase() }.values.filter { it.size > 1 }
            .map { same -> merge(same.first(), same[1]) }

        return buildJsonObject { putJsonArray("ops") { (adds + merges).forEach { add(it) } } }.toString()
    }

    private fun add(ref: String, text: String): JsonObject = buildJsonObject {
        put("op", "add")
        put("category", if (diet.containsMatchIn(text)) "diet" else "preference")
        put("text", text)
        putJsonArray("entities") {}
        putJsonArray("from") { add(JsonPrimitive(ref)) }
    }

    private fun merge(keep: Pair<String, String>, drop: Pair<String, String>): JsonObject = buildJsonObject {
        put("op", "merge")
        put("keep", keep.first)
        putJsonArray("drop") { add(JsonPrimitive(drop.first)) }
        put("text", keep.second)
    }
}
