// Create / edit companion (s-create-companion, M10 D6–D7): defaults, the name rule, the preview by coach style, saving.
package app.yeahbuddy.companion

import app.yeahbuddy.model.account.CompanionDto
import app.yeahbuddy.model.companion.PersonaPresetDto
import app.yeahbuddy.testing.FakeCompanionServer
import app.yeahbuddy.testing.FakeCompanionServer.Companion.json
import app.yeahbuddy.testing.TestClock
import com.russhwolf.settings.MapSettings
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CompanionSetupStoreTest {
    private val server = FakeCompanionServer()
    private val repo = CompanionRepository(server.api(), MapSettings(), { "u1" }, TestClock())
    private val events = mutableListOf<SetupEvent>()

    private fun TestScope.store() = CompanionSetupStore(repo, backgroundScope).also { store ->
        backgroundScope.launch { store.events.collect { events += it } }
        runCurrent()
    }

    @Test
    fun given_aNewCompanion_when_opened_then_theDefaults_andSaveWaitsForAName() = runTest {
        val s = store().state.value

        assertEquals(listOf("🦖", "p-coach", ""), listOf(s.emoji, s.personaId, s.name)) // Real coach (Q2)
        assertEquals(CompanionText.SETUP_TITLE, s.title)
        assertEquals("🦖 Your coach: Go.", s.previewLine)
        assertFalse(s.canSave)
        assertFalse(s.loading)
    }

    @Test
    fun given_aName_when_typed_then_onlyAllowedCharacters_atMost24_andSaveWorks() = runTest {
        val store = store()

        store.onName("Rex! <b>the</b> dino ’s-best.friend.forever")

        assertEquals("Rex btheb dino ’s-best.f", store.state.value.name) // 24 characters
        assertTrue(store.state.value.canSave)
    }

    @Test
    fun given_onlySpaces_when_typed_then_saveStaysOff() = runTest {
        val store = store()

        store.onName("   ")

        assertFalse(store.state.value.canSave)
    }

    @Test
    fun given_aStyleAndFace_when_chosen_then_thePreviewUsesThatStylesSampleLine() = runTest {
        val store = store()
        store.onName("Rex")

        store.onPersona("p-teacher")
        store.onEmoji("🐺")
        assertEquals("🐺 Rex: Slow down.", store.state.value.previewLine)
        store.onPersona("p-drill")
        assertEquals("🐺 Rex: Move.", store.state.value.previewLine)

        store.onEmoji("💩") // not an allowed face
        store.onPersona("p-unknown")
        assertEquals(listOf("🐺", "p-drill"), listOf(store.state.value.emoji, store.state.value.personaId))
    }

    @Test
    fun given_aServerOlderThanCoachStyles_when_opened_then_thePreviewUsesTheMiddleOfItsThreeLines() = runTest {
        server.personas = listOf(
            PersonaPresetDto(
                "p-coach",
                "coach",
                "Coach",
                "Plans",
                sampleLines = listOf("Easy now.", "Go on.", "Push."),
            ),
        )

        assertEquals("🦖 Your coach: Go on.", store().state.value.previewLine)
    }

    @Test
    fun given_aValidForm_when_saved_then_putTheCompanion_andSaved() = runTest {
        val store = store()
        store.onName("  Rex ")

        store.save()
        runCurrent()

        val body = server.bodiesOf("PUT /v1/companion").single()
        // An M10 server still requires tone: the store no longer sets it, the DTO always writes 50.
        assertEquals("""{"name":"Rex","emoji":"🦖","personaPresetId":"p-coach","tone":50}""", body)
        val sent = Json.decodeFromString<CompanionDto>(body)
        assertEquals(listOf<SetupEvent>(SetupEvent.Saved), events)
        assertEquals(sent, repo.cachedCompanion())
    }

    @Test
    fun given_theServerRefuses_when_saved_then_anError_andTheFormStays() = runTest {
        server.on("PUT /v1/companion", json(HttpStatusCode.BadRequest, "validation_failed"))
        val store = store()
        store.onName("Rex")

        store.save()
        runCurrent()

        assertEquals(CompanionText.SETUP_FAILED, store.state.value.error)
        assertTrue(store.state.value.canSave)
        assertTrue(events.isEmpty())
    }

    @Test
    fun given_anExistingCompanion_when_opened_then_editItsValues() = runTest {
        server.companion = CompanionDto("Bolt", "🦅", "p-teacher")

        val s = store().state.value

        assertTrue(s.isEdit)
        assertEquals(CompanionText.EDIT_TITLE, s.title)
        assertEquals("🦅 Bolt: Slow down.", s.previewLine)
        assertNull(s.error)
    }

    @Test
    fun given_anExistingCompanion_when_theStylesFailToLoad_then_stillEditItsValues_withTheError() = runTest {
        server.companion = CompanionDto("Bolt", "🦅", "p-teacher")
        server.on("GET /v1/companion/personas", json(HttpStatusCode.InternalServerError, "internal"))

        val s = store().state.value

        // Not "Create your companion" with an empty name: this user already has Bolt.
        assertEquals(listOf("Bolt", "🦅"), listOf(s.name, s.emoji))
        assertTrue(s.isEdit)
        assertEquals(CompanionText.EDIT_TITLE, s.title)
        assertEquals(CompanionText.SETUP_LOAD_FAILED, s.error)
        assertFalse(s.canSave) // no style list, so nothing to save against
    }
}
