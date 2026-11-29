// Cards inside a chat reply (docs/plans/M10-interfaces.md §1, M11-interfaces.md §2). On the wire a card is a JSON
// object with a "type": "plan" (M10) or "memory" (M11). Any other type decodes to CardDto.Unknown, which the apps
// skip, so a card kind a newer server adds never breaks an older app.
package app.yeahbuddy.model.companion

import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.descriptors.buildClassSerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.JsonDecoder
import kotlinx.serialization.json.JsonEncoder
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

@Serializable(with = CardDtoSerializer::class)
sealed interface CardDto {
    /** A card type this app doesn't know; [json] is the object as received. Skipped by the UI. */
    data class Unknown(val json: JsonObject) : CardDto

    companion object {
        const val TYPE_KEY = "type"
        const val TYPE_PLAN = "plan"
        const val TYPE_MEMORY = "memory"
    }
}

/** A workout the coach proposes; the user can start or dismiss it. */
@Serializable
data class PlanCardDto(
    val id: String,
    val title: String,
    /** One of [CardStatus]. */
    val status: String,
    val estimatedMinutes: Int?,
    val exercises: List<PlanExerciseDto>,
    /** Set once the user started it (the workout id the phone made). */
    val workoutId: String? = null,
) : CardDto

@Serializable
data class PlanExerciseDto(
    val exerciseId: String,
    val name: String,
    val sets: Int,
    val repMin: Int,
    val repMax: Int,
    val restSeconds: Int?,
    val note: String? = null,
    /** Shown as "Careful: …" when the exercise clashes with a saved injury. */
    val caution: String? = null,
    /** A safer exercise for the injured area (D25): the card shows the swap and Start uses it. */
    val alternativeExerciseId: String? = null,
    /** The catalog name of [alternativeExerciseId] (null on cards saved before D25: no swap shown). */
    val alternativeName: String? = null,
    /** Why the row was swapped, one of [SwapReason]; null on cards saved before M11 means [SwapReason.INJURY]. */
    val swapReason: String? = null,
    /** The injured area(s) [caution] names, readable ("knee", "knee and lower back"); null on older cards. */
    val cautionArea: String? = null,
)

object SwapReason {
    const val INJURY = "injury"
    const val EQUIPMENT = "equipment"
}

/**
 * M11: the coach saved, changed or forgot a memory during this reply; the chat shows it as a chip with Undo.
 * [id] is the memory event id (what `POST /v1/memories/{memoryId}/undo` takes as `eventId`).
 */
@Serializable
data class MemoryCardDto(
    val id: String,
    val memoryId: String,
    /** One of [MemoryCardAction]; a newer server may send another value, which the app shows as-is. */
    val action: String,
    val text: String,
    /** One of `MemoryCategory`. */
    val category: String,
    val undone: Boolean = false,
    /** The event is still the memory's newest, at most 7 days old, and consent is current. */
    val canUndo: Boolean = true,
) : CardDto

object MemoryCardAction {
    const val SAVED = "saved"
    const val UPDATED = "updated"
    const val FORGOTTEN = "forgotten"
}

object CardStatus {
    const val PROPOSED = "proposed"
    const val STARTED = "started"
    const val DISMISSED = "dismissed"
}

/**
 * Writes a card as its own fields plus `"type"`, and reads it back by `"type"`. Works only with kotlinx Json (the only
 * format the API speaks).
 */
object CardDtoSerializer : KSerializer<CardDto> {
    override val descriptor: SerialDescriptor = buildClassSerialDescriptor("app.yeahbuddy.model.companion.CardDto")

    override fun serialize(encoder: Encoder, value: CardDto) {
        val json = (encoder as? JsonEncoder ?: throw SerializationException("CardDto is JSON only")).json
        val obj = when (value) {
            is PlanCardDto -> JsonObject(
                mapOf(CardDto.TYPE_KEY to JsonPrimitive(CardDto.TYPE_PLAN)) +
                    json.encodeToJsonElement(PlanCardDto.serializer(), value).jsonObject,
            )

            is MemoryCardDto -> JsonObject(
                mapOf(CardDto.TYPE_KEY to JsonPrimitive(CardDto.TYPE_MEMORY)) +
                    json.encodeToJsonElement(MemoryCardDto.serializer(), value).jsonObject,
            )

            is CardDto.Unknown -> value.json
        }
        encoder.encodeJsonElement(obj)
    }

    override fun deserialize(decoder: Decoder): CardDto {
        val jsonDecoder = decoder as? JsonDecoder ?: throw SerializationException("CardDto is JSON only")
        val obj = jsonDecoder.decodeJsonElement().jsonObject
        return when (obj[CardDto.TYPE_KEY]?.jsonPrimitive?.contentOrNull) {
            CardDto.TYPE_PLAN ->
                jsonDecoder.json.decodeFromJsonElement(PlanCardDto.serializer(), JsonObject(obj - CardDto.TYPE_KEY))

            CardDto.TYPE_MEMORY ->
                jsonDecoder.json.decodeFromJsonElement(MemoryCardDto.serializer(), JsonObject(obj - CardDto.TYPE_KEY))

            else -> CardDto.Unknown(obj)
        }
    }
}
