// M17 S4 "Reset companion" over a fake API in virtual time: the repository call (body, Idempotency-Key, cache), the
// setup screen's row and 3-choice alert, and what the gate and an open chat do after a reset here or on another
// phone (the server's empty history replaces the chat; nothing old stays, no late reply or banner). Phone B learns
// of the reset from a 404 on the companion or a 409 companion_required on a send.
package app.yeahbuddy.companion

import app.yeahbuddy.model.account.AuthProvider
import app.yeahbuddy.model.account.CompanionDto
import app.yeahbuddy.model.companion.CompanionStreamEvent
import app.yeahbuddy.model.companion.MessagePage
import app.yeahbuddy.network.ApiResult
import app.yeahbuddy.profile.HealthConsentState
import app.yeahbuddy.session.SessionState
import app.yeahbuddy.testing.FakeCompanionServer
import app.yeahbuddy.testing.FakeCompanionServer.Companion.json
import app.yeahbuddy.testing.FakeCompanionServer.Companion.message
import app.yeahbuddy.testing.FakeCompanionServer.Reply
import app.yeahbuddy.testing.SequentialIds
import app.yeahbuddy.testing.TestClock
import com.russhwolf.settings.MapSettings
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CompanionResetTest {
    private val rex = CompanionDto("Rex", "🦖", "p-coach")
    private val server = FakeCompanionServer().apply { companion = rex }
    private val settings = MapSettings()

    private fun TestScope.repo() =
        CompanionRepository(server.api(), settings, { "u1" }, TestClock(scheduler = testScheduler), SequentialIds("k"))

    /** The repository after the companion was read once (cached, like a phone that opened the chat). */
    private fun TestScope.cachedRepo() = repo().also { repo ->
        backgroundScope.launch { repo.companion() }
        runCurrent()
        assertNotNull(repo.cachedCompanion())
    }

    // ---- repository ----

    @Test
    fun given_aCompanion_when_reset_then_theContractBodyAndAKey_theCacheForgotten_andResetsTicks() = runTest {
        val repo = cachedRepo()

        val result = repo.reset(deleteMemory = true)

        assertIs<ApiResult.Ok<Unit>>(result)
        assertEquals("""{"deleteMemory":true}""", server.bodiesOf(RESET).single())
        assertEquals(listOf("k-1"), server.idempotencyKeys.toList())
        assertNull(repo.cachedCompanion())
        assertEquals(1, repo.resets.value)
    }

    @Test
    fun given_resetFails_when_reset_then_theCacheStays_andNothingTicks() = runTest {
        server.on(RESET, Reply.Offline)
        val repo = cachedRepo()

        assertIs<ApiResult.Failure>(repo.reset(deleteMemory = false))

        assertEquals(rex, repo.cachedCompanion())
        assertEquals(0, repo.resets.value)
    }

    @Test
    fun given_resetOnAnotherPhone_when_thisOneReadsTheCompanion_then_forgotten_andResetsTicksOnce() = runTest {
        val repo = cachedRepo()
        server.companion = null // phone A reset it

        backgroundScope.launch { repo.companion() }
        runCurrent()
        backgroundScope.launch { repo.companion() } // still none: nothing more to drop
        runCurrent()

        assertNull(repo.cachedCompanion())
        assertEquals(1, repo.resets.value)
    }

    // ---- setup screen ----

    private val events = mutableListOf<SetupEvent>()

    private fun TestScope.setup(repo: CompanionRepository) = CompanionSetupStore(repo, backgroundScope).also { store ->
        backgroundScope.launch { store.events.collect { events += it } }
        runCurrent()
    }

    @Test
    fun given_firstSetup_when_opened_then_noResetRow() = runTest {
        server.companion = null

        val store = setup(repo())
        store.onResetAlert(open = true)

        assertFalse(store.state.value.canReset)
        assertFalse(store.state.value.confirmingReset)
    }

    @Test
    fun given_editingRex_when_resetTappedThenCancelled_then_theAlertOpensWithHisName_andCloses() = runTest {
        val store = setup(cachedRepo())
        store.onName("Bolt") // the title keeps the saved name
        assertTrue(store.state.value.canReset)

        store.onResetAlert(open = true)
        assertTrue(store.state.value.confirmingReset)
        assertEquals("Reset Rex?", store.state.value.resetTitle)
        store.onResetAlert(open = false)

        assertFalse(store.state.value.confirmingReset)
        assertEquals(emptyList(), server.bodiesOf(RESET))
    }

    @Test
    fun given_theAlert_when_resetKeepingMemory_then_sentOnce_andTheScreenCloses() = runTest {
        val store = setup(cachedRepo())
        store.onResetAlert(open = true)

        store.reset(deleteMemory = false)
        store.reset(deleteMemory = false) // a double tap while busy
        runCurrent()

        assertEquals(listOf("""{}"""), server.bodiesOf(RESET)) // false is the default: not sent
        assertEquals(listOf<SetupEvent>(SetupEvent.Reset), events)
        assertFalse(store.state.value.confirmingReset)
    }

    @Test
    fun given_resetFails_when_tapped_then_theErrorShows_andTheScreenStays() = runTest {
        server.on(RESET, json(HttpStatusCode.ServiceUnavailable, "internal"))
        val store = setup(cachedRepo())

        store.reset(deleteMemory = true)
        runCurrent()

        assertEquals(CompanionText.RESET_FAILED, store.state.value.error)
        assertTrue(store.state.value.canReset)
        assertEquals(emptyList(), events)
    }

    // ---- what the Companion tab shows afterwards ----

    @Test
    fun given_theChatIsReady_when_resetFromProfile_then_theGateOpensSetup() = runTest {
        val repo = cachedRepo()
        val gate = CompanionGateStore(
            repo,
            MutableStateFlow(
                SessionState.Ready("u1", isGuest = false, email = "a@b.c", provider = AuthProvider.PASSWORD),
            ),
            MutableStateFlow(HealthConsentState.GRANTED),
            scope = backgroundScope,
        )
        runCurrent()
        assertEquals(CompanionGate.Ready, gate.state.value)

        backgroundScope.launch { repo.reset(deleteMemory = false) }
        runCurrent()

        assertEquals(CompanionGate.NeedsSetup, gate.state.value)
    }

    private fun TestScope.chat(repo: CompanionRepository) = CompanionChatStore(
        repo = repo,
        startPlan = {},
        cardStarts = emptyFlow(),
        weights = { _, _ -> null },
        ids = SequentialIds("m"),
        clock = TestClock(scheduler = testScheduler),
        scope = backgroundScope,
    ).also { runCurrent() }

    @Test
    fun given_anOpenChat_when_resetOnAnotherPhone_then_theEmptyHistoryReplacesIt_andTheOldChatIsGone() = runTest {
        server.history = MessagePage(
            listOf(
                message("r1", "assistant", "Easy on the legs", "complete"),
                message("u1", "user", "Knee", "complete"),
            ),
        )
        val repo = cachedRepo()
        val chat = chat(repo)
        assertEquals(2, chat.state.value.messages.size)
        server.companion = null // phone A reset: the server now has no companion and no chat
        server.history = MessagePage(emptyList())

        backgroundScope.launch { repo.companion() } // phone B's gate looks again
        runCurrent()

        assertEquals(emptyList(), chat.state.value.messages)
        assertFalse(chat.state.value.loading)
        assertEquals(CompanionText.SUGGESTIONS, chat.state.value.suggestions)
        assertEquals(2, server.routes().count { it == "GET /v1/companion/messages" })
    }

    @Test
    fun given_resetOnAnotherPhone_when_thisOneSends_then_409TicksResets_andTheEmptyChatReplacesIt() = runTest {
        server.history = MessagePage(listOf(message("u1", "user", "Knee", "complete")))
        val repo = cachedRepo()
        val chat = chat(repo)
        server.companion = null // phone A reset: the server now has no companion and no chat
        server.history = MessagePage(emptyList())
        server.on(SEND, json(HttpStatusCode.Conflict, CompanionErrorCode.COMPANION_REQUIRED))

        chat.onInput("Plan my day")
        chat.onSend()
        runCurrent()

        assertEquals(1, repo.resets.value)
        assertNull(repo.cachedCompanion())
        assertEquals(emptyList(), chat.state.value.messages)
        assertNull(chat.state.value.banner)
    }

    @Test
    fun given_aReplyStreaming_when_reset_then_theTurnStops_noBubbleOrBannerComesBack() = runTest {
        val drop = CompletableDeferred<Unit>()
        server.on(SEND, Reply.Broken(listOf(CompanionStreamEvent.Delta("Here's ")), drop))
        val repo = cachedRepo()
        val chat = chat(repo)
        chat.onInput("Plan my day")
        chat.onSend()
        runCurrent()
        assertTrue(chat.state.value.sending)

        backgroundScope.launch { repo.reset(deleteMemory = false) }
        runCurrent()
        drop.complete(Unit) // the old stream ends late: nothing of it may show
        runCurrent()

        val s = chat.state.value
        assertEquals(emptyList(), s.messages)
        assertNull(s.banner)
        assertFalse(s.sending)
        assertEquals(emptyList(), server.routes().filter { it.startsWith("GET /v1/companion/messages/") })
    }

    private companion object {
        const val RESET = "POST /v1/companion/reset"
        const val SEND = "POST /v1/companion/messages"
    }
}
