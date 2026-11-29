// The gate in front of every new turn (plan M10 §3c, interfaces §2 "Resend rules", §4). One short transaction that
// holds a per-user advisory lock, so two sends from the same user (two phones, a double tap) are decided one after
// the other and can't both slip past the limits:
//   * no companion (never made, or reset: CompanionReset takes the same lock) -> CompanionRequired;
//   * the phone's message id is the claim (not Idempotency-Key: an SSE stream can't be replayed from a JSON store);
//   * another user's id, or the same id with different text -> Conflict (nothing about the other message leaks);
//   * the same id again: complete/blocked -> Replay; streaming and fresh -> Live; failed or stale -> run again;
//   * a new message while another one is streaming -> TurnInProgress (one live turn per user);
//   * more than `messages_per_minute` turn starts (new messages AND reruns) in the last 60 s -> RateLimited (counted
//     in the database, so the limit holds across server instances).
package app.yeahbuddy.server.companion.turn

import app.yeahbuddy.model.companion.MessageKind
import app.yeahbuddy.model.companion.MessageRole
import app.yeahbuddy.model.companion.MessageStatus
import app.yeahbuddy.server.companion.ChatMessages
import app.yeahbuddy.server.companion.CompanionSettingsRepo
import app.yeahbuddy.server.companion.Companions
import app.yeahbuddy.server.core.db.readCommitted
import org.jetbrains.exposed.v1.core.IntegerColumnType
import org.jetbrains.exposed.v1.core.SortOrder
import org.jetbrains.exposed.v1.core.TextColumnType
import org.jetbrains.exposed.v1.core.and
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.core.greater
import org.jetbrains.exposed.v1.core.isNotNull
import org.jetbrains.exposed.v1.core.neq
import org.jetbrains.exposed.v1.core.statements.StatementType
import org.jetbrains.exposed.v1.jdbc.Database
import org.jetbrains.exposed.v1.jdbc.JdbcTransaction
import org.jetbrains.exposed.v1.jdbc.insertIgnore
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.update
import java.security.MessageDigest
import java.time.Clock
import java.time.Duration
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.UUID

class MessageClaim(
    private val db: Database,
    private val staleAfter: Duration,
    private val clock: Clock = Clock.systemUTC(),
) {

    suspend fun claim(uid: String, id: UUID, content: String): Claim = db.readCommitted {
        lockChatClaims(uid)
        if (!hasCompanion(uid)) return@readCommitted Claim.CompanionRequired
        val now = now()
        val hash = sha256(content)
        val existing = ChatMessages.selectAll().where { ChatMessages.id eq id }.forUpdate().singleOrNull()?.toStored()
        when {
            existing == null -> claimNew(uid, id, content, hash, now)

            existing.userId != uid || existing.role != MessageRole.USER || existing.contentHash != hash ->
                Claim.Conflict

            existing.status == MessageStatus.COMPLETE || existing.status == MessageStatus.BLOCKED ->
                Claim.Replay(existing)

            existing.status == MessageStatus.STREAMING && !existing.isStale(now) -> Claim.Live(existing)

            otherLiveTurn(uid, id, now) -> Claim.TurnInProgress

            else -> rateLimitedFor(uid, now)?.let { Claim.RateLimited(it) } ?: Claim.Run(rerun(existing, now))
        }
    }

    private fun claimNew(uid: String, id: UUID, content: String, hash: String, now: OffsetDateTime): Claim {
        val retryAfter = rateLimitedFor(uid, now)
        return when {
            otherLiveTurn(uid, id, now) -> Claim.TurnInProgress
            retryAfter != null -> Claim.RateLimited(retryAfter)
            else -> insert(uid, id, content, hash, now)
        }
    }

    /**
     * Seconds until [uid] may start another turn, or null while under `messages_per_minute` starts in the last 60 s.
     * A start = a reply row: every turn (a new message or a rerun of a failed one) opens exactly one, and reply rows
     * are never deleted (superseded ones are only hidden from history), so reruns of one id count each time.
     */
    private fun rateLimitedFor(uid: String, now: OffsetDateTime): Long? {
        val limit = CompanionSettingsRepo.read().messagesPerMinute
        val window = ChatMessages.selectAll()
            .where {
                (ChatMessages.userId eq uid) and (ChatMessages.role eq MessageRole.ASSISTANT) and
                    ChatMessages.replyToId.isNotNull() and (ChatMessages.createdAt greater now.minus(RATE_WINDOW))
            }
            .orderBy(ChatMessages.createdAt to SortOrder.DESC)
            .limit(limit)
            .map { it[ChatMessages.createdAt] }
        if (window.size < limit) return null
        val frees = window.last().plus(RATE_WINDOW) // when the oldest start in the window leaves it
        return ((Duration.between(now, frees).toMillis() + MILLIS_PER_SECOND - 1) / MILLIS_PER_SECOND).coerceAtLeast(1)
    }

    private fun insert(uid: String, id: UUID, content: String, hash: String, now: OffsetDateTime): Claim {
        val inserted = ChatMessages.insertIgnore {
            it[ChatMessages.id] = id
            it[userId] = uid
            it[role] = MessageRole.USER
            it[kind] = MessageKind.CHAT
            it[ChatMessages.content] = content
            it[contentHash] = hash
            it[status] = MessageStatus.STREAMING
            it[createdAt] = now
            it[updatedAt] = now
        }.insertedCount
        // 0 = the same id was just inserted by another user's request (their lock isn't ours).
        return if (inserted == 0) Claim.Conflict else Claim.Run(StoredMessage.newUser(id, uid, content, now))
    }

    private fun hasCompanion(uid: String): Boolean = Companions.selectAll().where { Companions.userId eq uid }.any()

    /** Another message of [uid] is streaming and not stale: a turn is running somewhere. */
    private fun otherLiveTurn(uid: String, id: UUID, now: OffsetDateTime): Boolean = ChatMessages.selectAll()
        .where {
            (ChatMessages.userId eq uid) and (ChatMessages.role eq MessageRole.USER) and (ChatMessages.id neq id) and
                (ChatMessages.status eq MessageStatus.STREAMING) and
                (ChatMessages.updatedAt greater now.minus(staleAfter))
        }
        .any()

    private fun rerun(message: StoredMessage, now: OffsetDateTime): StoredMessage {
        ChatMessages.update({ ChatMessages.id eq message.id }) {
            it[status] = MessageStatus.STREAMING
            it[errorCode] = null
            it[updatedAt] = now
        }
        return message.copy(status = MessageStatus.STREAMING, errorCode = null, updatedAt = now)
    }

    private fun StoredMessage.isStale(now: OffsetDateTime) = updatedAt.isBefore(now.minus(staleAfter))

    private fun now(): OffsetDateTime = OffsetDateTime.now(clock).withOffsetSameInstant(ZoneOffset.UTC)

    companion object {
        /** First key of the two-int advisory lock: "companion message claim" (any fixed number unique in the app). */
        const val LOCK_NAMESPACE = 10_010
        val RATE_WINDOW: Duration = Duration.ofSeconds(60)
        private const val MILLIS_PER_SECOND = 1_000L

        fun sha256(text: String): String =
            MessageDigest.getInstance("SHA-256").digest(text.toByteArray()).joinToString("") { "%02x".format(it) }
    }
}

sealed interface Claim {
    /** Start a turn for [message] (new, failed before, or left streaming by a dead instance). */
    data class Run(val message: StoredMessage) : Claim

    /** Already answered: send the stored reply again. */
    data class Replay(val message: StoredMessage) : Claim

    /** A turn for this message is running (here: attach to it; elsewhere: 409 turn_in_progress). */
    data class Live(val message: StoredMessage) : Claim

    data object TurnInProgress : Claim

    /** [uid] has no companion (never made one, or it was reset). */
    data object CompanionRequired : Claim

    data object Conflict : Claim

    data class RateLimited(val retryAfterSeconds: Long) : Claim
}

/**
 * Serialises [uid]'s message claims until the transaction ends (bound parameters; no table lock). The companion reset
 * takes it too, so a claim decides before the reset or after it, never in between.
 */
fun JdbcTransaction.lockChatClaims(uid: String) {
    exec(
        "SELECT pg_advisory_xact_lock(?, hashtext(?))",
        listOf(IntegerColumnType() to MessageClaim.LOCK_NAMESPACE, TextColumnType() to uid),
        StatementType.SELECT,
    ) { }
}
