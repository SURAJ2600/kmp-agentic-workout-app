// The chat's M11 memory chips over a fake API in virtual time (M11 §4): a chip under the reply, Undo and what the
// server answers, an undo sent as the chat closes and the server's state after reopening, and the waiting plan cards
// an injury or gear chip withdraws (Q23). Split from CompanionChatStoreTest (detekt LargeClass); same fake server.
package app.yeahbuddy.companion

import app.yeahbuddy.memory.MemoryRepository
import app.yeahbuddy.memory.MemoryText
import app.yeahbuddy.model.account.CompanionDto
import app.yeahbuddy.model.companion.CardStatus
import app.yeahbuddy.model.companion.CompanionStreamEvent
import app.yeahbuddy.model.companion.MemoryCardAction
import app.yeahbuddy.model.companion.MessagePage
import app.yeahbuddy.model.companion.MessageRole
import app.yeahbuddy.model.companion.MessageStatus
import app.yeahbuddy.model.companion.SwapReason
import app.yeahbuddy.model.memory.MemoryCategory
import app.yeahbuddy.testing.CompanionFixtures.memoryCard
import app.yeahbuddy.testing.CompanionFixtures.planCard
import app.yeahbuddy.testing.FakeCompanionServer
import app.yeahbuddy.testing.FakeCompanionServer.Companion.json
import app.yeahbuddy.testing.FakeCompanionServer.Companion.message
import app.yeahbuddy.testing.FakeCompanionServer.Companion.sse
import app.yeahbuddy.testing.FakeCompanionServer.Reply
import app.yeahbuddy.testing.SequentialIds
import app.yeahbuddy.testing.TestClock
import com.russhwolf.settings.MapSettings
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CompanionChatMemoryTest {
    private val server = FakeCompanionServer().apply { companion = CompanionDto("Rex", "🦖", "p-coach", 50) }
    private val events = mutableListOf<ChatEvent>()

    private val delta = CompanionStreamEvent.Delta("Here's your plan.")
    private val done = CompanionStreamEvent.Done("r1", 0, MessageStatus.COMPLETE)

    /** [screen]: the chat's own scope (close() cancels it); undo runs in the test's app scope. */
    private fun TestScope.chat(screen: CoroutineScope = backgroundScope): CompanionChatStore {
        val clock = TestClock(scheduler = testScheduler)
        val repo = CompanionRepository(server.api(), MapSettings(), { "u1" }, clock)
        return CompanionChatStore(
            repo = repo,
            startPlan = {},
            cardStarts = emptyFlow(),
            weights = { _, _ -> null },
            ids = SequentialIds("m"),
            clock = clock,
            scope = screen,
            memory = MemoryRepository(server.api()),
            appScope = backgroundScope,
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
    fun given_aMemoryCardInTheStream_when_shown_then_aChipUnderTheReply_withUndo() = runTest {
        server.on(ROUTE, sse(CompanionStreamEvent.Card(memoryCard("e1")), delta, done))
        val store = chat()

        send(store)

        assertEquals(listOf("m-1", "r1", "mem:e1"), store.items.map { it.key })
        val chip = chip(store)
        assertEquals("Saved: Left knee injured", chip.text)
        assertEquals("Saved to memory: Left knee injured", chip.a11yText)
        assertTrue(chip.showUndo)
        assertNull(chip.statusText)
        assertFalse(store.state.value.typing) // the chip isn't the reply: its text counts
    }

    @Test
    fun given_eachAction_when_shown_then_itsWords() = runTest {
        val cards = listOf(
            memoryCard("e1"),
            memoryCard("e2", MemoryCardAction.UPDATED),
            memoryCard("e3", MemoryCardAction.FORGOTTEN),
            memoryCard("e4", "merged"), // a newer server's action: the fact as-is
        )
        server.on(ROUTE, sse(*cards.map { CompanionStreamEvent.Card(it) }.toTypedArray(), delta, done))
        val store = chat()

        send(store)

        assertEquals(
            listOf(
                "Saved: Left knee injured",
                "Updated: Left knee injured",
                "Forgot: Left knee injured",
                "Left knee injured",
            ),
            store.items.filterIsInstance<ChatItem.Memory>().map { it.chip.text },
        )
    }

    @Test
    fun given_aChip_when_undone_then_undoingOnce_thenUndone() = runTest {
        server.on(ROUTE, sse(delta, CompanionStreamEvent.Card(memoryCard("e1")), done))
        server.on(UNDO, Reply.Json(HttpStatusCode.OK, """{"undone":true,"memory":null}"""))
        val store = chat()
        send(store)

        store.onUndoMemory("e1")
        assertEquals(ChipState.UNDOING, chip(store).state)
        assertFalse(chip(store).showUndo)
        store.onUndoMemory("e1") // a double tap
        runCurrent()

        assertEquals(listOf("""{"eventId":"e1"}"""), server.bodiesOf(UNDO))
        assertEquals(ChipState.UNDONE, chip(store).state)
        assertEquals("Undone", chip(store).statusText)
        assertFalse(chip(store).showUndo)
        assertEquals(emptyList(), events)
    }

    @Test
    fun given_itChangedSince_when_undone_then_theNotice_andNoMoreUndo() = runTest {
        // 409 undo_stale: edited on another phone; 404: merged by the nightly tidy-up or deleted.
        listOf(
            json(HttpStatusCode.Conflict, "undo_stale"),
            json(HttpStatusCode.NotFound, "not_found"),
        ).forEach { reply ->
            events.clear()
            server.on(ROUTE, sse(delta, CompanionStreamEvent.Card(memoryCard("e1")), done))
            server.on(UNDO, reply)
            val store = chat()
            send(store)

            store.onUndoMemory("e1")
            runCurrent()

            assertEquals(listOf<ChatEvent>(ChatEvent.MemoryNotice(MemoryText.UNDO_STALE)), events)
            assertEquals(ChipState.IDLE, chip(store).state)
            assertFalse(chip(store).showUndo)
        }
    }

    @Test
    fun given_offline_when_undone_then_couldntUndo_andUndoStays() = runTest {
        server.on(ROUTE, sse(delta, CompanionStreamEvent.Card(memoryCard("e1")), done))
        server.on(UNDO, Reply.Offline)
        val store = chat()
        send(store)

        store.onUndoMemory("e1")
        runCurrent()

        assertEquals(listOf<ChatEvent>(ChatEvent.MemoryNotice("Couldn't undo. Try again.")), events)
        assertTrue(chip(store).showUndo)
    }

    @Test
    fun given_anUndoSentAsTheChatCloses_when_reopened_then_theServersStateIsShown() = runTest {
        server.on(ROUTE, sse(delta, CompanionStreamEvent.Card(memoryCard("e1")), done))
        val screen = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
        val store = chat(screen)
        send(store)

        store.onUndoMemory("e1")
        store.close() // the chat closed right after the tap
        runCurrent()
        assertEquals(1, server.bodiesOf(UNDO).size) // still sent (app scope)

        val reply =
            message("r1", MessageRole.ASSISTANT, "Noted.", MessageStatus.COMPLETE, memoryCard("e1", undone = true))
        val older =
            message("r0", MessageRole.ASSISTANT, "Ok.", MessageStatus.COMPLETE, memoryCard("e0", canUndo = false))
        server.history = MessagePage(listOf(reply, userMessage(), older))
        val reopened = chat()

        assertEquals(listOf("r0", "mem:e0", "m-1", "r1", "mem:e1"), reopened.items.map { it.key })
        assertEquals(ChipState.UNDONE, chip(reopened, "e1").state)
        assertFalse(chip(reopened, "e1").showUndo)
        assertEquals(ChipState.IDLE, chip(reopened, "e0").state)
        assertFalse(chip(reopened, "e0").showUndo) // older than 7 days, or no longer its newest change
    }

    @Test
    fun given_anInjuryOrGearChip_when_itArrives_then_earlierWaitingPlanCardsAreWithdrawn() = runTest {
        server.history = MessagePage(
            listOf(
                message("r2", MessageRole.ASSISTANT, "Go.", MessageStatus.COMPLETE, planCard("c2")),
                message(
                    "r1",
                    MessageRole.ASSISTANT,
                    "Done.",
                    MessageStatus.COMPLETE,
                    planCard("c1", CardStatus.STARTED),
                ),
            ),
        )
        server.on(
            ROUTE,
            sse(delta, CompanionStreamEvent.Card(memoryCard("e1", category = MemoryCategory.PREFERENCE)), done),
            sse(
                delta,
                CompanionStreamEvent.Card(memoryCard("e2", category = MemoryCategory.EQUIPMENT)),
                CompanionStreamEvent.Card(planCard("c3")), // checked against the new fact: stays
                done.copy(messageId = "r4"),
            ),
        )
        val store = chat()

        send(store, "I hate long workouts")
        assertTrue("card:c2" in store.items.map { it.key }) // a preference doesn't change what a plan may hold

        send(store, "I have no barbell")

        val keys = store.items.map { it.key }
        assertFalse("card:c2" in keys) // withdrawn (Q23)
        assertTrue("card:c1" in keys) // already started: stays
        assertEquals(listOf("mem:e2", "card:c3"), keys.takeLast(2))
    }

    @Test
    fun given_aRowSwappedForGear_when_shown_then_theGearNote() = runTest {
        val swapped = planCard("c1").let { card ->
            card.copy(
                exercises = card.exercises.map {
                    it.copy(
                        alternativeExerciseId = "db-press",
                        alternativeName = "Dumbbell press",
                        swapReason = SwapReason.EQUIPMENT,
                    )
                },
            )
        }
        server.on(ROUTE, sse(delta, CompanionStreamEvent.Card(swapped), done))
        val store = chat()

        send(store)

        val row = plan(store).rows.first()
        assertEquals("Dumbbell press", row.name)
        assertEquals("Swap for Bench press (gear you have)", row.swapNote)
    }

    private fun chip(store: CompanionChatStore, id: String = "e1") =
        store.items.filterIsInstance<ChatItem.Memory>().single { it.chip.cardId == id }.chip

    private fun plan(store: CompanionChatStore, id: String = "c1") =
        store.items.filterIsInstance<ChatItem.Plan>().single { it.card.cardId == id }.card

    private fun userMessage() = message("m-1", MessageRole.USER, "What should I train today?", MessageStatus.COMPLETE)

    private companion object {
        const val ROUTE = "POST /v1/companion/messages"
        const val UNDO = "POST /v1/memories/k1/undo"
    }
}
