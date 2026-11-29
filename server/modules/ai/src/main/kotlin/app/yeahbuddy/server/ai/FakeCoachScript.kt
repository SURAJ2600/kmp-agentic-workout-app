// The fake model's coach script (docs/plans/M10-interfaces.md §10), used by FakeAiProvider when a request offers
// tools. It reads only the last message (and the tool call it answers), like a tiny deterministic model:
//   "what did I do last week?"   -> get_history {"days":7} -> "You trained {n} times in the last 7 days."
//   "what should I train today?" -> search_exercises {pplTag, 6} -> propose_workout (first 4) -> "Here's your plan…"
//                                   (a propose_workout result with an "error" -> "I couldn't build that plan…")
//   anything else                -> "Got it. Ask me for today's workout any time."
// M11 memory phrases (FakeCoachMemory) are checked first; a plan for someone who hates long workouts has 3 exercises.
package app.yeahbuddy.server.ai

import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

internal sealed interface FakeReply {
    data class Text(val deltas: List<String>) : FakeReply
    data class Tools(val calls: List<AiToolCall>) : FakeReply
}

internal object FakeCoachScript {
    const val SEARCH = "search_exercises"
    const val PROPOSE = "propose_workout"
    const val HISTORY = "get_history"

    const val SMALL_TALK = "Got it. Ask me for today's workout any time."
    const val NOTHING_FOUND = "I couldn't find exercises for that."
    val PLAN_SHOWN = listOf("Here's your plan. ", "Tap Start ", "when you're ready.")
    const val PLAN_REFUSED = "I couldn't build that plan. Ask me again and I'll pick from the library."

    // History first: "What did I train last week?" is about the past, not a plan.
    private val history = Regex("last week|history|did i", RegexOption.IGNORE_CASE)
    private val training = Regex("train|workout|plan|session|today", RegexOption.IGNORE_CASE)
    private val split = Regex("\\b(push|pull|legs)\\b", RegexOption.IGNORE_CASE)
    private const val FULL_BODY = "full_body"
    private const val SEARCH_LIMIT = 6
    private const val PLAN_SIZE = 4
    private const val SHORT_PLAN_SIZE = 3
    private const val HISTORY_DAYS = 7
    private const val SETS = 3
    private const val REP_MIN = 8
    private const val REP_MAX = 12
    private const val REST_SECONDS = 90

    fun reply(messages: List<AiMessage>): FakeReply = when (val last = messages.lastOrNull()) {
        is AiMessage.User -> FakeCoachMemory.call(last.text, messages)
            ?.let { (name, args) -> call(name, messages.size, args) }
            ?: fromUser(last.text, messages.size)

        is AiMessage.ToolResult -> fromToolResult(last, messages)

        else -> text(SMALL_TALK)
    }

    private fun fromUser(text: String, turn: Int): FakeReply = when {
        history.containsMatchIn(text) -> call(HISTORY, turn) { put("days", HISTORY_DAYS) }

        training.containsMatchIn(text) -> call(SEARCH, turn) {
            put("pplTag", split.find(text)?.value?.lowercase() ?: FULL_BODY)
            put("limit", SEARCH_LIMIT)
        }

        else -> text(SMALL_TALK)
    }

    private fun fromToolResult(result: AiMessage.ToolResult, messages: List<AiMessage>): FakeReply {
        val call = messages.filterIsInstance<AiMessage.Assistant>()
            .flatMap { it.toolCalls }
            .lastOrNull { it.id == result.toolCallId }
        return when (call?.name) {
            SEARCH -> proposeFrom(call, result.text, messages)

            FakeCoachMemory.SAVE, FakeCoachMemory.FORGET ->
                text(FakeCoachMemory.reply(call.name, parse(call.argumentsJson), parse(result.text)) ?: SMALL_TALK)

            PROPOSE -> if (parse(result.text)?.containsKey("error") ==
                true
            ) {
                text(PLAN_REFUSED)
            } else {
                FakeReply.Text(PLAN_SHOWN)
            }

            HISTORY -> text("You trained ${parse(result.text)?.array("sessions")?.size ?: 0} times in the last 7 days.")

            else -> text(SMALL_TALK)
        }
    }

    private fun proposeFrom(search: AiToolCall, resultJson: String, messages: List<AiMessage>): FakeReply {
        val ids = parse(resultJson)?.array("exercises")
            ?.mapNotNull { it.jsonObject["id"]?.jsonPrimitive?.contentOrNull }
            .orEmpty()
        if (ids.isEmpty()) return text(NOTHING_FOUND)
        val tag = parse(search.argumentsJson)?.get("pplTag")?.jsonPrimitive?.contentOrNull ?: FULL_BODY
        val size = if (FakeCoachMemory.wantsShort(messages)) SHORT_PLAN_SIZE else PLAN_SIZE
        return call(PROPOSE, messages.size) {
            put("title", "${tag.replace('_', ' ').replaceFirstChar(Char::uppercase)} day")
            put(
                "exercises",
                buildJsonArray {
                    ids.take(size).forEach { id ->
                        add(
                            buildJsonObject {
                                put("exerciseId", id)
                                put("sets", SETS)
                                put("repMin", REP_MIN)
                                put("repMax", REP_MAX)
                                put("restSeconds", REST_SECONDS)
                            },
                        )
                    }
                },
            )
        }
    }

    private fun call(name: String, turn: Int, args: JsonObjectBuilder.() -> Unit) =
        call(name, turn, buildJsonObject(args))

    private fun call(name: String, turn: Int, args: JsonObject) =
        FakeReply.Tools(listOf(AiToolCall("call_${name}_$turn", name, args.toString())))

    private fun text(reply: String) = FakeReply.Text(listOf(reply))

    private fun parse(json: String): JsonObject? = try {
        Json.parseToJsonElement(json) as? JsonObject
    } catch (_: SerializationException) {
        null
    }

    private fun JsonObject.array(key: String): JsonArray? = get(key) as? JsonArray
}
