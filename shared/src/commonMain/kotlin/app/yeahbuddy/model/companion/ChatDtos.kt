// M10 chat bodies (docs/plans/M10-interfaces.md §1): sending a message, reading messages back, reporting a reply and
// confirming a plan card. Enum-like fields are plain Strings (constants below) so a value a newer server adds still
// decodes in an older app.
package app.yeahbuddy.model.companion

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import kotlin.time.Instant

/** Body of `POST /v1/companion/messages`. [id] is a UUID made on the phone, so a resend is the same message. */
@Serializable
data class SendMessageRequest(
    val id: String,
    /** M10: must be [MessageKind.CHAT]. */
    val kind: String = MessageKind.CHAT,
    val content: String,
    /** M10: must be null. */
    val photoId: String? = null,
    /** M10: must be null. */
    val context: JsonObject? = null,
)

@Serializable
data class ChatMessageDto(
    val id: String,
    /** One of [MessageRole]. */
    val role: String,
    /** One of [MessageKind]. */
    val kind: String,
    val content: String,
    val cards: List<CardDto> = emptyList(),
    val replyToId: String? = null,
    /** One of [MessageStatus]. */
    val status: String,
    val creditsCharged: Int = 0,
    val createdAt: Instant,
)

/** Body of `GET /v1/companion/messages` (newest first). */
@Serializable
data class MessagePage(val items: List<ChatMessageDto>, val nextCursor: String? = null)

/** Body of `GET /v1/companion/messages/{id}`: the user message and its reply (partial while still streaming). */
@Serializable
data class MessageWithReply(val message: ChatMessageDto, val reply: ChatMessageDto? = null)

/** Body of `POST /v1/companion/messages/{id}/report`. */
@Serializable
data class ReportRequest(
    /** One of [ReportReason]. */
    val reason: String,
    /** At most [ReportReason.COMMENT_MAX] characters. */
    val comment: String? = null,
)

/** Body (and answer) of `POST /v1/companion/cards/{cardId}/confirm`: the workout the phone started from the card. */
@Serializable
data class CardConfirmRequest(val workoutId: String)

object MessageRole {
    const val USER = "user"
    const val ASSISTANT = "assistant"
    const val SYSTEM_NOTICE = "system_notice"
}

object MessageKind {
    const val CHAT = "chat"
    const val PROACTIVE = "proactive"
    const val VOICE_LOG = "voice_log"
    const val PHOTO = "photo"
}

object MessageStatus {
    const val STREAMING = "streaming"
    const val COMPLETE = "complete"
    const val FAILED = "failed"

    /** Moderation replaced the answer with a notice. */
    const val BLOCKED = "blocked"
}

object ReportReason {
    const val UNSAFE = "unsafe"
    const val WRONG = "wrong"
    const val OFFENSIVE = "offensive"
    const val NOT_HELPFUL = "not_helpful"
    const val OTHER = "other"
    const val COMMENT_MAX = 500

    val ALL = listOf(UNSAFE, WRONG, OFFENSIVE, NOT_HELPFUL, OTHER)
}

/** Limits on a message the user sends. */
object ChatLimits {
    const val CONTENT_MAX = 2000
}
