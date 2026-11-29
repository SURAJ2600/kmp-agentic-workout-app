// The REST bodies of M10 (docs/plans/M10-interfaces.md §1) as the API Json reads and writes them, including the fields
// M10 builds still need from a newer server (CompanionDto.tone, PersonaPresetDto.sampleLines).
package app.yeahbuddy.model.companion

import app.yeahbuddy.model.account.CompanionDto
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Instant

class CompanionDtosTest {

    // What the app's ApiClient uses.
    private val app = Json { ignoreUnknownKeys = true }

    // What the server's Ktor json() uses: defaults are left out.
    private val server = Json { encodeDefaults = false }

    @Test
    fun given_aCompanionWithoutTone_when_decoded_then_theLegacyTone() {
        val companion = app.decodeFromString<CompanionDto>("""{"name":"Rex","emoji":"🦖","personaPresetId":"p1"}""")

        assertEquals(CompanionDto("Rex", "🦖", "p1", tone = 50), companion)
    }

    @Test
    fun given_aCompanion_when_encodedByTheServer_then_toneIsAlwaysWritten_forM10Builds() {
        val body = server.encodeToString(CompanionDto("Rex", "🦖", "p1"))

        assertEquals("""{"name":"Rex","emoji":"🦖","personaPresetId":"p1","tone":50}""", body)
    }

    @Test
    fun given_presetsFromOldAndNewServers_when_decoded_then_sampleLineAndSampleLinesAreOptional() {
        val old = app.decodeFromString<PersonaPresetDto>(
            """{"id":"p1","key":"coach","name":"Coach","description":"d","sampleLines":["a","b","c"]}""",
        )
        val new = app.decodeFromString<PersonaPresetDto>(
            """{"id":"p1","key":"coach","name":"Real coach","description":"d","sampleLine":"Go."}""",
        )

        assertEquals(listOf("", "Go."), listOf(old.sampleLine, new.sampleLine))
        assertEquals(listOf(listOf("a", "b", "c"), emptyList()), listOf(old.sampleLines, new.sampleLines))
    }

    @Test
    fun given_messageWithPlanAndUnknownCards_when_decoded_then_planKeptAndUnknownMarked() {
        val json = """{"id":"m2","role":"assistant","kind":"chat","content":"Here's your plan.","replyToId":"m1",
            "status":"complete","creditsCharged":0,"createdAt":"2026-11-25T10:00:00Z","cards":[
            {"type":"plan","id":"c1","title":"Legs day","status":"started","estimatedMinutes":null,"exercises":[],
             "workoutId":"w1"},
            {"type":"recipe","id":"c2"}]}"""

        val message = app.decodeFromString<ChatMessageDto>(json)

        assertEquals(
            PlanCardDto("c1", "Legs day", CardStatus.STARTED, null, emptyList(), workoutId = "w1"),
            message.cards[0],
        )
        assertEquals(CardDto.Unknown::class, message.cards[1]::class)
        assertEquals(Instant.parse("2026-11-25T10:00:00Z"), message.createdAt)
    }

    @Test
    fun given_sendRequestWithDefaults_when_encoded_then_kindIsChat() {
        val body = Json { encodeDefaults = true }.encodeToString(SendMessageRequest("m1", content = "hi"))

        assertEquals("""{"id":"m1","kind":"chat","content":"hi","photoId":null,"context":null}""", body)
    }
}
