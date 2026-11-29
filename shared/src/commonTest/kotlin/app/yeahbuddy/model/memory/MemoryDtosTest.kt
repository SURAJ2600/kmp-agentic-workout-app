// Contract test for the M11 memory bodies and the memory card (docs/plans/M11-interfaces.md §1–§2): the JSON names
// are exactly the contract's, and an M10-shaped card or an unknown memory action never breaks the reader.
package app.yeahbuddy.model.memory

import app.yeahbuddy.model.companion.CardDto
import app.yeahbuddy.model.companion.MemoryCardAction
import app.yeahbuddy.model.companion.MemoryCardDto
import app.yeahbuddy.model.companion.PlanCardDto
import app.yeahbuddy.model.companion.PlanExerciseDto
import app.yeahbuddy.model.companion.SwapReason
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.time.Instant

class MemoryDtosTest {

    // What the app's ApiClient uses.
    private val app = Json { ignoreUnknownKeys = true }

    @Test
    fun given_listResponse_when_decoded_then_everyContractFieldIsRead() {
        val json = """{"items":[{"id":"mem1","category":"injury","text":"Left knee injured","severity":"high",
            "source":"chat","editedByUser":false,"expiresAt":"2026-11-29T00:00:00Z","revision":2,
            "createdAt":"2026-11-16T10:00:00Z","updatedAt":"2026-11-17T10:00:00Z"},
            {"id":"mem2","category":"schedule","text":"Trains mornings","source":"onboarding","editedByUser":true,
            "revision":1,"createdAt":"2026-11-02T10:00:00Z","updatedAt":"2026-11-02T10:00:00Z"}],"count":2}"""

        val list = app.decodeFromString<MemoryListResponse>(json)

        assertEquals(2, list.count)
        assertEquals(knee(), list.items[0])
        assertNull(list.items[1].severity)
        assertNull(list.items[1].expiresAt)
        assertEquals(MemorySource.ONBOARDING, list.items[1].source)
    }

    @Test
    fun given_eachBody_when_encodedThenDecoded_then_itIsTheSame() {
        assertEquals(knee(), roundTrip(knee()))
        assertEquals(MemoryListResponse(listOf(knee()), 1), roundTrip(MemoryListResponse(listOf(knee()), 1)))
        assertEquals(MemoryPatchRequest(2, "Right knee", null), roundTrip(MemoryPatchRequest(2, "Right knee", null)))
        assertEquals(MemoryUndoRequest("ev1"), roundTrip(MemoryUndoRequest("ev1")))
        assertEquals(MemoryUndoResponse(true, null), roundTrip(MemoryUndoResponse(true, null)))
        assertEquals(MemoryUndoResponse(true, knee()), roundTrip(MemoryUndoResponse(true, knee())))
    }

    @Test
    fun given_patchWithOnlyText_when_encoded_then_itUsesTheContractNames() {
        val body = Json.encodeToString(MemoryPatchRequest.serializer(), MemoryPatchRequest(3, text = "Right knee"))

        assertEquals(Json.parseToJsonElement("""{"revision":3,"text":"Right knee"}"""), Json.parseToJsonElement(body))
    }

    @Test
    fun given_memoryCard_when_decoded_then_itIsAMemoryCardDto() {
        val json = """{"type":"memory","id":"ev1","memoryId":"mem1","action":"saved","text":"Left knee injured",
            "category":"injury","undone":false,"canUndo":true}"""

        val card = app.decodeFromString(CardDto.serializer(), json)

        assertEquals(memoryCard(), card)
    }

    @Test
    fun given_memoryCard_when_encoded_then_itCarriesTypeMemoryAndTheContractFields() {
        val card = memoryCard().copy(undone = true, canUndo = false)

        val encoded = Json.encodeToJsonElement(CardDto.serializer(), card).jsonObject

        assertEquals(JsonPrimitive(CardDto.TYPE_MEMORY), encoded["type"])
        assertEquals(setOf("type", "id", "memoryId", "action", "text", "category", "undone", "canUndo"), encoded.keys)
        assertEquals(card, Json.decodeFromJsonElement(CardDto.serializer(), encoded))
    }

    @Test
    fun given_memoryCardWithoutFlags_when_decoded_then_notUndoneAndUndoable() {
        val json = """{"type":"memory","id":"ev1","memoryId":"mem1","action":"saved","text":"Left knee injured",
            "category":"injury"}"""

        val card = app.decodeFromString(CardDto.serializer(), json) as MemoryCardDto

        assertEquals(false, card.undone)
        assertEquals(true, card.canUndo)
    }

    @Test
    fun given_unknownMemoryAction_when_decoded_then_theCardStaysReadable() {
        val json = """{"type":"memory","id":"ev2","memoryId":"mem1","action":"merged","text":"Left knee injured",
            "category":"injury","undone":false,"canUndo":false}"""

        val card = app.decodeFromString(CardDto.serializer(), json)

        assertEquals(memoryCard().copy(id = "ev2", action = "merged", canUndo = false), card)
    }

    @Test
    fun given_m10PlanCardWithoutSwapReason_when_decoded_then_itDecodesWithNullReason() {
        val json = """{"type":"plan","id":"c1","title":"Legs","status":"proposed","estimatedMinutes":30,
            "exercises":[{"exerciseId":"e1","name":"Bodyweight Squat","sets":3,"repMin":8,"repMax":12,
            "restSeconds":60,"caution":"Knee","alternativeExerciseId":"e2","alternativeName":"Glute bridge"}]}"""

        val card = app.decodeFromString(CardDto.serializer(), json) as PlanCardDto

        assertNull(card.exercises.single().swapReason)
        assertEquals("Glute bridge", card.exercises.single().alternativeName)
    }

    @Test
    fun given_planRowWithEquipmentSwap_when_encodedThenDecoded_then_reasonKept() {
        val row = PlanExerciseDto(
            "e1", "Barbell squat", 3, 5, 5, 120,
            alternativeExerciseId = "e3", alternativeName = "Goblet squat", swapReason = SwapReason.EQUIPMENT,
        )

        val encoded = Json.encodeToJsonElement(PlanExerciseDto.serializer(), row).jsonObject

        assertEquals(JsonPrimitive("equipment"), encoded["swapReason"])
        assertEquals(row, Json.decodeFromJsonElement(PlanExerciseDto.serializer(), encoded))
    }

    @Test
    fun given_categoryLists_when_read_then_scheduleIsNotAGroup() {
        assertEquals(7, MemoryCategory.ALL.size)
        assertEquals(
            listOf("injury", "goal", "equipment", "preference", "diet", "other"),
            MemoryCategory.GROUP_ORDER,
        )
    }

    private inline fun <reified T> roundTrip(value: T): T = app.decodeFromString(Json.encodeToString(value))

    private companion object {
        fun knee() = MemoryDto(
            id = "mem1",
            category = MemoryCategory.INJURY,
            text = "Left knee injured",
            severity = "high",
            source = MemorySource.CHAT,
            editedByUser = false,
            expiresAt = Instant.parse("2026-11-29T00:00:00Z"),
            revision = 2,
            createdAt = Instant.parse("2026-11-16T10:00:00Z"),
            updatedAt = Instant.parse("2026-11-17T10:00:00Z"),
        )

        fun memoryCard() = MemoryCardDto(
            id = "ev1",
            memoryId = "mem1",
            action = MemoryCardAction.SAVED,
            text = "Left knee injured",
            category = MemoryCategory.INJURY,
        )
    }
}
