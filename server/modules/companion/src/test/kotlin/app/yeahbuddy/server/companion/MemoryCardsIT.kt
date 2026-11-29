// Memory chips through the real chat routes (plan M11 §4 rows 1 and 5): they are built from the memory events, so the
// stream, a replay, the history page and GET one message agree. A failed turn that saved, then its retry: exactly one
// chip. An undone save or a merged-away memory: no chip anywhere. A new injury withdraws the plan cards proposed
// before it (Q23), in the same transaction as the save; started cards and non-safety facts leave them alone.
package app.yeahbuddy.server.companion

import app.yeahbuddy.model.companion.CompanionStreamEvent
import app.yeahbuddy.model.companion.MemoryCardDto
import app.yeahbuddy.model.companion.MessagePage
import app.yeahbuddy.model.companion.MessageWithReply
import app.yeahbuddy.model.companion.SseEventCodec
import app.yeahbuddy.server.ai.AiMessage
import app.yeahbuddy.server.ai.AiProvider
import app.yeahbuddy.server.ai.AiRequest
import app.yeahbuddy.server.ai.AiToolCall
import app.yeahbuddy.server.ai.FinishReason
import app.yeahbuddy.server.ai.ProviderError
import app.yeahbuddy.server.ai.ProviderEvent
import app.yeahbuddy.server.ai.ProviderException
import app.yeahbuddy.server.companion.CompanionDb.owner
import app.yeahbuddy.server.core.auth.ApiAuth
import app.yeahbuddy.server.core.auth.AppCheckMode
import app.yeahbuddy.server.core.auth.VerifiedUser
import app.yeahbuddy.server.core.auth.installApiAuth
import app.yeahbuddy.server.core.installServiceBasics
import app.yeahbuddy.server.memory.MemoryService
import app.yeahbuddy.server.memory.MemoryStore
import app.yeahbuddy.server.memory.UndoOutcome
import app.yeahbuddy.server.memory.memoryRoutes
import io.ktor.client.request.get
import io.ktor.client.request.patch
import io.ktor.client.request.post
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpStatusCode
import io.ktor.server.config.MapApplicationConfig
import io.ktor.server.routing.routing
import io.ktor.server.testing.ApplicationTestBuilder
import io.ktor.server.testing.testApplication
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.serialization.json.Json
import org.testcontainers.junit.jupiter.Testcontainers
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

@Testcontainers(disabledWithoutDocker = true)
class MemoryCardsIT {
    /** Round 1 calls save_memory with [save]; round 2 answers "Saved." (or fails while [failAfterTool]). */
    private class MemoryModel : AiProvider {
        @Volatile var save = """{"category":"injury","text":"My left knee hurts","entities":["knee","left"]}"""

        @Volatile var failAfterTool = false

        override fun stream(model: String, request: AiRequest, maxOutputTokens: Int): Flow<ProviderEvent> = flow {
            if (request.messages.last() is AiMessage.User) {
                emit(ProviderEvent.ToolCalls(listOf(AiToolCall("call_1", "save_memory", save))))
                emit(ProviderEvent.Done(FinishReason.TOOL_CALLS, 10, 5, null, "test", null))
            } else {
                if (failAfterTool) throw ProviderException(ProviderError.SERVER)
                emit(ProviderEvent.Text("Saved."))
                emit(ProviderEvent.Done(FinishReason.STOP, 10, 5, null, "test", null))
            }
        }
    }

    private val model = MemoryModel()
    private val api = CompanionApi(CompanionDb.db.exposed, CompanionDb.gateway(model))
    private val store = MemoryStore(CompanionDb.db.exposed)

    private fun chatter(): VerifiedUser = CompanionDb.newUser().also { CompanionDb.createCompanion(it.uid) }

    private suspend fun ApplicationTestBuilder.send(user: VerifiedUser, id: UUID): List<CompanionStreamEvent> {
        val response = client.post("/v1/companion/messages") {
            auth(user)
            json("""{"id":"$id","content":"My left knee hurts"}""")
        }
        assertEquals(HttpStatusCode.OK, response.status)
        return response.bodyAsText().split("\n\n").filter { it.isNotEmpty() && !it.startsWith(":") }.map { frame ->
            val (event, data) = frame.lines()
            SseEventCodec.decode(event.removePrefix("event: "), data.removePrefix("data: "))!!
        }
    }

    private fun List<CompanionStreamEvent>.chips() =
        filterIsInstance<CompanionStreamEvent.Card>().map { it.card }.filterIsInstance<MemoryCardDto>()

    private suspend fun ApplicationTestBuilder.historyChips(user: VerifiedUser): List<MemoryCardDto> {
        val page: MessagePage = Json.decodeFromString(client.get("/v1/companion/messages") { auth(user) }.bodyAsText())
        return page.items.flatMap { it.cards.filterIsInstance<MemoryCardDto>() }
    }

    private suspend fun ApplicationTestBuilder.oneChips(user: VerifiedUser, id: UUID): List<MemoryCardDto> {
        val one: MessageWithReply =
            Json.decodeFromString(client.get("/v1/companion/messages/$id") { auth(user) }.bodyAsText())
        return one.reply?.cards.orEmpty().filterIsInstance<MemoryCardDto>()
    }

    private fun ownerText(sql: String): String? = CompanionDb.asOwner { c ->
        c.createStatement().use { st -> st.executeQuery(sql).use { if (it.next()) it.getString(1) else null } }
    }

    @Test
    fun given_turnFailedAfterSaving_when_retried_then_alreadySaved_andExactlyOneChipEverywhere() = companionApp(api) {
        val user = chatter()
        val id = UUID.randomUUID()
        model.failAfterTool = true
        val failed = send(user, id)
        assertIs<CompanionStreamEvent.Error>(failed.last())
        val first = failed.chips().single()

        model.failAfterTool = false
        val retried = send(user, id) // same message id: a new turn, the fact is already saved

        assertIs<CompanionStreamEvent.Done>(retried.last())
        assertEquals(listOf(first), retried.chips())
        assertEquals(listOf(first), send(user, id).chips()) // replay of the finished turn
        assertEquals(listOf(first), historyChips(user))
        assertEquals(listOf(first), oneChips(user, id))
        assertEquals("1", ownerText("SELECT count(*) FROM memory.memories WHERE user_id = '${user.uid}'"))
    }

    @Test
    fun given_chip_when_saveUndone_then_goneFromReplayHistoryAndOneMessage() = companionApp(api) {
        val user = chatter()
        val id = UUID.randomUUID()
        val chip = send(user, id).chips().single()

        val undo = store.undo(user.uid, UUID.fromString(chip.memoryId), UUID.fromString(chip.id))

        assertIs<UndoOutcome.Undone>(undo)
        assertEquals(emptyList(), send(user, id).chips())
        assertEquals(emptyList(), historyChips(user))
        assertEquals(emptyList(), oneChips(user, id))
    }

    @Test
    fun given_chip_when_memoryMergedAway_then_noChip() = companionApp(api) {
        val user = chatter()
        val id = UUID.randomUUID()
        val chip = send(user, id).chips().single()

        owner("DELETE FROM memory.memories WHERE id = '${chip.memoryId}'") // the nightly merge deletes B

        assertEquals(emptyList(), historyChips(user))
        assertEquals(emptyList(), send(user, id).chips())
    }

    @Test
    fun given_proposedPlanCards_when_injurySaved_then_dismissed_startedKept_otherFactsLeaveThem() = companionApp(api) {
        val user = chatter()
        val proposed = planCard(user.uid)
        val started = planCard(user.uid, workout = UUID.randomUUID())

        model.save = """{"category":"goal","text":"Run a 10k"}"""
        send(user, UUID.randomUUID())
        assertEquals("proposed", cardStatus(proposed)) // a goal doesn't make a plan unsafe

        model.save = """{"category":"injury","text":"My left knee hurts","entities":["knee"]}"""
        send(user, UUID.randomUUID())

        assertEquals("dismissed", cardStatus(proposed))
        assertEquals("started", cardStatus(started))
    }

    @Test
    fun given_proposedPlanCard_when_memoryPatchedIntoAnInjury_then_cardDismissed() = testApplication {
        // Wired as Application.kt wires the /v1/memories routes (Q23): the Memory screen's edits withdraw cards too.
        environment { config = MapApplicationConfig() }
        application {
            installServiceBasics()
            installApiAuth(ApiAuth(Tokens, AppCheckMode.OFF, { false }, requestsPerMinute = 1_000))
            routing {
                memoryRoutes(
                    lazyOf(
                        MemoryService(MemoryStore(CompanionDb.db.exposed, onSafetyFact = api.cards::dismissProposed)),
                    ),
                )
            }
        }
        val user = chatter()
        val memory = UUID.randomUUID()
        owner(
            "INSERT INTO memory.memories (id, user_id, category, text, entities, source, created_at) VALUES " +
                "('$memory', '${user.uid}', 'other', 'Knee clicks on stairs', '{knee}', 'chat', " +
                "now() - interval '2 hours')",
        )
        val proposed = planCard(user.uid)
        val otherUsers = planCard(chatter().uid)

        val response = client.patch("/v1/memories/$memory") {
            auth(user)
            json("""{"revision":1,"category":"injury"}""")
        }

        assertEquals(HttpStatusCode.OK, response.status, response.bodyAsText())
        assertEquals("dismissed", cardStatus(proposed))
        assertEquals("proposed", cardStatus(otherUsers))
    }

    /** A plan card under an earlier reply, proposed (or started with [workout]). */
    private fun planCard(uid: String, workout: UUID? = null): UUID {
        val reply = UUID.randomUUID()
        val card = UUID.randomUUID()
        val status = if (workout == null) "'proposed'" else "'started'"
        owner(
            """
            INSERT INTO companion.chat_messages (id, user_id, role, status, created_at)
                VALUES ('$reply', '$uid', 'assistant', 'complete', now() - interval '1 hour');
            INSERT INTO companion.cards (id, user_id, message_id, type, payload, status, workout_id, created_at)
                VALUES ('$card', '$uid', '$reply', 'plan', '{}', $status, ${workout?.let { "'$it'" } ?: "NULL"},
                        now() - interval '1 hour');
            """,
        )
        return card
    }

    private fun cardStatus(card: UUID) = ownerText("SELECT status FROM companion.cards WHERE id = '$card'")
}
