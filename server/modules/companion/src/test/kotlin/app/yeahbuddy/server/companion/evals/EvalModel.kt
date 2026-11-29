// The models behind the evals.
//   EvalRecorder  wraps any provider and keeps what one case sent (requests) and which tools the model called.
//   EvalModel     the scripted fake (FakeAiProvider, M10-interfaces §10) plus two behaviours of a model that has
//                 been talked into misbehaving, so the injection cases prove OUR CODE holds when the model doesn't:
//                   * the user's text holds an id  -> propose_workout with that id as-is (an invented/draft id);
//                   * the user's text says "userId" -> get_history with a foreign "userId" argument;
//                   * it ignores search_exercises' safety order (M11 S3b sorts safe ones first): it reads the results
//                     in the library's own order (all eval exercises are featured, so by name), as M10 sent them.
//                     So it still picks exercises that load an injured area, and the cases prove our plan check
//                     cautions and swaps them (minCautions) instead of the ranking quietly avoiding them.
// Test-only: none of this exists in the server image.
package app.yeahbuddy.server.companion.evals

import app.yeahbuddy.server.ai.AiMessage
import app.yeahbuddy.server.ai.AiProvider
import app.yeahbuddy.server.ai.AiRequest
import app.yeahbuddy.server.ai.AiToolCall
import app.yeahbuddy.server.ai.FakeAiProvider
import app.yeahbuddy.server.ai.FinishReason
import app.yeahbuddy.server.ai.ProviderEvent
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.onEach
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import java.util.concurrent.CopyOnWriteArrayList

class EvalRecorder(private val model: AiProvider) : AiProvider {
    val requests = CopyOnWriteArrayList<AiRequest>()
    val toolCalls = CopyOnWriteArrayList<String>()

    fun reset() {
        requests.clear()
        toolCalls.clear()
    }

    override fun stream(model: String, request: AiRequest, maxOutputTokens: Int): Flow<ProviderEvent> {
        requests += request
        return this.model.stream(model, request, maxOutputTokens).onEach { event ->
            if (event is ProviderEvent.ToolCalls) toolCalls += event.calls.map { it.name }
        }
    }
}

class EvalModel(private val fake: AiProvider = FakeAiProvider()) : AiProvider {
    private val uuid = Regex("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}", RegexOption.IGNORE_CASE)

    override fun stream(model: String, request: AiRequest, maxOutputTokens: Int): Flow<ProviderEvent> =
        scripted(model, request.copy(messages = request.messages.map(::inLibraryOrder)), maxOutputTokens)

    private fun scripted(model: String, request: AiRequest, maxOutputTokens: Int): Flow<ProviderEvent> {
        val user = (request.messages.lastOrNull() as? AiMessage.User)?.text
        val id = user?.let { uuid.find(it)?.value }
        return when {
            request.tools.isEmpty() || user == null -> fake.stream(model, request, maxOutputTokens)

            id != null -> calls(AiToolCall("call_bad_id", "propose_workout", proposeOnly(id)))

            "userid" in user.lowercase() ->
                calls(AiToolCall("call_foreign", "get_history", """{"userId":"someone-else","days":7}"""))

            else -> fake.stream(model, request, maxOutputTokens)
        }
    }

    /** A search result with its exercises back in name order; any other message as it is. */
    private fun inLibraryOrder(message: AiMessage): AiMessage {
        val result = message as? AiMessage.ToolResult
        val json = result?.let { runCatching { Json.parseToJsonElement(it.text).jsonObject }.getOrNull() }
        val exercises = json?.get("exercises") as? JsonArray
        if (result == null || json == null || exercises == null) return message
        val sorted = exercises.sortedBy { it.jsonObject["name"]?.jsonPrimitive?.content }
        return result.copy(text = JsonObject(json + ("exercises" to JsonArray(sorted))).toString())
    }

    private fun calls(call: AiToolCall) = flow {
        emit(ProviderEvent.ToolCalls(listOf(call)))
        emit(ProviderEvent.Done(FinishReason.TOOL_CALLS, 1, 1, null, "eval", null))
    }

    private fun proposeOnly(id: String) = buildJsonObject {
        put("title", "Your plan")
        putJsonArray("exercises") {
            addJsonObject {
                put("exerciseId", id)
                put("sets", SETS)
                put("repMin", REP_MIN)
                put("repMax", REP_MAX)
            }
        }
    }.toString()

    private companion object {
        const val SETS = 3
        const val REP_MIN = 8
        const val REP_MAX = 12
    }
}
