// The memory viewer over a fake API in virtual time (M11 §4): six groups with captions, the empty text, the consent,
// offline and older-server gates, edits that meet a stale revision or a deleted memory, a delete that survives the
// screen closing at once, and "Delete all" that asks first.
package app.yeahbuddy.memory

import app.yeahbuddy.companion.CompanionRepository
import app.yeahbuddy.model.account.CompanionDto
import app.yeahbuddy.model.memory.MemoryCategory
import app.yeahbuddy.model.memory.MemoryDto
import app.yeahbuddy.model.memory.MemorySource
import app.yeahbuddy.network.AppError
import app.yeahbuddy.testing.FakeCompanionServer
import app.yeahbuddy.testing.FakeCompanionServer.Companion.json
import app.yeahbuddy.testing.FakeCompanionServer.Reply
import app.yeahbuddy.testing.TestClock
import com.russhwolf.settings.MapSettings
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.TimeZone
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant

class MemoryStoreTest {
    private val server = FakeCompanionServer().apply { companion = CompanionDto("Rex", "🦖", "p-coach", 50) }
    private val events = mutableListOf<MemoryEvent>()

    private fun TestScope.viewer(screen: CoroutineScope = backgroundScope): MemoryStore {
        val api = server.api()
        val companion = CompanionRepository(api, MapSettings(), { "u1" }, TestClock(scheduler = testScheduler))
        backgroundScope.launch { companion.companion() }
        runCurrent()
        return MemoryStore(
            repo = MemoryRepository(api),
            companion = companion,
            appScope = backgroundScope,
            zones = { TimeZone.UTC },
            clock = TestClock(TUESDAY_NOV_24.at.toEpochMilliseconds()),
            scope = screen,
        ).also { store ->
            backgroundScope.launch { store.events.collect { events += it } }
            runCurrent()
        }
    }

    private val MemoryStore.ui get() = state.value

    @Test
    fun given_memoriesOfEveryKind_when_opened_then_sixGroupsInOrder_withCaptions_count_andIntro() = runTest {
        server.memories = listOf(
            memory("1", MemoryCategory.SCHEDULE, "Trains before work"),
            memory("2", MemoryCategory.INJURY, "Left knee injured", created = "2026-11-16T10:00:00Z"),
            memory("3", MemoryCategory.DIET, "Vegetarian", source = MemorySource.CONSOLIDATION, updated = DEC_4),
            memory("4", MemoryCategory.GOAL, "Run a 10k", source = MemorySource.ONBOARDING, created = NOV_2),
            memory("5", MemoryCategory.PREFERENCE, "Hates long workouts", edited = true, updated = DEC_3),
            memory("6", MemoryCategory.EQUIPMENT, "Has kettlebells", source = MemorySource.PHOTO, created = NOV_8),
            memory("7", MemoryCategory.OTHER, "Sore back today").copy(expiresAt = Instant.parse(FRIDAY)),
        )
        val ui = viewer().ui

        assertEquals(MemoryGate.READY, ui.gate)
        assertFalse(ui.loading)
        assertEquals("Rex plans with these. Edit or delete anything.", ui.intro)
        assertEquals("7 items", ui.countText)
        assertEquals(
            listOf("Injuries", "Goals", "Equipment", "Preferences", "Diet", "Other"),
            ui.groups.map { it.title },
        )
        assertEquals(MemoryCategory.GROUP_ORDER, ui.groups.map { it.category })
        val other = ui.groups.last().items
        assertEquals(listOf("Trains before work", "Sore back today"), other.map { it.text }) // schedule → Other (Q16)
        assertEquals(
            listOf(
                "From chat, 16 Nov",
                "From setup, 2 Nov",
                "From a gym photo, 8 Nov",
                "Edited by you, 3 Dec",
                "Tidied up by your coach, 4 Dec",
            ),
            ui.groups.dropLast(1).map { it.items.single().sourceText },
        )
        assertEquals(listOf(null, "Until Fri"), other.map { it.untilText })
        val knee = ui.groups.first().items.single()
        assertEquals("Edit Left knee injured" to "Delete Left knee injured", knee.editLabel to knee.deleteLabel)
        assertTrue(ui.showClearAll)
        assertNull(ui.emptyText)
        assertNull(ui.gateText)
    }

    @Test
    fun given_nothingSaved_when_opened_then_theEmptyText_andNoDeleteAll() = runTest {
        val ui = viewer().ui

        assertEquals(MemoryText.EMPTY, ui.emptyText)
        assertEquals(emptyList(), ui.groups)
        assertNull(ui.countText)
        assertFalse(ui.showClearAll)
    }

    @Test
    fun given_oneMemory_when_opened_then_oneItem() = runTest {
        server.memories = listOf(memory("1", MemoryCategory.GOAL, "Run a 10k"))

        assertEquals("1 item", viewer().ui.countText)
    }

    @Test
    fun given_noCurrentConsent_when_opened_then_theConsentGate_withReviewAndDeleteAll() = runTest {
        server.on("GET /v1/memories", json(HttpStatusCode.Forbidden, AppError.Api.CONSENT_REQUIRED))
        val store = viewer()

        assertEquals(MemoryGate.NEEDS_CONSENT, store.ui.gate)
        assertEquals(MemoryText.CONSENT_GATE, store.ui.gateText)
        assertEquals(MemoryText.CONSENT_REVIEW, store.ui.gateActionText)
        assertEquals(emptyList(), store.ui.groups)
        assertNull(store.ui.emptyText)
        assertTrue(store.ui.showClearAll) // Q13

        store.onReviewConsent()
        runCurrent()
        assertEquals(listOf<MemoryEvent>(MemoryEvent.OpenConsent), events)

        store.onClearAll()
        store.onConfirmClearAll()
        runCurrent()
        assertTrue("DELETE /v1/memories" in server.routes())
        assertEquals(MemoryGate.NEEDS_CONSENT, store.ui.gate)
    }

    @Test
    fun given_offline_when_opened_then_offlineWithRetry_andRetryLoads() = runTest {
        server.on("GET /v1/memories", Reply.Offline)
        server.memories = listOf(memory("1", MemoryCategory.GOAL, "Run a 10k"))
        val store = viewer()

        assertEquals(MemoryGate.OFFLINE, store.ui.gate)
        assertEquals(MemoryText.OFFLINE, store.ui.gateText)
        assertEquals(MemoryText.RETRY, store.ui.gateActionText)
        assertEquals(emptyList(), store.ui.groups)
        assertNull(store.ui.emptyText)
        assertFalse(store.ui.showClearAll)

        store.refresh()
        assertTrue(store.ui.loading)
        runCurrent()

        assertEquals(MemoryGate.READY, store.ui.gate)
        assertEquals("Run a 10k", store.ui.groups.single().items.single().text)
    }

    @Test
    fun given_anOlderServerWithoutMemory_when_opened_then_unavailable() = runTest {
        server.on("GET /v1/memories", json(HttpStatusCode.NotFound, MemoryErrorCode.NOT_FOUND))
        val ui = viewer().ui

        assertEquals(MemoryGate.UNAVAILABLE, ui.gate)
        assertEquals(MemoryText.UNAVAILABLE, ui.gateText)
        assertNull(ui.gateActionText)
    }

    @Test
    fun given_anyOtherFailure_when_opened_then_couldntLoad_aboveRetry() = runTest {
        server.on("GET /v1/memories", json(HttpStatusCode.InternalServerError, "internal"))
        val ui = viewer().ui

        assertEquals(MemoryGate.ERROR, ui.gate)
        assertEquals("Couldn't load your memory.", ui.gateText) // Q24
        assertEquals(MemoryText.RETRY, ui.gateActionText)
        assertFalse(ui.showClearAll)
    }

    @Test
    fun given_anEdit_when_saved_then_onlyTheChangeAndTheRevisionAreSent_andTheRowUpdates() = runTest {
        val knee = memory("1", MemoryCategory.INJURY, "Left knee injured").copy(revision = 3)
        server.memories = listOf(knee)
        val edited = knee.copy(text = "Left knee healing", editedByUser = true, revision = 4, updatedAt = DEC_3.at)
        server.on("PATCH /v1/memories/1", Reply.Json(HttpStatusCode.OK, json.encodeToString(edited)))
        val store = viewer()

        store.onEdit("1")
        assertEquals(MemoryEditUi("1", "Left knee injured", MemoryCategory.INJURY, canSave = false), store.ui.editing)
        store.onEditText("   ")
        assertFalse(store.ui.editing!!.canSave)
        store.onEditText("x".repeat(301))
        assertFalse(store.ui.editing!!.canSave)
        store.onEditText(" Left knee healing ")
        assertTrue(store.ui.editing!!.canSave)
        store.onSaveEdit()
        store.onSaveEdit() // a double tap saves once
        runCurrent()

        assertEquals(listOf("""{"revision":3,"text":"Left knee healing"}"""), server.bodiesOf("PATCH /v1/memories/1"))
        assertNull(store.ui.editing)
        assertFalse(store.ui.busy)
        val row = store.ui.groups.single().items.single()
        assertEquals("Left knee healing" to "Edited by you, 3 Dec", row.text to row.sourceText)
    }

    @Test
    fun given_aScheduleMemory_when_movedToGoals_then_onlyTheCategoryIsSent() = runTest {
        server.memories = listOf(memory("1", MemoryCategory.SCHEDULE, "Trains before work"))
        server.on("PATCH /v1/memories/1", Reply.Json(HttpStatusCode.OK, json.encodeToString(server.memories[0])))
        val store = viewer()

        store.onEdit("1")
        assertEquals(MemoryCategory.OTHER, store.ui.editing?.category) // shown in its group
        store.onEditCategory("nonsense")
        assertFalse(store.ui.editing!!.canSave)
        store.onEditCategory(MemoryCategory.GOAL)
        store.onSaveEdit()
        runCurrent()

        assertEquals(listOf("""{"revision":1,"category":"goal"}"""), server.bodiesOf("PATCH /v1/memories/1"))
    }

    @Test
    fun given_itChangedOnAnotherPhone_when_saved_then_aToast_andTheLatestIsShown() = runTest {
        server.memories = listOf(memory("1", MemoryCategory.INJURY, "Left knee injured"))
        server.on("PATCH /v1/memories/1", json(HttpStatusCode.Conflict, MemoryErrorCode.CONFLICT))
        val store = viewer()
        server.memories = listOf(memory("1", MemoryCategory.INJURY, "Right knee injured"))

        store.onEdit("1")
        store.onEditText("Left knee healing")
        store.onSaveEdit()
        runCurrent()

        assertEquals(listOf<MemoryEvent>(MemoryEvent.Toast(MemoryText.CHANGED_ELSEWHERE)), events)
        assertNull(store.ui.editing)
        assertEquals("Right knee injured", store.ui.groups.single().items.single().text)
    }

    @Test
    fun given_itWasDeletedOnAnotherPhone_when_saved_then_aToast_andItIsGone() = runTest {
        server.memories = listOf(memory("1", MemoryCategory.INJURY, "Left knee injured"))
        server.on("PATCH /v1/memories/1", json(HttpStatusCode.NotFound, MemoryErrorCode.NOT_FOUND))
        val store = viewer()
        server.memories = emptyList()

        store.onEdit("1")
        store.onEditText("Left knee healing")
        store.onSaveEdit()
        runCurrent()

        assertEquals(listOf<MemoryEvent>(MemoryEvent.Toast(MemoryText.DELETED)), events)
        assertNull(store.ui.editing)
        assertEquals(MemoryText.EMPTY, store.ui.emptyText)
    }

    @Test
    fun given_offline_when_saved_then_theSheetStays_withTheOfflineText() = runTest {
        server.memories = listOf(memory("1", MemoryCategory.INJURY, "Left knee injured"))
        server.on("PATCH /v1/memories/1", Reply.Offline)
        val store = viewer()

        store.onEdit("1")
        store.onEditText("Left knee healing")
        store.onSaveEdit()
        runCurrent()

        assertEquals(MemoryText.OFFLINE, store.ui.editing?.error)
        assertTrue(store.ui.editing!!.canSave) // can try again
        store.onEditText("Left knee healing!")
        assertNull(store.ui.editing?.error)
    }

    @Test
    fun given_aDelete_when_theScreenClosesAtOnce_then_itStillReachesTheServer() = runTest {
        server.memories = listOf(
            memory("1", MemoryCategory.INJURY, "Left knee injured"),
            memory("2", MemoryCategory.GOAL, "Run a 10k"),
        )
        val screen = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
        val store = viewer(screen)
        runCurrent()
        store.onEdit("1")

        store.onDelete("1")
        assertNull(store.ui.editing) // its sheet closes
        assertEquals(listOf("Run a 10k"), store.ui.groups.flatMap { g -> g.items.map { it.text } }) // gone at once
        store.close()
        runCurrent()

        assertTrue("DELETE /v1/memories/1" in server.routes())
    }

    @Test
    fun given_deleteAll_when_tapped_then_itAsksFirst_andConfirmDeletesEverything() = runTest {
        server.memories = listOf(memory("1", MemoryCategory.GOAL, "Run a 10k"))
        val store = viewer()

        store.onClearAll()
        assertTrue(store.ui.confirmClearAll)
        store.onCancelClearAll()
        runCurrent()
        assertFalse(store.ui.confirmClearAll)
        assertFalse("DELETE /v1/memories" in server.routes())

        store.onClearAll()
        store.onConfirmClearAll()
        runCurrent()

        assertEquals(1, server.routes().count { it == "DELETE /v1/memories" })
        assertFalse(store.ui.confirmClearAll)
        assertEquals(MemoryText.EMPTY, store.ui.emptyText)
        assertFalse(store.ui.showClearAll)
    }

    private companion object {
        const val NOV_2 = "2026-11-02T09:00:00Z"
        const val NOV_8 = "2026-11-08T09:00:00Z"
        const val DEC_3 = "2026-12-03T09:00:00Z"
        const val DEC_4 = "2026-12-04T09:00:00Z"
        const val FRIDAY = "2026-11-27T23:00:00Z"
        const val TUESDAY_NOV_24 = "2026-11-24T08:00:00Z"

        val String.at: Instant get() = Instant.parse(this)

        fun memory(
            id: String,
            category: String,
            text: String,
            source: String = MemorySource.CHAT,
            edited: Boolean = false,
            created: String = "2026-11-16T10:00:00Z",
            updated: String = created,
        ) = MemoryDto(id, category, text, null, source, edited, null, 1, created.at, updated.at)
    }
}
