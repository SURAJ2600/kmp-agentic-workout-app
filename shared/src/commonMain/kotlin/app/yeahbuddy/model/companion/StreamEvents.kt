// M10 reply stream (docs/plans/M10-interfaces.md §2–§3). POST /v1/companion/messages answers with Server-Sent Events:
// `event: <name>\ndata: <one-line JSON>\n\n`. The server writes them with SseEventCodec.encode and the phone's line
// reader hands each (name, data) pair to SseEventCodec.decode, so both sides share one definition of the format.
package app.yeahbuddy.model.companion

import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlin.time.Instant

sealed interface CompanionStreamEvent {
    /** Text to append to the reply, in order. */
    @Serializable
    data class Delta(val text: String) : CompanionStreamEvent

    /** A card, sent after it is saved. */
    @Serializable
    data class Card(val card: CardDto) : CompanionStreamEvent

    /** Defined for M08; M10 never sends it. */
    @Serializable
    data class Credits(val remainingToday: Int, val resetsAt: Instant) : CompanionStreamEvent

    /** The last event of a finished turn. [status] is [MessageStatus.COMPLETE] or [MessageStatus.BLOCKED]. */
    @Serializable
    data class Done(val messageId: String, val creditsCharged: Int, val status: String) : CompanionStreamEvent

    /** The last event of a turn that failed after it started; [code] is one of [StreamErrorCode]. */
    @Serializable
    data class Error(val code: String, val message: String, val resetsAt: Instant? = null) : CompanionStreamEvent
}

/** `error` event codes. */
object StreamErrorCode {
    const val MODEL_UNAVAILABLE = "model_unavailable"
    const val COMPANION_PAUSED = "companion_paused"
    const val CREDITS_EXHAUSTED = "credits_exhausted"
    const val SUBSCRIPTION_REQUIRED = "subscription_required"
    const val TURN_TIMEOUT = "turn_timeout"
    const val INTERNAL = "internal"
}

object SseEventCodec {
    const val DELTA = "delta"
    const val CARD = "card"
    const val CREDITS = "credits"
    const val DONE = "done"
    const val ERROR = "error"

    /** The keep-alive comment the server sends every 15 s once the stream started. Readers ignore it. */
    const val PING = ": ping\n\n"

    // Compact output (one line: newlines inside strings become \n), no "resetsAt": null, tolerant of new fields.
    private val json = Json {
        ignoreUnknownKeys = true
        explicitNulls = false
    }

    /** One whole SSE frame, ready to write and flush. */
    fun encode(event: CompanionStreamEvent): String {
        val (name, data) = when (event) {
            is CompanionStreamEvent.Delta ->
                DELTA to
                    json.encodeToString(CompanionStreamEvent.Delta.serializer(), event)

            is CompanionStreamEvent.Card -> CARD to json.encodeToString(CompanionStreamEvent.Card.serializer(), event)

            is CompanionStreamEvent.Credits ->
                CREDITS to json.encodeToString(CompanionStreamEvent.Credits.serializer(), event)

            is CompanionStreamEvent.Done -> DONE to json.encodeToString(CompanionStreamEvent.Done.serializer(), event)

            is CompanionStreamEvent.Error ->
                ERROR to
                    json.encodeToString(CompanionStreamEvent.Error.serializer(), event)
        }
        return "event: $name\ndata: $data\n\n"
    }

    /**
     * The event for one frame's [name] and [data], or null when the name is unknown (a newer server's event) or the
     * data can't be read. Callers skip null; a stream that ends without `done`/`error` is the caller's error.
     */
    fun decode(name: String, data: String): CompanionStreamEvent? {
        val serializer: KSerializer<out CompanionStreamEvent> = when (name) {
            DELTA -> CompanionStreamEvent.Delta.serializer()
            CARD -> CompanionStreamEvent.Card.serializer()
            CREDITS -> CompanionStreamEvent.Credits.serializer()
            DONE -> CompanionStreamEvent.Done.serializer()
            ERROR -> CompanionStreamEvent.Error.serializer()
            else -> return null
        }
        return try {
            json.decodeFromString(serializer, data)
        } catch (_: SerializationException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        }
    }
}
