// ContextBuilder over a fake source: what the model sees for one turn (plan M10 D9 budgets, §5 #3–#4). The consent
// gate is security-critical: without a current health_ai consent no health data may even be READ (mutation-checked).
package app.yeahbuddy.server.companion

import app.yeahbuddy.server.ai.AiMessage
import app.yeahbuddy.server.companion.context.CoachIdentity
import app.yeahbuddy.server.companion.context.CoachUser
import app.yeahbuddy.server.companion.context.ConsentRequired
import app.yeahbuddy.server.companion.context.ContextBuilder
import app.yeahbuddy.server.companion.context.ContextSource
import app.yeahbuddy.server.companion.context.HistoryMessage
import app.yeahbuddy.server.memory.PromptMemories
import kotlinx.coroutines.test.runTest
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class ContextBuilderTest {

    private class FakeSource(
        var consent: Boolean = true,
        var memories: PromptMemories? = PromptMemories(
            lines = listOf("[m1] injury (knee, left): Sore after running"),
            refs = listOf(KNEE),
        ),
        var history: List<HistoryMessage> = emptyList(),
    ) : ContextSource {
        val healthReads = mutableListOf<String>()
        var historyLimit = -1

        override suspend fun user(uid: String) = CoachUser(
            timezone = "Asia/Kuala_Lumpur",
            units = "lb",
            identity = CoachIdentity("Rex", "You are a practical strength coach.", 3),
        )

        override suspend fun healthConsentCurrent(uid: String) = consent

        override suspend fun profileFacts(uid: String): List<String> {
            healthReads += "profile"
            return listOf("Goal: build muscle")
        }

        override suspend fun memories(uid: String, userText: String): PromptMemories? {
            healthReads += "memories"
            return memories
        }

        override suspend fun recentTraining(uid: String, zone: ZoneId, units: String): String {
            healthReads += "training"
            return """{"unit":"$units","sessions":[{"date":"Mon 23 Nov"}]}"""
        }

        override suspend fun history(uid: String, before: UUID, limit: Int): List<HistoryMessage> {
            historyLimit = limit
            return history.take(limit)
        }
    }

    private companion object {
        val KNEE: UUID = UUID.randomUUID()
    }

    // 23:30 UTC on Tue 24 Nov = already Wed 25 Nov in Kuala Lumpur (UTC+8).
    private val clock = Clock.fixed(Instant.parse("2026-11-24T23:30:00Z"), ZoneOffset.UTC)

    private suspend fun build(source: FakeSource, text: String = "What should I train today?", limit: Int = 20) =
        ContextBuilder(source, clock).build("uid-1", UUID.randomUUID(), text, limit)

    private fun List<AiMessage>.system() = (first() as AiMessage.System).text

    @Test
    fun given_user_when_built_then_rulesFirstThenQuotedNameLocalDateAndUnits() = runTest {
        val context = build(FakeSource())
        val system = context.messages.system()

        assertTrue(system.startsWith("You are the user's AI fitness coach"))
        assertTrue("Your name is \"Rex\"." in system)
        assertTrue("Persona: You are a practical strength coach." in system)
        assertTrue("Today is Wed 25 Nov 2026" in system, system)
        assertTrue("Use lb for weights." in system)
        assertEquals(AiMessage.User("What should I train today?"), context.messages.last())
        assertEquals(ZoneId.of("Asia/Kuala_Lumpur"), context.zone)
        assertEquals(3, context.personaVersion)
        assertTrue((context.messages.first() as AiMessage.System).cache, "the stable system block is the cache prefix")
    }

    @Test
    fun given_coachStyle_when_built_then_itsPromptSetsThePush_andNoToneLine() = runTest {
        val system = build(FakeSource()).messages.system()

        assertTrue("Persona: You are a practical strength coach." in system)
        assertTrue(system.lines().none { it.startsWith("Tone:") }, system)
    }

    @Test
    fun given_currentConsent_when_built_then_factsAndTrainingInDataBlocks_andInjuriesForTools() = runTest {
        val context = build(FakeSource())
        val system = context.messages.system()

        assertTrue(
            "<user_facts>\n- Goal: build muscle\n- [m1] injury (knee, left): Sore after running\n</user_facts>" in
                system,
        )
        assertTrue("<recent_training>\n{\"unit\":\"lb\"" in system)
        assertEquals(listOf(KNEE), context.memoryRefs) // m1 -> the knee memory, for the memory tools
    }

    @Test
    fun given_noCurrentConsent_when_built_then_consentRequired_andNoHealthDataRead() = runTest {
        val source = FakeSource(consent = false)

        assertFailsWith<ConsentRequired> { build(source) } // the turn ends; it never runs without the facts

        assertEquals(emptyList(), source.healthReads)
    }

    @Test
    fun given_currentConsent_when_built_then_consentedForTheTools() = runTest {
        assertTrue(build(FakeSource()).consented)
    }

    @Test
    fun given_consentWithdrawnBeforeMemoriesRead_when_built_then_consentRequired() = runTest {
        val source = FakeSource(memories = null) // MemoryStore saw no current consent in its own transaction

        assertFailsWith<ConsentRequired> { build(source) } // the turn ends instead of running without the facts
    }

    @Test
    fun given_longHistory_when_built_then_newestWithinBudgetInTimeOrder() = runTest {
        // Newest first from the source: m0 is the newest. Each is ~1,000 tokens, so only 2 fit in 2,500.
        val history = List(6) { i -> HistoryMessage(fromUser = i % 2 == 1, text = "m$i " + "y".repeat(3_990)) }

        val messages = build(FakeSource(history = history), limit = 20).messages

        val middle = messages.drop(1).dropLast(1)
        assertEquals(listOf("m1", "m0"), middle.map { it.text().substringBefore(' ') })
        assertTrue(middle[0] is AiMessage.User && middle[1] is AiMessage.Assistant)
    }

    @Test
    fun given_historyLimit_when_built_then_passedToSourceAndRespected() = runTest {
        val source = FakeSource(history = List(30) { HistoryMessage(it % 2 == 0, "short $it") })

        val messages = build(source, limit = 4).messages

        assertEquals(4, source.historyLimit)
        assertEquals(1 + 4 + 1, messages.size)
        assertEquals("short 3", messages[1].text()) // oldest of the four first
    }

    private fun AiMessage.text(): String = when (this) {
        is AiMessage.User -> text
        is AiMessage.Assistant -> text.orEmpty()
        is AiMessage.System -> text
        is AiMessage.ToolResult -> text
    }
}
