// The chat store over a fake API in virtual time (M10 §4): a turn streams into the list, every failure becomes its
// banner, a broken stream is recovered by polling, and plan cards start through the workout store.
package app.yeahbuddy.companion

import app.yeahbuddy.model.account.CompanionDto
import app.yeahbuddy.model.companion.CardStatus
import app.yeahbuddy.model.companion.CompanionStreamEvent
import app.yeahbuddy.model.companion.MessagePage
import app.yeahbuddy.model.companion.MessageRole
import app.yeahbuddy.model.companion.MessageStatus
import app.yeahbuddy.model.companion.MessageWithReply
import app.yeahbuddy.model.companion.PlanExerciseDto
import app.yeahbuddy.model.companion.StreamErrorCode
import app.yeahbuddy.testing.CompanionFixtures.planCard
import app.yeahbuddy.testing.FakeCompanionServer
import app.yeahbuddy.testing.FakeCompanionServer.Companion.json
import app.yeahbuddy.testing.FakeCompanionServer.Companion.message
import app.yeahbuddy.testing.FakeCompanionServer.Companion.sse
import app.yeahbuddy.testing.FakeCompanionServer.Reply
import app.yeahbuddy.testing.SequentialIds
import app.yeahbuddy.testing.TestClock
import app.yeahbuddy.workout.CompanionPlan
import app.yeahbuddy.workout.CompanionStartResult
import com.russhwolf.settings.MapSettings
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CompanionChatStoreTest {
    private val server = FakeCompanionServer().apply { companion = CompanionDto("Rex", "🦖", "p-coach", 50) }
    private val settings = MapSettings()
    private val started = mutableListOf<CompanionPlan>()
    private val cardStarts = MutableSharedFlow<CardStart>(extraBufferCapacity = 8)
    private val events = mutableListOf<ChatEvent>()
    private var flushes = 0
    private val syncs = mutableListOf<Boolean>()

    private val delta = CompanionStreamEvent.Delta("Here's your plan.")
    private val done = CompanionStreamEvent.Done("r1", 0, MessageStatus.COMPLETE)

    private fun TestScope.chat(): CompanionChatStore {
        val repo = CompanionRepository(server.api(), settings, { "u1" }, TestClock(scheduler = testScheduler))
        backgroundScope.launch { repo.personas() }
        backgroundScope.launch { repo.companion() }
        runCurrent()
        return CompanionChatStore(
            repo = repo,
            startPlan = { started += it },
            cardStarts = cardStarts,
            weights = { id, range -> if (id == "bench" && range == 8..12) "60 kg" else null },
            ids = SequentialIds("m"),
            clock = TestClock(scheduler = testScheduler),
            consentFlush = { flushes++ },
            sync = { syncs += it },
            scope = backgroundScope,
        ).also { store ->
            backgroundScope.launch { store.events.collect { events += it } }
            runCurrent()
        }
    }

    private fun TestScope.send(store: CompanionChatStore, text: String = "What should I train today?") {
        store.onInput(text)
        store.onSend()
        runCurrent()
    }

    private val CompanionChatStore.items get() = state.value.messages

    @Test
    fun given_anEmptyChat_when_opened_then_theStarterChips_theHeader_andASyncNow() = runTest {
        val s = chat().state.value

        assertEquals(CompanionText.SUGGESTIONS, s.suggestions)
        assertEquals(ChatHeader("🦖", "Rex", "Real coach", showCredits = false), s.header)
        assertEquals("Message Rex", s.inputPlaceholder)
        assertEquals("Rex is thinking…", s.typingText)
        assertFalse(s.canSend)
        assertEquals(listOf(true), syncs)
    }

    @Test
    fun given_aReplyWithAPlan_when_sent_then_theTextStreams_theCardFollows_andTheTurnEnds() = runTest {
        server.on(ROUTE, sse(CompanionStreamEvent.Delta("Here's "), CompanionStreamEvent.Card(planCard("c1")), done))
        val store = chat()

        send(store)

        val (user, reply, plan) = store.items
        assertEquals(ChatItem.User("m-1", "What should I train today?", failed = false), user)
        assertEquals("r1", assertIs<ChatItem.Assistant>(reply).id)
        assertTrue(reply.canReport && !reply.streaming)
        val card = assertIs<ChatItem.Plan>(plan).card
        assertEquals("2 exercises · about 40 min", card.summary)
        assertEquals(listOf("3 × 8–12 · 60 kg", "3 × 5"), card.rows.map { it.detail })
        assertEquals(listOf("60 kg", null), card.rows.map { it.weightText })
        assertEquals("Careful: may load your knee", card.rows.last().caution)
        assertTrue(card.showActions && card.actionsEnabled)
        val s = store.state.value
        assertFalse(s.sending || s.typing)
        assertEquals(emptyList(), s.suggestions)
        assertNull(s.banner)
        assertTrue(server.bodiesOf(ROUTE).single().contains("\"id\":\"m-1\""))
    }

    @Test
    fun given_aChip_when_tapped_then_itsTextIsSent() = runTest {
        server.on(ROUTE, sse(delta, done))
        val store = chat()

        store.onSuggestion(1)
        runCurrent()

        assertEquals("Plan a 30-minute workout", (store.items.first() as ChatItem.User).text)
    }

    @Test
    fun given_anUnknownCard_when_streamed_then_itIsSkipped() = runTest {
        server.on(
            ROUTE,
            Reply.Sse(
                listOf(delta),
                raw = "event: card\ndata: {\"card\":{\"type\":\"poll\"}}\n\n" +
                    FakeCompanionServer.frames(listOf(done)),
            ),
        )
        val store = chat()

        send(store)

        assertEquals(2, store.items.size)
    }

    @Test
    fun given_longInput_when_typed_then_theCounterFrom1800_andNoSendAbove2000() = runTest {
        val store = chat()

        store.onInput("a".repeat(1799))
        assertNull(store.state.value.inputCounter)
        store.onInput("a".repeat(1800))
        assertEquals("1800 / 2000", store.state.value.inputCounter)
        assertTrue(store.state.value.canSend)
        store.onInput("a".repeat(2001))
        assertFalse(store.state.value.canSend)
    }

    @Test
    fun given_theStreamBreaks_when_sent_then_reconnecting_andThePolledReplyReplacesThePartialText() = runTest {
        server.on(ROUTE, Reply.Broken(listOf(CompanionStreamEvent.Delta("Here")), drop))
        val reply = message("r1", MessageRole.ASSISTANT, "Here's your plan.", MessageStatus.COMPLETE, planCard("c1"))
        val streaming = reply.copy(content = "Here's", status = MessageStatus.STREAMING, cards = emptyList())
        server.on(
            "GET /v1/companion/messages/m-1",
            ok(MessageWithReply(userMessage(), streaming)),
            ok(MessageWithReply(userMessage(), reply)),
        )
        val store = chat()

        send(store)
        assertTrue((store.items[1] as ChatItem.Assistant).streaming)
        assertTrue(store.state.value.sending && !store.state.value.typing)
        dropConnection()
        assertEquals(ChatBannerKind.RECONNECTING, store.state.value.banner?.kind)
        assertTrue(store.state.value.sending)
        store.onInput("again")
        store.onSend() // ignored: a turn is still running
        assertEquals(2, store.items.size)

        advanceTimeBy(1_001) // first poll: still streaming
        assertEquals("Here's", (store.items[1] as ChatItem.Assistant).text)
        advanceTimeBy(2_001) // second poll: done

        assertEquals(listOf("m-1", "r1", "card:c1"), store.items.map { it.key })
        assertEquals("Here's your plan.", (store.items[1] as ChatItem.Assistant).text)
        assertNull(store.state.value.banner)
        assertFalse(store.state.value.sending)
    }

    @Test
    fun given_theServerNeverGotIt_when_polled_then_resentOnceWithTheSameId() = runTest {
        server.on(ROUTE, Reply.Broken(emptyList(), drop), sse(delta, done))
        val store = chat()
        server.on("GET /v1/companion/messages/m-1", json(HttpStatusCode.NotFound, "not_found"))

        send(store)
        dropConnection()
        advanceTimeBy(1_001)

        assertEquals(2, server.bodiesOf(ROUTE).size)
        assertEquals(1, server.bodiesOf(ROUTE).distinct().size) // the same id and text
        assertEquals("r1", store.items.last().key)
    }

    @Test
    fun given_noReplyWithin150s_when_polling_then_failedWithRetry() = runTest {
        server.on(ROUTE, Reply.Broken(listOf(delta), drop))
        val pending = ok(MessageWithReply(userMessage(), null))
        server.on("GET /v1/companion/messages/m-1", *Array(20) { pending })
        val store = chat()

        send(store)
        dropConnection()
        advanceTimeBy(152_000) // polls at 1, 3, 7, 15, 31, 61, 91, 121 and 151 s

        val banner = store.state.value.banner!!
        assertEquals(ChatBanner(ChatBannerKind.FAILED, "Rex couldn't answer just now.", "Retry", "m-1"), banner)
        assertTrue((store.items.first() as ChatItem.User).failed)
    }

    @Test
    fun given_aConsentStillQueued_when_403_then_flushAndResendOnce_andA2nd403OpensConsent() = runTest {
        val refused = json(HttpStatusCode.Forbidden, CompanionErrorCode.CONSENT_REQUIRED)
        server.on(ROUTE, refused, sse(delta, done), refused, refused)
        val store = chat()

        send(store)
        assertEquals(1, flushes)
        assertEquals("r1", store.items.last().key)

        send(store, "Again")
        assertEquals(2, flushes)
        assertEquals(listOf<ChatEvent>(ChatEvent.OpenConsent), events)
        assertTrue((store.items.last() as ChatItem.User).failed)
    }

    @Test
    fun given_eachRefusalBeforeTheStream_when_sent_then_itsBanner() = runTest {
        val cases = listOf(
            json(HttpStatusCode.ServiceUnavailable, StreamErrorCode.COMPANION_PAUSED, 60) to
                ChatBanner(ChatBannerKind.PAUSED, "Rex is taking a short break. Try again in a minute."),
            json(HttpStatusCode.TooManyRequests, CompanionErrorCode.RATE_LIMITED, 30) to
                ChatBanner(ChatBannerKind.RATE_LIMITED, "That's a lot of messages — wait 30 s."),
            json(HttpStatusCode.PaymentRequired, StreamErrorCode.SUBSCRIPTION_REQUIRED) to
                ChatBanner(ChatBannerKind.UNAVAILABLE, "The coach isn't available on this build yet."),
            Reply.Offline to ChatBanner(ChatBannerKind.OFFLINE, "You're offline. Rex needs a connection."),
            json(HttpStatusCode.Conflict, CompanionErrorCode.CONFLICT) to
                ChatBanner(ChatBannerKind.FAILED, "Rex couldn't answer just now.", "Retry", "m-1"),
        )
        cases.forEach { (reply, banner) ->
            val store = chat()
            server.on(ROUTE, reply)

            send(store)

            assertEquals(banner, store.state.value.banner)
            assertTrue((store.items.single() as ChatItem.User).failed)
            assertFalse(store.state.value.sending)
        }
    }

    @Test
    fun given_unavailable_when_typing_then_sendStaysOff() = runTest {
        server.on(ROUTE, json(HttpStatusCode.PaymentRequired, StreamErrorCode.SUBSCRIPTION_REQUIRED))
        val store = chat()
        send(store)

        store.onInput("Hello")

        assertFalse(store.state.value.canSend)
    }

    @Test
    fun given_anotherDeviceIsAnswering_when_sent_then_thatBanner_andTheReplyIsPolled() = runTest {
        server.on(ROUTE, json(HttpStatusCode.Conflict, CompanionErrorCode.TURN_IN_PROGRESS))
        val reply = message("r1", MessageRole.ASSISTANT, "Done elsewhere.", MessageStatus.COMPLETE)
        server.on("GET /v1/companion/messages/m-1", ok(MessageWithReply(userMessage(), reply)))
        val store = chat()

        send(store)
        assertEquals(ChatBannerKind.OTHER_DEVICE, store.state.value.banner?.kind)
        advanceTimeBy(1_001)

        assertEquals("Done elsewhere.", (store.items.last() as ChatItem.Assistant).text)
        assertNull(store.state.value.banner)
    }

    @Test
    fun given_theModelFailsAfterText_when_retried_then_theSameIdIsResent_andThePartialTextGoes() = runTest {
        val failed = CompanionStreamEvent.Error(StreamErrorCode.MODEL_UNAVAILABLE, "down")
        server.on(ROUTE, sse(CompanionStreamEvent.Delta("Here"), failed), sse(delta, done))
        val store = chat()

        send(store)
        assertEquals("Here", (store.items[1] as ChatItem.Assistant).text) // kept
        assertEquals("m-1", store.state.value.banner?.retryMessageId)

        store.onRetry("m-1")
        runCurrent()

        assertEquals(listOf("m-1", "r1"), store.items.map { it.key })
        assertEquals("Here's your plan.", (store.items[1] as ChatItem.Assistant).text)
        assertEquals(1, server.bodiesOf(ROUTE).distinct().size)
    }

    @Test
    fun given_aRowSwappedForASaferExercise_when_shownAndStarted_then_theNewNameWithWhatItReplaced() = runTest {
        // The fake weights know only id "bench" at 8..12, so a weight on this row proves the alternative's id is used.
        val swapped = PlanExerciseDto(
            "squat",
            "Back squat",
            sets = 3,
            repMin = 8,
            repMax = 12,
            restSeconds = 120,
            caution = "may load your knee",
            alternativeExerciseId = "bench",
            alternativeName = "Leg press",
            cautionArea = "knee",
        )
        val card = planCard("c1").let { it.copy(exercises = listOf(it.exercises[0], swapped)) }
        server.on(ROUTE, sse(delta, CompanionStreamEvent.Card(card), done))
        val store = chat()
        send(store)

        val row = plan(store).rows[1]
        assertEquals("Leg press", row.name) // the owner 2026-11-26: the row is the exercise you'll do
        assertEquals("Safer swap for Back squat (knee)", row.swapNote)
        assertNull(row.caution) // the risky exercise is gone: no orange "Careful"
        assertEquals("60 kg", row.weightText)
        assertNull(plan(store).rows[0].swapNote)

        store.onStartPlan("c1")
        runCurrent()

        val startedAs = started.single().exercises.map { it.exerciseId to it.name }
        assertEquals(listOf("bench" to "Bench press", "bench" to "Leg press"), startedAs)
    }

    @Test
    fun given_anOlderCardWithAnAlternativeIdButNoName_when_started_then_noSwap() = runTest {
        val old = planCard("c1").let { c ->
            c.copy(exercises = c.exercises.map { it.copy(alternativeExerciseId = "x") })
        }
        server.on(ROUTE, sse(delta, CompanionStreamEvent.Card(old), done))
        val store = chat()
        send(store)

        store.onStartPlan("c1")
        runCurrent()

        assertNull(plan(store).rows[1].swapNote)
        assertEquals(listOf("bench", "squat"), started.single().exercises.map { it.exerciseId })
    }

    @Test
    fun given_anM10CardSwappedWithoutTheArea_when_shown_then_theNoteLeavesTheAreaOut() = runTest {
        val old = planCard("c1").let { c ->
            c.copy(exercises = c.exercises.map { it.copy(alternativeExerciseId = "lp", alternativeName = "Leg press") })
        }
        server.on(ROUTE, sse(delta, CompanionStreamEvent.Card(old), done))
        val store = chat()
        send(store)

        assertEquals("Safer swap for Back squat", plan(store).rows[1].swapNote)
    }

    @Test
    fun given_aBlockedReply_when_done_then_markedBlocked() = runTest {
        val notice = CompanionStreamEvent.Delta(CompanionText.CONTENT_FILTER_NOTICE)
        server.on(ROUTE, sse(notice, done.copy(status = MessageStatus.BLOCKED)))
        val store = chat()

        send(store)

        assertTrue((store.items.last() as ChatItem.Assistant).blocked)
    }

    @Test
    fun given_aPlanCard_when_started_then_theWorkoutStoreGetsThePlan_andADoubleTapDoesNothing() = runTest {
        server.on(ROUTE, sse(delta, CompanionStreamEvent.Card(planCard("c1")), done))
        val store = chat()
        send(store)

        store.onStartPlan("c1")
        store.onStartPlan("c1")
        runCurrent()

        assertEquals(listOf("c1"), started.map { it.cardId })
        assertEquals(listOf("bench", "squat"), started.single().exercises.map { it.exerciseId })
        assertEquals(PlanCardStatus.STARTING, plan(store).status)
        assertFalse(plan(store).actionsEnabled)

        cardStarts.emit(CardStart("c1", CompanionStartResult.Started("w1")))
        runCurrent()

        assertEquals(PlanCardStatus.STARTED, plan(store).status)
        assertEquals("Started", plan(store).statusText)
        assertFalse(plan(store).showActions)
    }

    @Test
    fun given_anotherWorkoutIsOpen_when_theDialogIsCancelled_then_theCardCanStartAgain() = runTest {
        server.on(ROUTE, sse(delta, CompanionStreamEvent.Card(planCard("c1")), done))
        val store = chat()
        send(store)
        store.onStartPlan("c1")

        cardStarts.emit(CardStart("c1", CompanionStartResult.AlreadyActive))
        runCurrent()

        assertEquals(PlanCardStatus.PROPOSED, plan(store).status)
    }

    @Test
    fun given_noExerciseIsOnThePhone_when_started_then_theMessage_andTheCardStays() = runTest {
        server.on(ROUTE, sse(delta, CompanionStreamEvent.Card(planCard("c1")), done))
        val store = chat()
        send(store)
        store.onStartPlan("c1")

        cardStarts.emit(CardStart("c1", CompanionStartResult.NotFound))
        runCurrent()

        assertEquals(listOf<ChatEvent>(ChatEvent.ExercisesMissing(CompanionText.NO_EXERCISES_HERE)), events)
        assertEquals(PlanCardStatus.PROPOSED, plan(store).status)
    }

    @Test
    fun given_aPlanCard_when_dismissed_then_itGoes_andTheServerHears() = runTest {
        server.on(ROUTE, sse(delta, CompanionStreamEvent.Card(planCard("c1")), done))
        val store = chat()
        send(store)

        store.onDismissPlan("c1")
        runCurrent()

        assertEquals(listOf("m-1", "r1"), store.items.map { it.key })
        assertTrue("POST /v1/companion/cards/c1/dismiss" in server.routes())
    }

    @Test
    fun given_aReply_when_reported_then_theReport_aThankYou_andReported() = runTest {
        server.on(ROUTE, sse(delta, done))
        val store = chat()
        send(store)

        store.onReport("r1", "wrong", "  Bad advice  ")
        runCurrent()

        val body = server.bodiesOf("POST /v1/companion/messages/r1/report").single()
        assertEquals("""{"reason":"wrong","comment":"Bad advice"}""", body)
        assertEquals(listOf<ChatEvent>(ChatEvent.ReportSent("Thanks — we'll review it.")), events)
        val reply = store.items.last() as ChatItem.Assistant
        assertTrue(reply.reported && !reply.canReport)
    }

    @Test
    fun given_history_when_opened_then_oldestFirst_withCards_andOlderPagesOnRequest() = runTest {
        server.history = MessagePage(
            listOf(
                message("r2", MessageRole.ASSISTANT, "Go.", MessageStatus.COMPLETE, planCard("c2", CardStatus.STARTED)),
                message("m2", MessageRole.USER, "Plan it", MessageStatus.COMPLETE),
            ),
            nextCursor = "cur",
        )
        val store = chat()
        assertEquals(listOf("m2", "r2", "card:c2"), store.items.map { it.key })
        assertEquals(PlanCardStatus.STARTED, plan(store, "c2").status)
        assertTrue(store.state.value.canLoadOlder)
        assertEquals(emptyList(), store.state.value.suggestions)

        server.history = MessagePage(listOf(message("m1", MessageRole.USER, "Hi", MessageStatus.COMPLETE)))
        store.onLoadOlder()
        runCurrent()

        assertEquals(listOf("m1", "m2", "r2", "card:c2"), store.items.map { it.key })
        assertFalse(store.state.value.canLoadOlder)
        assertTrue(server.routes().any { it == "GET /v1/companion/messages" })
    }

    @Test
    fun given_reopenedWhileTheNewestMessageStreams_when_historyLoads_then_itIsPolledToItsReply() = runTest {
        val partial = message("r1", MessageRole.ASSISTANT, "Here", MessageStatus.STREAMING).copy(replyToId = "m-1")
        server.history = MessagePage(listOf(partial, userMessage().copy(status = MessageStatus.STREAMING)))
        val reply = message("r1", MessageRole.ASSISTANT, "Here's your plan.", MessageStatus.COMPLETE)
        server.on("GET /v1/companion/messages/m-1", ok(MessageWithReply(userMessage(), reply)))
        val store = chat()

        assertEquals(listOf("m-1"), store.items.map { it.key }) // no frozen partial bubble
        assertEquals(ChatBannerKind.RECONNECTING, store.state.value.banner?.kind) // not "another device"
        assertTrue(store.state.value.sending)

        advanceTimeBy(1_001)

        assertEquals(listOf("m-1", "r1"), store.items.map { it.key })
        assertEquals("Here's your plan.", (store.items[1] as ChatItem.Assistant).text)
        assertNull(store.state.value.banner)
        assertFalse(store.state.value.sending)
    }

    // ---- the shapes the real server sends (S8 check against server/modules/companion TurnRunner) ----

    @Test
    fun given_theCardBeforeAnyText_when_streaming_then_typingStaysOn() = runTest {
        server.on(ROUTE, Reply.Broken(listOf(CompanionStreamEvent.Card(planCard("c1"))), drop)) // held open
        val store = chat()

        send(store)

        assertTrue(store.state.value.typing) // a card but no words yet: still "Rex is thinking…"
        assertEquals(listOf("m-1", "reply:m-1", "card:c1"), store.items.map { it.key })
    }

    @Test
    fun given_theCardBeforeAnyText_when_done_then_theTextSitsAboveTheCard() = runTest {
        server.on(ROUTE, sse(CompanionStreamEvent.Card(planCard("c1")), delta, done))
        val store = chat()

        send(store)

        assertEquals(listOf("m-1", "r1", "card:c1"), store.items.map { it.key })
        assertEquals("Here's your plan.", (store.items[1] as ChatItem.Assistant).text)
        assertFalse(store.state.value.typing)
    }

    @Test
    fun given_theContentFilterStopsAReply_when_done_then_onlyTheNoticeIsShown() = runTest {
        val notice = CompanionStreamEvent.Delta(CompanionText.CONTENT_FILTER_NOTICE)
        server.on(ROUTE, sse(CompanionStreamEvent.Delta("Partial words "), notice, done.copy(status = "blocked")))
        val store = chat()

        send(store)

        val reply = store.items.last() as ChatItem.Assistant
        assertEquals(CompanionText.CONTENT_FILTER_NOTICE, reply.text) // what the server stored
        assertTrue(reply.blocked && !reply.streaming)
    }

    @Test
    fun given_aSelfHarmMessage_when_answered_then_theNoticeOnly_blocked() = runTest {
        val notice = CompanionStreamEvent.Delta(CompanionText.SELF_HARM_NOTICE)
        server.on(ROUTE, sse(notice, done.copy(status = MessageStatus.BLOCKED)))
        val store = chat()

        send(store)

        val reply = store.items.last() as ChatItem.Assistant
        assertEquals(CompanionText.SELF_HARM_NOTICE, reply.text)
        assertTrue(reply.blocked)
    }

    @Test
    fun given_a200WithOnlyAnErrorEvent_when_sent_then_failedWithRetry_andNoEmptyReply() = runTest {
        server.on(ROUTE, sse(CompanionStreamEvent.Error(StreamErrorCode.TURN_TIMEOUT, "timeout")))
        val store = chat()

        send(store)

        assertEquals(listOf("m-1"), store.items.map { it.key })
        assertTrue((store.items.single() as ChatItem.User).failed)
        assertEquals(
            ChatBanner(ChatBannerKind.FAILED, "Rex couldn't answer just now.", "Retry", "m-1"),
            store.state.value.banner,
        )
        assertFalse(store.state.value.sending || store.state.value.typing)
    }

    @Test
    fun given_accountRefusalOrModelDown_when_sent_then_unavailableOrFailed() = runTest {
        // 409 companion_required = reset on another phone: CompanionResetTest.
        val cases = listOf(
            json(HttpStatusCode.Forbidden, CompanionErrorCode.ACCOUNT_REQUIRED) to ChatBannerKind.UNAVAILABLE,
            json(HttpStatusCode.ServiceUnavailable, StreamErrorCode.MODEL_UNAVAILABLE) to ChatBannerKind.FAILED,
        )
        cases.forEach { (reply, kind) ->
            val store = chat()
            server.on(ROUTE, reply)

            send(store)

            assertEquals(kind, store.state.value.banner?.kind)
            assertTrue((store.items.single() as ChatItem.User).failed)
        }
    }

    @Test
    fun given_theCompanionWasEdited_when_refreshHeader_then_theNewFaceAndName() = runTest {
        val store = chat()
        val other = CompanionRepository(server.api(), settings, { "u1" }, TestClock(scheduler = testScheduler))
        backgroundScope.launch {
            // the setup screen read the personas first, then saved
            other.personas()
            other.saveCompanion(CompanionDto("Bolt", "🐺", "p-coach", 80))
        }
        runCurrent()

        store.refreshHeader()

        assertEquals(ChatHeader("🐺", "Bolt", "Real coach"), store.state.value.header)
        assertEquals("Message Bolt", store.state.value.inputPlaceholder)
    }

    private fun plan(store: CompanionChatStore, id: String = "c1") =
        store.items.filterIsInstance<ChatItem.Plan>().single { it.card.cardId == id }.card

    private fun userMessage() = message("m-1", MessageRole.USER, "What should I train today?", MessageStatus.COMPLETE)

    private fun ok(body: MessageWithReply) = Reply.Json(HttpStatusCode.OK, Json.encodeToString(body))

    private val drop = CompletableDeferred<Unit>()

    /** Drops the connection the Broken reply holds open. */
    private fun TestScope.dropConnection() {
        drop.complete(Unit)
        runCurrent()
    }

    private companion object {
        const val ROUTE = "POST /v1/companion/messages"
    }
}
