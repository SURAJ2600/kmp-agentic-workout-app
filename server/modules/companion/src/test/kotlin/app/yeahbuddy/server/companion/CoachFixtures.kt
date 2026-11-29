// Test stand-ins for the coach loop: three coach tools over fixed data (the real ones come in S3a), a provider
// wrapper that records every request and can hold or hang a stream, and an access policy that lets every call through.
package app.yeahbuddy.server.companion

import app.yeahbuddy.model.companion.CardStatus
import app.yeahbuddy.model.companion.CompanionStreamEvent
import app.yeahbuddy.model.companion.PlanCardDto
import app.yeahbuddy.model.companion.PlanExerciseDto
import app.yeahbuddy.server.ai.AccessDecision
import app.yeahbuddy.server.ai.AccessPolicy
import app.yeahbuddy.server.ai.AccessRequest
import app.yeahbuddy.server.ai.AccessTicket
import app.yeahbuddy.server.ai.AiMessage
import app.yeahbuddy.server.ai.AiProvider
import app.yeahbuddy.server.ai.AiRequest
import app.yeahbuddy.server.ai.AiTool
import app.yeahbuddy.server.ai.AiToolCall
import app.yeahbuddy.server.ai.FakeAiProvider
import app.yeahbuddy.server.ai.FinishReason
import app.yeahbuddy.server.ai.ProviderEvent
import app.yeahbuddy.server.companion.tools.CoachTool
import app.yeahbuddy.server.companion.tools.ToolContext
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.FlowCollector
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList

/** search_exercises, get_history and propose_workout over fixed data; propose sends the card to the sink. */
class FixtureTools(private val failing: Set<String> = emptySet()) {
    val cards = CopyOnWriteArrayList<PlanCardDto>()

    val all: List<CoachTool> = listOf(
        tool("search_exercises") { args, _ ->
            val tag = args["pplTag"]?.jsonPrimitive?.contentOrNull
            val found = EXERCISES.filter { tag == null || tag == "full_body" || it.second == tag }
            """{"exercises":[${found.joinToString(",") { """{"id":"${it.first}","name":"${it.third}"}""" }}]}"""
        },
        tool("get_history") { _, _ -> """{"unit":"kg","sessions":[{"date":"Mon"},{"date":"Wed"},{"date":"Fri"}]}""" },
        tool("propose_workout") { args, context ->
            val card = PlanCardDto(
                id = "card-${cards.size + 1}",
                title = args.getValue("title").jsonPrimitive.content,
                status = CardStatus.PROPOSED,
                estimatedMinutes = null,
                exercises = args.getValue("exercises").jsonArray.map { it.jsonObject }.map { row ->
                    val id = row.getValue("exerciseId").jsonPrimitive.content
                    PlanExerciseDto(id, EXERCISES.first { it.first == id }.third, 3, 8, 12, 90)
                },
            )
            cards += card
            context.sink.emit(CompanionStreamEvent.Card(card))
            """{"cardId":"${card.id}","shown":true,"cautions":[]}"""
        },
    )

    private fun tool(name: String, run: suspend (JsonObject, ToolContext) -> String) = object : CoachTool {
        override val definition = AiTool(name, "Fixture $name", buildJsonObject { put("type", "object") })

        override suspend fun call(argumentsJson: String, context: ToolContext): String {
            check(name !in failing) { "fixture failure for $argumentsJson" }
            return run(Json.parseToJsonElement(argumentsJson).jsonObject, context)
        }
    }

    companion object {
        /** id, pplTag, name */
        val EXERCISES = listOf(
            Triple("ex-squat", "legs", "Back squat"),
            Triple("ex-lunge", "legs", "Walking lunge"),
            Triple("ex-press", "legs", "Leg press"),
            Triple("ex-calf", "legs", "Calf raise"),
            Triple("ex-rdl", "legs", "Romanian deadlift"),
            Triple("ex-bench", "push", "Bench press"),
            Triple("ex-row", "pull", "Barbell row"),
        )
    }
}

/**
 * The gateway's provider in the coach tests: the scripted fake, plus what a test needs on top. Records every request.
 * [holdAfterFirstText] makes the stream wait after the first text of a reply until the gate opens; [hang] emits one
 * text and then never ends; [echoQuery] makes the first round call search_exercises with the user's words as query.
 */
class RecordingProvider(private val fake: FakeAiProvider) : AiProvider {
    val requests = CopyOnWriteArrayList<AiRequest>()
    var holdAfterFirstText: CompletableDeferred<Unit>? = null
    var hang = false
    var echoQuery: String? = null

    override fun stream(model: String, request: AiRequest, maxOutputTokens: Int): Flow<ProviderEvent> = flow {
        requests += request
        val query = echoQuery
        when {
            hang -> {
                emit(ProviderEvent.Text("Let me think"))
                awaitCancellation()
            }

            query != null && request.messages.last() is AiMessage.User -> {
                val args = buildJsonObject { put("query", query) }.toString()
                emit(ProviderEvent.ToolCalls(listOf(AiToolCall("call_q", "search_exercises", args))))
                emit(ProviderEvent.Done(FinishReason.TOOL_CALLS, 1, 1, null, "fake", null))
            }

            else -> holdable(fake.stream(model, request, maxOutputTokens))
        }
    }

    private suspend fun FlowCollector<ProviderEvent>.holdable(events: Flow<ProviderEvent>) {
        val gate = holdAfterFirstText ?: return emitAll(events)
        var first = true
        events.collect {
            emit(it)
            if (first && it is ProviderEvent.Text) {
                first = false
                gate.await()
            }
        }
    }
}

object AllowAll : AccessPolicy {
    override suspend fun reserve(request: AccessRequest): AccessDecision = AccessDecision.Granted(
        object : AccessTicket {
            override fun creditsFor(costMicros: Long) = 0

            override suspend fun settle(costMicros: Long, aiCallId: UUID) = Unit

            override suspend fun release() = Unit
        },
    )
}
