// The fake coach's memory phrases (docs/plans/M11-interfaces.md §10), checked by FakeCoachScript BEFORE its M10 rules.
// It reads the user's last message and the <user_facts> block of the system message:
//   "my knee is fine now" / "…healed" / "…better" -> forget_memory {the first injury line with that area}
//                                                    -> "Great news. I've cleared that."
//   "my left knee hurts" / "…is …" / "…injured"  -> save_memory {injury, the sentence, [area, side]}
//                                                    -> "Saved. I'll keep your knee safe."
//   "remember that I'm …"                         -> save_memory {diet (vegetarian, vegan, protein, eat) | preference}
//   "no barbell" / "don't have a barbell"         -> save_memory {equipment, lacks barbell}
//   "I hate long workouts"                        -> save_memory {preference}
//   (all three)                                   -> "Got it, I'll remember that."
//   a plan when the facts say "long workouts"     -> FakeCoachScript proposes 3 exercises instead of 4
// A save or forget the store refused (blocked, limit, no consent) gets the small-talk reply.
package app.yeahbuddy.server.ai

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

internal object FakeCoachMemory {
    const val SAVE = "save_memory"
    const val FORGET = "forget_memory"

    const val REMEMBERED = "Got it, I'll remember that."
    const val CLEARED = "Great news. I've cleared that."

    private const val AREAS = "knee|back|shoulder|hip|ankle|wrist|elbow|neck"
    private val healed = Regex("\\b($AREAS)\\b.*\\b(healed|fine now|better)", RegexOption.IGNORE_CASE)
    private val injury = Regex("\\b(?:my )?(?:(left|right) )?($AREAS) (?:is |hurts|injur)", RegexOption.IGNORE_CASE)
    private val remember = Regex("\\bremember (?:that )?(?:i['’]m|i am) ", RegexOption.IGNORE_CASE)
    private val diet = Regex("vegetarian|vegan|protein|eat", RegexOption.IGNORE_CASE)
    private val noBarbell = Regex("no barbell|don['’]t have a barbell", RegexOption.IGNORE_CASE)
    private val hatesLong = Regex("hate long workouts", RegexOption.IGNORE_CASE)
    private val injuryLine = Regex("\\[(m\\d+)] injury \\(([^)]*)\\)")
    private const val LONG_WORKOUTS = "long workouts"
    private const val FACTS_OPEN = "<user_facts>"
    private const val FACTS_CLOSE = "</user_facts>"
    private const val TEXT_MAX = 300
    private val DONE = setOf("saved", "already_saved", "forgotten")

    /** The memory tool call (name to arguments) for the user's [text], or null when it isn't a memory phrase. */
    fun call(text: String, messages: List<AiMessage>): Pair<String, JsonObject>? {
        val healedArea = healed.find(text)?.groupValues?.get(1)
        val hurt = injury.find(text)
        val liking = if (diet.containsMatchIn(text)) "diet" else "preference"
        return when {
            healedArea != null -> forget(healedArea, facts(messages))

            hurt != null -> SAVE to save("injury", text) {
                putJsonArray("entities") {
                    add(JsonPrimitive(hurt.groupValues[2].lowercase()))
                    hurt.groupValues[1].takeIf { it.isNotEmpty() }?.let { add(JsonPrimitive(it.lowercase())) }
                }
            }

            remember.containsMatchIn(text) -> SAVE to save(liking, text)

            noBarbell.containsMatchIn(text) -> SAVE to save("equipment", text) {
                putJsonObject("equipment") { putJsonArray("lacks") { add(JsonPrimitive("barbell")) } }
            }

            hatesLong.containsMatchIn(text) -> SAVE to save("preference", text)

            else -> null
        }
    }

    /** The reply after a memory tool answered [result] (null = the store refused, so small talk). */
    fun reply(tool: String, args: JsonObject?, result: JsonObject?): String? {
        val status = result?.get("status")?.jsonPrimitive?.contentOrNull
        val category = args?.get("category")?.jsonPrimitive?.contentOrNull
        val area = (args?.get("entities") as? JsonArray)?.firstOrNull()?.jsonPrimitive?.contentOrNull
        return when {
            status !in DONE -> null
            tool == FORGET -> CLEARED
            category == "injury" && area != null -> "Saved. I'll keep your $area safe."
            else -> REMEMBERED
        }
    }

    /** true when the user's facts say they hate long workouts: the fake then plans a shorter session. */
    fun wantsShort(messages: List<AiMessage>): Boolean = facts(messages).contains(LONG_WORKOUTS, ignoreCase = true)

    private fun forget(area: String, facts: String): Pair<String, JsonObject>? = injuryLine.findAll(facts)
        .firstOrNull { line -> line.groupValues[2].contains(area, ignoreCase = true) }
        ?.let { FORGET to buildJsonObject { put("ref", it.groupValues[1]) } }

    private fun save(category: String, text: String, extra: JsonObjectBuilder.() -> Unit = {}) = buildJsonObject {
        put("category", category)
        put("text", text.trim().take(TEXT_MAX))
        extra()
    }

    private fun facts(messages: List<AiMessage>): String = (messages.firstOrNull() as? AiMessage.System)?.text.orEmpty()
        .substringAfter(FACTS_OPEN, "")
        .substringBefore(FACTS_CLOSE)
}
