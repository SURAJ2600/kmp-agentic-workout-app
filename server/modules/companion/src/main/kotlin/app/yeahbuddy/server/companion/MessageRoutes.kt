// The chat routes (docs/plans/M10-interfaces.md §1–§4), mounted inside /v1/companion by companionRoutes():
//   POST /messages               send; answers text/event-stream (or a plain HTTP error if the turn fails first)
//   GET  /messages               history pages, newest first
//   GET  /messages/{id}          one message + its reply (partial while the turn runs here)
//   POST /messages/{id}/report   report a coach reply
//   POST /cards/{id}/confirm     the phone started the plan card's workout
//   POST /cards/{id}/dismiss
// Ids in the path that aren't UUIDs answer 404, like ids of another user (nothing is revealed).
package app.yeahbuddy.server.companion

import app.yeahbuddy.model.companion.CardConfirmRequest
import app.yeahbuddy.model.companion.ChatLimits
import app.yeahbuddy.model.companion.ChatMessageDto
import app.yeahbuddy.model.companion.CompanionStreamEvent
import app.yeahbuddy.model.companion.MessageKind
import app.yeahbuddy.model.companion.MessagePage
import app.yeahbuddy.model.companion.MessageRole
import app.yeahbuddy.model.companion.MessageStatus
import app.yeahbuddy.model.companion.MessageWithReply
import app.yeahbuddy.model.companion.ReportReason
import app.yeahbuddy.model.companion.ReportRequest
import app.yeahbuddy.model.companion.SendMessageRequest
import app.yeahbuddy.server.companion.CompanionValidation.valid
import app.yeahbuddy.server.companion.turn.Claim
import app.yeahbuddy.server.companion.turn.LiveTurn
import app.yeahbuddy.server.companion.turn.PageCursor
import app.yeahbuddy.server.companion.turn.StoredMessage
import app.yeahbuddy.server.companion.turn.respondSse
import app.yeahbuddy.server.core.auth.user
import app.yeahbuddy.server.core.http.ApiException
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.ApplicationCall
import io.ktor.server.plugins.callid.callId
import io.ktor.server.request.receive
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import kotlinx.coroutines.flow.asFlow
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.Base64
import java.util.UUID
import kotlin.time.Instant

internal fun Route.messageRoutes(dependencies: Lazy<CompanionApi>) {
    val api by dependencies
    post("/messages") { call.sendMessage(api) }
    get("/messages") { call.historyPage(api) }
    get("/messages/{id}") { call.oneMessage(api) }
    post("/messages/{id}/report") { call.reportReply(api) }
    post("/cards/{id}/confirm") { call.confirmCard(api) }
    post("/cards/{id}/dismiss") { call.dismissCard(api) }
}

private suspend fun ApplicationCall.sendMessage(api: CompanionApi) {
    requireAccount()
    val request = receive<SendMessageRequest>()
    val id = CompanionValidation.uuid(request.id, "id")
    val content = request.content.trim()
    valid(content.isNotEmpty() && content.length <= ChatLimits.CONTENT_MAX) {
        "content must be 1..${ChatLimits.CONTENT_MAX} characters"
    }
    valid(request.kind == MessageKind.CHAT && request.photoId == null && request.context == null) {
        "only kind \"chat\" without photoId or context is supported"
    }
    val uid = user.uid
    api.requireActive(uid, withConsent = true)
    when (val claim = api.claims.claim(uid, id, content)) {
        is Claim.Replay -> respondSse(replay(api, uid, claim.message).asFlow(), api.config.heartbeatMs)
        is Claim.Live -> respondSse(attach(api, id).stream(), api.config.heartbeatMs)
        is Claim.Run -> respondSse(start(api, uid, claim.message).stream(), api.config.heartbeatMs)
        else -> throw refused(claim)
    }
}

/** The turn for [id] running on this instance; on another one -> 409 turn_in_progress. */
private fun attach(api: CompanionApi, id: UUID): LiveTurn = api.registry[id] ?: throw turnInProgress()

/** Starts the turn and waits for its first event (lazy commit): a turn that fails before it answers as plain HTTP. */
private suspend fun ApplicationCall.start(api: CompanionApi, uid: String, message: StoredMessage): LiveTurn {
    val live = api.turns.start(uid, message, api.settings.current(), callId)
        ?: api.registry[message.id]
        ?: throw turnInProgress()
    live.first()
    live.failedBeforeStart?.let { throw it }
    return live
}

private fun refused(claim: Claim): ApiException = when (claim) {
    is Claim.RateLimited -> ApiException(
        HttpStatusCode.TooManyRequests,
        "rate_limited",
        "Too many messages; wait a moment",
        headers = mapOf(HttpHeaders.RetryAfter to claim.retryAfterSeconds.toString()),
    )

    Claim.TurnInProgress -> turnInProgress()

    Claim.CompanionRequired -> ApiException(
        HttpStatusCode.Conflict,
        "companion_required",
        "Create your companion first",
    )

    else -> ApiException.conflict("This message id is already used")
}

/** A finished turn sent again: the whole reply as one delta, its cards, then done. No model call. */
private suspend fun replay(api: CompanionApi, uid: String, message: StoredMessage): List<CompanionStreamEvent> {
    val reply = api.chat.withReply(uid, message.id)?.second
        ?: return listOf(CompanionStreamEvent.Error("internal", "Something went wrong"))
    val cards = api.memoryCards.forReplies(uid, mapOf(reply.id to message.id))[reply.id].orEmpty() +
        api.cards.cardsOf(uid, listOf(reply.id))[reply.id].orEmpty()
    return listOfNotNull(reply.content.takeIf { it.isNotEmpty() }?.let { CompanionStreamEvent.Delta(it) }) +
        cards.map { CompanionStreamEvent.Card(it) } +
        CompanionStreamEvent.Done(reply.id.toString(), reply.creditsCharged, reply.status)
}

private suspend fun ApplicationCall.historyPage(api: CompanionApi) {
    requireActive(api)
    val limit = request.queryParameters["limit"]?.let { it.toIntOrNull() ?: 0 } ?: DEFAULT_PAGE
    valid(limit in 1..MAX_PAGE) { "limit must be 1..$MAX_PAGE" }
    val cursor = request.queryParameters["cursor"]?.let {
        decodeCursor(it)
            ?: throw ApiException.badRequest("bad cursor")
    }
    val page = api.chat.page(user.uid, cursor, limit)
    val next = page.takeIf { it.size == limit }?.last()?.let { encodeCursor(PageCursor(it.createdAt, it.id)) }
    respond(MessagePage(api.toDtos(user.uid, page), next))
}

private suspend fun ApplicationCall.oneMessage(api: CompanionApi) {
    requireActive(api)
    val uid = user.uid
    val id = pathId()
    var found = api.chat.withReply(uid, id) ?: throw notFound()
    val staleBefore = OffsetDateTime.now(ZoneOffset.UTC).minus(api.config.staleStreaming)
    val dead = listOfNotNull(found.first, found.second)
        .filter { it.status == MessageStatus.STREAMING && it.updatedAt.isBefore(staleBefore) }
    if (dead.isNotEmpty() && api.registry[id] == null) {
        api.chat.failStale(uid, dead.map { it.id }, staleBefore) // read repair: the instance running it is gone
        found = api.chat.withReply(uid, id) ?: throw notFound()
    }
    val (message, reply) = found
    val dtos = api.toDtos(uid, listOfNotNull(message, reply))
    respond(MessageWithReply(dtos.first(), dtos.getOrNull(1)))
}

private suspend fun ApplicationCall.reportReply(api: CompanionApi) {
    requireActive(api)
    val body = receive<ReportRequest>()
    valid(body.reason in ReportReason.ALL) { "reason must be one of ${ReportReason.ALL.joinToString()}" }
    val comment = body.comment?.trim()?.ifEmpty { null }
    valid((comment?.length ?: 0) <= ReportReason.COMMENT_MAX) { "comment must be at most ${ReportReason.COMMENT_MAX}" }
    val id = pathId()
    if (!api.chat.report(user.uid, id, body.reason, comment)) throw notFound()
    respond(HttpStatusCode.NoContent)
}

private suspend fun ApplicationCall.confirmCard(api: CompanionApi) {
    requireConsent(api)
    val workoutId = CompanionValidation.uuid(receive<CardConfirmRequest>().workoutId, "workoutId")
    val cardId = pathId()
    when (api.cards.confirm(user.uid, cardId, workoutId)) {
        CardRepository.Change.DONE -> respond(CardConfirmRequest(workoutId.toString()))
        CardRepository.Change.NOT_FOUND -> throw notFound()
        CardRepository.Change.CONFLICT -> throw ApiException.conflict("This card was started with another workout")
    }
}

private suspend fun ApplicationCall.dismissCard(api: CompanionApi) {
    requireConsent(api)
    val cardId = pathId()
    when (api.cards.dismiss(user.uid, cardId)) {
        CardRepository.Change.DONE -> respond(HttpStatusCode.NoContent)
        CardRepository.Change.NOT_FOUND -> throw notFound()
        CardRepository.Change.CONFLICT -> throw ApiException.conflict("A started card can't be dismissed")
    }
}

/**
 * Messages as the apps see them: cards under replies (memory chips first, built from the memory events of the message
 * each reply answers); a reply streaming HERE shows its text so far.
 */
private suspend fun CompanionApi.toDtos(uid: String, messages: List<StoredMessage>): List<ChatMessageDto> {
    val replies = messages.filter { it.role == MessageRole.ASSISTANT }
    val cards = cards.cardsOf(uid, replies.map { it.id })
    val chips = memoryCards.forReplies(uid, replies.mapNotNull { r -> r.replyToId?.let { r.id to it } }.toMap())
    return messages.map { m ->
        val partial = m.replyToId?.takeIf { m.status == MessageStatus.STREAMING }?.let { registry[it]?.text() }
        ChatMessageDto(
            id = m.id.toString(),
            role = m.role,
            kind = m.kind,
            content = partial ?: m.content,
            cards = chips[m.id].orEmpty() + cards[m.id].orEmpty(),
            replyToId = m.replyToId?.toString(),
            status = m.status,
            creditsCharged = m.creditsCharged,
            createdAt = Instant.fromEpochSeconds(m.createdAt.toEpochSecond(), m.createdAt.nano),
        )
    }
}

/** The {id} in the path; 404 when it isn't a UUID (it can't be one of the caller's). */
private fun ApplicationCall.pathId(): UUID =
    parameters["id"]?.let { runCatching { UUID.fromString(it) }.getOrNull()?.takeIf { id -> id.toString() == it } }
        ?: throw notFound()

private fun notFound() = ApiException.notFound("Not found")

private fun turnInProgress() =
    ApiException(HttpStatusCode.Conflict, "turn_in_progress", "Your coach is still answering this message")

// Cursor = base64url("<epoch micros>:<message id>") of the last message on the page: opaque to the apps.
private fun encodeCursor(cursor: PageCursor): String {
    val micros = cursor.createdAt.toEpochSecond() * MICROS + cursor.createdAt.nano / NANOS_PER_MICRO
    return Base64.getUrlEncoder().withoutPadding().encodeToString("$micros:${cursor.id}".toByteArray())
}

private fun decodeCursor(text: String): PageCursor? = runCatching {
    val (micros, id) = String(Base64.getUrlDecoder().decode(text)).split(":", limit = 2)
    val instant = java.time.Instant.EPOCH.plus(micros.toLong(), java.time.temporal.ChronoUnit.MICROS)
    PageCursor(OffsetDateTime.ofInstant(instant, ZoneOffset.UTC), UUID.fromString(id))
}.getOrNull()

private const val DEFAULT_PAGE = 30
private const val MAX_PAGE = 50
private const val MICROS = 1_000_000L
private const val NANOS_PER_MICRO = 1_000
