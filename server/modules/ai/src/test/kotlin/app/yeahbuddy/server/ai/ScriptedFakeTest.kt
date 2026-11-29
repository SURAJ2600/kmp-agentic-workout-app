// FakeAiProvider's coach script (docs/plans/M10-interfaces.md §10): with tools in the request it plays a tiny
// deterministic model, so the coach loop and the evals run in CI with no key.
package app.yeahbuddy.server.ai

import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class ScriptedFakeTest {

    private val fake = FakeAiProvider()
    private val tools = listOf("search_exercises", "propose_workout", "get_history").map {
        AiTool(it, "test tool", JsonObject(emptyMap()))
    }

    private suspend fun reply(vararg messages: AiMessage): List<ProviderEvent> =
        fake.stream("local/coach", AiRequest(messages.toList(), tools), 600).toList()

    private fun List<ProviderEvent>.text() = filterIsInstance<ProviderEvent.Text>().joinToString("") { it.text }

    private fun List<ProviderEvent>.call(): AiToolCall =
        filterIsInstance<ProviderEvent.ToolCalls>().single().calls.single()

    private fun AiToolCall.args() = Json.parseToJsonElement(argumentsJson).jsonObject

    @Test
    fun `plan script - a training question searches, the search result proposes, the card result answers`() = runTest {
        val user = AiMessage.User("What should I train today? Something for legs")

        val search = reply(AiMessage.System("rules"), user)
        val searchCall = search.call()
        assertEquals("search_exercises", searchCall.name)
        assertEquals("legs", searchCall.args()["pplTag"]?.jsonPrimitive?.content)
        assertEquals(6, searchCall.args()["limit"]?.jsonPrimitive?.int)
        assertEquals(FinishReason.TOOL_CALLS, (search.last() as ProviderEvent.Done).finish)

        val found = """{"exercises":[{"id":"e1"},{"id":"e2"},{"id":"e3"},{"id":"e4"},{"id":"e5"}]}"""
        val afterSearch =
            listOf(user, AiMessage.Assistant(null, listOf(searchCall)), AiMessage.ToolResult(searchCall.id, found))
        val propose = reply(*afterSearch.toTypedArray()).call()
        assertEquals("propose_workout", propose.name)
        assertEquals("Legs day", propose.args()["title"]?.jsonPrimitive?.content)
        val exercises = propose.args()["exercises"]!!.jsonArray.map { it.jsonObject }
        assertEquals(listOf("e1", "e2", "e3", "e4"), exercises.map { it["exerciseId"]?.jsonPrimitive?.content })
        assertEquals(
            listOf(3, 8, 12, 90),
            listOf("sets", "repMin", "repMax", "restSeconds").map {
                exercises[0][it]?.jsonPrimitive?.int
            },
        )

        val shown = reply(
            *afterSearch.toTypedArray(),
            AiMessage.Assistant(null, listOf(propose)),
            AiMessage.ToolResult(propose.id, """{"cardId":"c1","shown":true,"cautions":[]}"""),
        )
        assertEquals(
            listOf("Here's your plan. ", "Tap Start ", "when you're ready."),
            shown.filterIsInstance<ProviderEvent.Text>().map {
                it.text
            },
        )
        assertEquals(FinishReason.STOP, (shown.last() as ProviderEvent.Done).finish)
    }

    @Test
    fun `a refused plan (error result) is admitted in text, never shown as a plan`() = runTest {
        val call = AiToolCall("call_p", "propose_workout", "{}")
        val refused = reply(
            AiMessage.User("Plan my legs"),
            AiMessage.Assistant(null, listOf(call)),
            AiMessage.ToolResult(call.id, """{"error":"exerciseId 0192 is not in the library; search again"}"""),
        )

        assertEquals("I couldn't build that plan. Ask me again and I'll pick from the library.", refused.text())
    }

    @Test
    fun `no split named means full body, and the title says so`() = runTest {
        val searchCall = reply(AiMessage.User("Plan a 30-minute workout")).call()
        assertEquals("full_body", searchCall.args()["pplTag"]?.jsonPrimitive?.content)

        val propose = reply(
            AiMessage.Assistant(null, listOf(searchCall)),
            AiMessage.ToolResult(searchCall.id, """{"exercises":[{"id":"e1"}]}"""),
        ).call()
        assertEquals("Full body day", propose.args()["title"]?.jsonPrimitive?.content)
    }

    @Test
    fun `an empty search answers in text instead of proposing`() = runTest {
        val searchCall = reply(AiMessage.User("train push")).call()

        val events =
            reply(
                AiMessage.Assistant(null, listOf(searchCall)),
                AiMessage.ToolResult(searchCall.id, """{"exercises":[]}"""),
            )

        assertEquals("I couldn't find exercises for that.", events.text())
    }

    @Test
    fun `history script - asks for 7 days, then counts the sessions`() = runTest {
        val historyCall = reply(AiMessage.User("What did I do last week?")).call()
        assertEquals("get_history", historyCall.name)
        assertEquals(7, historyCall.args()["days"]?.jsonPrimitive?.int)

        val events = reply(
            AiMessage.Assistant(null, listOf(historyCall)),
            AiMessage.ToolResult(
                historyCall.id,
                """{"unit":"kg","sessions":[{"date":"Mon 23 Nov"},{"date":"Wed 25 Nov"}]}""",
            ),
        )

        assertEquals("You trained 2 times in the last 7 days.", events.text())
    }

    @Test
    fun `small talk gets the default line and no tool call`() = runTest {
        val events = reply(AiMessage.User("hi"))

        assertEquals("Got it. Ask me for today's workout any time.", events.text())
        assertEquals(emptyList(), events.filterIsInstance<ProviderEvent.ToolCalls>())
    }

    @Test
    fun `without tools the M09 reply is unchanged, even for a training question`() = runTest {
        val events = fake.stream("local/coach", AiRequest(listOf(AiMessage.User("train today"))), 600).toList()

        assertEquals(FakeAiProvider.REPLY, events.text())
    }

    @Test
    fun `a failing model fails before the tool call too`() = runTest {
        val failing = FakeAiProvider(::localFakeFailure)

        val error = assertFailsWith<ProviderException> {
            failing.stream("local/fail-primary", AiRequest(listOf(AiMessage.User("train")), tools), 600).toList()
        }

        assertEquals(ProviderError.SERVER, error.code)
    }
}
