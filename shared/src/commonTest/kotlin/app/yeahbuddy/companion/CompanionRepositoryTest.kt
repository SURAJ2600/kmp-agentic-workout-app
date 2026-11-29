// The companion repository over a fake API (M10 contract §1–§4): send() turns every way a turn can end into exactly
// one Done or Error, and the companion is cached per user for the offline header.
package app.yeahbuddy.companion

import app.yeahbuddy.model.account.CompanionDto
import app.yeahbuddy.model.companion.CardDto
import app.yeahbuddy.model.companion.CompanionStreamEvent
import app.yeahbuddy.model.companion.MessageStatus
import app.yeahbuddy.model.companion.SendMessageRequest
import app.yeahbuddy.network.ApiResult
import app.yeahbuddy.testing.CompanionFixtures.planCard
import app.yeahbuddy.testing.FakeCompanionServer
import app.yeahbuddy.testing.FakeCompanionServer.Companion.json
import app.yeahbuddy.testing.FakeCompanionServer.Companion.sse
import app.yeahbuddy.testing.FakeCompanionServer.Reply
import app.yeahbuddy.testing.TestClock
import com.russhwolf.settings.MapSettings
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.time.Duration.Companion.seconds

class CompanionRepositoryTest {
    private val server = FakeCompanionServer()
    private val settings = MapSettings()
    private val clock = TestClock()
    private var uid: String? = "u1"
    private val repo = CompanionRepository(server.api(), settings, { uid }, clock)
    private val request = SendMessageRequest(id = "m1", content = "What should I train today?")

    private val done = CompanionStreamEvent.Done("r1", 0, MessageStatus.COMPLETE)

    // "kind" is left out: ApiClient never sends defaults, and the server's (shared) DTO defaults it to "chat".
    @Test
    fun given_aReply_when_sent_then_theEventsArriveInOrder_andTheRequestIsTheContractBody() = runTest {
        val card = CompanionStreamEvent.Card(planCard("c1"))
        server.on(
            ROUTE,
            sse(CompanionStreamEvent.Delta("Here's "), card, CompanionStreamEvent.Delta("your plan."), done),
        )

        val events = repo.send(request).toList()

        assertEquals(
            listOf(CompanionStreamEvent.Delta("Here's "), card, CompanionStreamEvent.Delta("your plan."), done),
            events,
        )
        assertEquals(
            """{"id":"m1","content":"What should I train today?"}""",
            server.bodiesOf(ROUTE).single(),
        )
    }

    @Test
    fun given_unknownEventsAndCards_when_sent_then_eventsAreSkipped_andCardsComeAsUnknown() = runTest {
        server.on(
            ROUTE,
            Reply.Sse(
                emptyList(),
                raw =
                "event: mood\ndata: {}\n\nevent: card\ndata: {\"card\":{\"type\":\"poll\"}}\n\n" +
                    "event: done\ndata: {\"messageId\":\"r1\",\"creditsCharged\":0,\"status\":\"complete\"}\n\n",
            ),
        )

        val events = repo.send(request).toList()

        val unknown = CardDto.Unknown(JsonObject(mapOf("type" to JsonPrimitive("poll"))))
        assertEquals(listOf(CompanionStreamEvent.Card(unknown), done), events)
    }

    @Test
    fun given_anErrorStatusBeforeTheStream_when_sent_then_oneErrorWithTheCode_andRetryAfterAsResetsAt() = runTest {
        server.on(ROUTE, json(HttpStatusCode.TooManyRequests, CompanionErrorCode.RATE_LIMITED, retryAfter = 30))

        val error = assertIs<CompanionStreamEvent.Error>(repo.send(request).toList().single())

        assertEquals(CompanionErrorCode.RATE_LIMITED, error.code)
        assertEquals(clock.now() + 30.seconds, error.resetsAt)
    }

    @Test
    fun given_noConnection_when_sent_then_offline() = runTest {
        server.on(ROUTE, Reply.Offline)

        assertEquals(
            CompanionErrorCode.OFFLINE,
            assertIs<CompanionStreamEvent.Error>(repo.send(request).toList().single()).code,
        )
    }

    @Test
    fun given_theConnectionDropsMidStream_when_sent_then_theTextSoFar_thenStreamLost() = runTest {
        server.on(ROUTE, Reply.Broken(listOf(CompanionStreamEvent.Delta("Here"))))

        val events = repo.send(request).toList()

        assertEquals(CompanionStreamEvent.Delta("Here"), events.first())
        assertEquals(CompanionErrorCode.STREAM_LOST, assertIs<CompanionStreamEvent.Error>(events.last()).code)
        assertEquals(2, events.size)
    }

    @Test
    fun given_aStreamThatEndsWithoutDone_when_sent_then_streamLost() = runTest {
        server.on(ROUTE, sse(CompanionStreamEvent.Delta("Here")))

        val events = repo.send(request).toList()

        assertEquals(CompanionErrorCode.STREAM_LOST, assertIs<CompanionStreamEvent.Error>(events.last()).code)
    }

    @Test
    fun given_eventsAfterTheTerminalOne_when_sent_then_theyAreIgnored() = runTest {
        server.on(ROUTE, sse(done, CompanionStreamEvent.Delta("late")))

        assertEquals(listOf<CompanionStreamEvent>(done), repo.send(request).toList())
    }

    @Test
    fun given_noCompanionYet_when_read_then_okNull() = runTest {
        assertEquals(ApiResult.Ok(null), repo.companion())
        assertNull(repo.cachedCompanion())
    }

    @Test
    fun given_aCompanion_when_read_then_cachedForThisUserOnly_withItsPersonaName() = runTest {
        val rex = CompanionDto("Rex", "🦖", "p-coach", 50)
        server.companion = rex
        repo.personas()

        assertEquals(ApiResult.Ok(rex), repo.companion())
        assertEquals(rex, repo.cachedCompanion())
        assertEquals("Real coach", repo.cachedPersonaName())

        uid = "someone-else"
        assertNull(repo.cachedCompanion())
    }

    @Test
    fun given_aNewAppRun_when_theCompanionIsReadBeforeThePersonas_then_thePersonaNameStays() = runTest {
        server.companion = CompanionDto("Rex", "🦖", "p-coach", 50)
        repo.personas()
        repo.companion()
        val nextRun = CompanionRepository(server.api(), settings, { uid }, clock) // personas not read yet

        nextRun.companion()

        assertEquals("Real coach", nextRun.cachedPersonaName())
    }

    @Test
    fun given_anotherPersonaChosen_when_cachedWithoutPersonas_then_noStaleName() = runTest {
        server.companion = CompanionDto("Rex", "🦖", "p-coach", 50)
        repo.personas()
        repo.companion()
        server.companion = CompanionDto("Rex", "🦖", "p-teacher", 50)
        val nextRun = CompanionRepository(server.api(), settings, { uid }, clock)

        nextRun.companion()

        assertNull(nextRun.cachedPersonaName())
    }

    @Test
    fun given_aCompanionCachedWithoutItsStyleName_when_personasRead_then_theNameIsCached() = runTest {
        server.companion = CompanionDto("Rex", "🦖", "p-coach", 50)
        repo.companion() // a fresh install: the personas weren't read yet
        assertNull(repo.cachedPersonaName())

        repo.personas()

        assertEquals("Real coach", repo.cachedPersonaName())
    }

    @Test
    fun given_personasReadOnce_when_askedAgain_then_noSecondRequest() = runTest {
        repo.personas()
        repo.personas()

        assertEquals(1, server.routes().count { it == "GET /v1/companion/personas" })
    }

    private companion object {
        const val ROUTE = "POST /v1/companion/messages"
    }
}
