// Contract test for the reply stream (docs/plans/M10-interfaces.md §2): every event encodes to the exact SSE frame
// the contract shows and decodes back to the same event; unknown events and card types never break the reader.
package app.yeahbuddy.model.companion

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant

class StreamEventsTest {

    @Test
    fun given_eachEvent_when_encoded_then_itIsTheContractFrame() {
        val cases = listOf(
            CompanionStreamEvent.Delta("Hi") to """event: delta
data: {"text":"Hi"}

""",
            CompanionStreamEvent.Credits(3, RESETS_AT) to """event: credits
data: {"remainingToday":3,"resetsAt":"2026-11-26T00:00:00Z"}

""",
            CompanionStreamEvent.Done("m1", 0, MessageStatus.COMPLETE) to """event: done
data: {"messageId":"m1","creditsCharged":0,"status":"complete"}

""",
            CompanionStreamEvent.Error(StreamErrorCode.TURN_TIMEOUT, "Too slow") to """event: error
data: {"code":"turn_timeout","message":"Too slow"}

""",
            CompanionStreamEvent.Error(StreamErrorCode.CREDITS_EXHAUSTED, "Out", RESETS_AT) to """event: error
data: {"code":"credits_exhausted","message":"Out","resetsAt":"2026-11-26T00:00:00Z"}

""",
        )

        cases.forEach { (event, frame) -> assertEquals(frame, SseEventCodec.encode(event)) }
    }

    @Test
    fun given_cardEvent_when_encoded_then_theCardCarriesTypePlan() {
        val frame = SseEventCodec.encode(CompanionStreamEvent.Card(planCard()))

        val (name, data) = parseFrame(frame)
        assertEquals("card", name)
        assertEquals(Json.parseToJsonElement(CARD_EVENT_JSON), Json.parseToJsonElement(data))
    }

    @Test
    fun given_memoryCardEvent_when_encoded_then_itIsTheM11ContractFrame() {
        val frame = SseEventCodec.encode(CompanionStreamEvent.Card(memoryCard().copy(canUndo = false)))

        val (name, data) = parseFrame(frame)
        assertEquals("card", name)
        assertEquals(Json.parseToJsonElement(MEMORY_CARD_EVENT_JSON), Json.parseToJsonElement(data))
    }

    @Test
    fun given_eachEvent_when_encodedThenDecoded_then_itIsTheSameEvent() {
        val events = listOf(
            CompanionStreamEvent.Delta("Here's your plan. "),
            CompanionStreamEvent.Card(planCard()),
            CompanionStreamEvent.Card(memoryCard()),
            CompanionStreamEvent.Credits(3, RESETS_AT),
            CompanionStreamEvent.Done("m1", 0, MessageStatus.BLOCKED),
            CompanionStreamEvent.Error(StreamErrorCode.MODEL_UNAVAILABLE, "Down", null),
            CompanionStreamEvent.Error(StreamErrorCode.CREDITS_EXHAUSTED, "Out", RESETS_AT),
        )

        events.forEach { event ->
            val (name, data) = parseFrame(SseEventCodec.encode(event))
            assertEquals(event, SseEventCodec.decode(name, data))
        }
    }

    @Test
    fun given_textWithNewlinesAndFakeFrames_when_encoded_then_dataStaysOneLine() {
        val hostile = "line one\nevent: done\ndata: {}\n\nline \r two"

        val frame = SseEventCodec.encode(CompanionStreamEvent.Delta(hostile))

        // A frame is exactly "event:" line + "data:" line + blank line: nothing in the text can end it early.
        assertEquals(3, frame.split("\n").size - 1)
        val (name, data) = parseFrame(frame)
        assertEquals(CompanionStreamEvent.Delta(hostile), SseEventCodec.decode(name, data))
    }

    @Test
    fun given_unknownCardType_when_decoded_then_itIsUnknownWithTheRawJson() {
        val data = """{"card":{"type":"meal","id":"c9","kcal":500}}"""

        val event = SseEventCodec.decode("card", data)

        val card = (event as CompanionStreamEvent.Card).card
        assertTrue(card is CardDto.Unknown)
        assertEquals(JsonPrimitive("meal"), card.json["type"])
    }

    @Test
    fun given_cardWithoutType_when_decoded_then_itIsUnknown() {
        val event = SseEventCodec.decode("card", """{"card":{"id":"c9"}}""")

        assertEquals(CompanionStreamEvent.Card(CardDto.Unknown(JsonObject(mapOf("id" to JsonPrimitive("c9"))))), event)
    }

    @Test
    fun given_unknownEventName_when_decoded_then_null() {
        assertNull(SseEventCodec.decode("memory", """{"text":"x"}"""))
    }

    @Test
    fun given_brokenData_when_decoded_then_null() {
        assertNull(SseEventCodec.decode("delta", "{not json"))
        assertNull(SseEventCodec.decode("done", """{"messageId":"m1"}"""))
    }

    @Test
    fun given_newFieldsFromANewerServer_when_decoded_then_theyAreIgnored() {
        val event = SseEventCodec.decode("delta", """{"text":"Hi","lang":"en"}""")

        assertEquals(CompanionStreamEvent.Delta("Hi"), event)
    }

    private fun parseFrame(frame: String): Pair<String, String> {
        assertTrue(frame.endsWith("\n\n"), "frame must end with a blank line")
        val lines = frame.removeSuffix("\n\n").split("\n")
        assertEquals(2, lines.size, "one event line and one data line: $frame")
        return lines[0].removePrefix("event: ") to lines[1].removePrefix("data: ")
    }

    private companion object {
        val RESETS_AT = Instant.parse("2026-11-26T00:00:00Z")

        fun planCard() = PlanCardDto(
            id = "c1",
            title = "Push day",
            status = CardStatus.PROPOSED,
            estimatedMinutes = 25,
            exercises = listOf(
                PlanExerciseDto("e1", "Bench press", 3, 8, 12, 90, caution = "Shoulder", alternativeExerciseId = "e2"),
            ),
        )

        fun memoryCard() = MemoryCardDto(
            id = "ev1",
            memoryId = "mem1",
            action = MemoryCardAction.SAVED,
            text = "Left knee injured",
            category = "injury",
        )

        const val MEMORY_CARD_EVENT_JSON = """{"card":{"type":"memory","id":"ev1","memoryId":"mem1","action":"saved",
            "text":"Left knee injured","category":"injury","canUndo":false}}"""

        const val CARD_EVENT_JSON = """{"card":{"type":"plan","id":"c1","title":"Push day","status":"proposed",
            "estimatedMinutes":25,"exercises":[{"exerciseId":"e1","name":"Bench press","sets":3,"repMin":8,
            "repMax":12,"restSeconds":90,"caution":"Shoulder","alternativeExerciseId":"e2"}]}}"""
    }
}
