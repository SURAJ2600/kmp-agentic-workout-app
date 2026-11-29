// companion.chat_messages outside the claim: the reply row of a turn, the end of a turn (both rows in one short
// transaction: no transaction stays open while a turn streams, the pool has 5 connections), reading messages back
// and reporting a reply. Every query is scoped to the token's user id; another user's id reads as "not found".
package app.yeahbuddy.server.companion.turn

import app.yeahbuddy.model.companion.MessageKind
import app.yeahbuddy.model.companion.MessageRole
import app.yeahbuddy.model.companion.MessageStatus
import app.yeahbuddy.server.companion.CardRepository
import app.yeahbuddy.server.companion.ChatMessages
import app.yeahbuddy.server.companion.MessageReports
import app.yeahbuddy.server.core.db.readCommitted
import org.jetbrains.exposed.v1.core.Op
import org.jetbrains.exposed.v1.core.ResultRow
import org.jetbrains.exposed.v1.core.SortOrder
import org.jetbrains.exposed.v1.core.alias
import org.jetbrains.exposed.v1.core.and
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.core.greater
import org.jetbrains.exposed.v1.core.inList
import org.jetbrains.exposed.v1.core.less
import org.jetbrains.exposed.v1.core.not
import org.jetbrains.exposed.v1.core.notExists
import org.jetbrains.exposed.v1.core.or
import org.jetbrains.exposed.v1.jdbc.Database
import org.jetbrains.exposed.v1.jdbc.insert
import org.jetbrains.exposed.v1.jdbc.insertIgnore
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.update
import java.time.Clock
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.UUID

class ChatRepository(private val db: Database, private val clock: Clock = Clock.systemUTC()) {

    /** The (empty, streaming) reply row of a turn; cards hang on it. */
    suspend fun startReply(uid: String, messageId: UUID): UUID = db.readCommitted {
        val id = CardRepository.newId()
        val now = now()
        ChatMessages.insert {
            it[ChatMessages.id] = id
            it[userId] = uid
            it[role] = MessageRole.ASSISTANT
            it[kind] = MessageKind.CHAT
            it[replyToId] = messageId
            it[status] = MessageStatus.STREAMING
            it[createdAt] = now
            it[updatedAt] = now
        }
        id
    }

    /** Ends a turn: the user message and its reply (if one was started) get their final status together. */
    suspend fun finish(uid: String, messageId: UUID, reply: UUID?, end: TurnEnd) = db.readCommitted {
        val now = now()
        ChatMessages.update({ (ChatMessages.id eq messageId) and (ChatMessages.userId eq uid) }) {
            it[status] = end.status
            it[errorCode] = end.errorCode
            it[updatedAt] = now
        }
        if (reply != null) {
            ChatMessages.update({ (ChatMessages.id eq reply) and (ChatMessages.userId eq uid) }) {
                it[status] = end.status
                it[errorCode] = end.errorCode
                it[content] = end.content.take(ChatMessages.CONTENT_MAX)
                it[creditsCharged] = end.creditsCharged
                it[personaVersion] = end.personaVersion
                it[updatedAt] = now
            }
        }
    }

    /** [uid]'s message [id] and its newest reply. */
    suspend fun withReply(uid: String, id: UUID): Pair<StoredMessage, StoredMessage?>? = db.readCommitted {
        val message = ChatMessages.selectAll()
            .where { (ChatMessages.id eq id) and (ChatMessages.userId eq uid) }
            .singleOrNull()?.toStored() ?: return@readCommitted null
        message to ChatMessages.selectAll()
            .where { (ChatMessages.replyToId eq id) and (ChatMessages.userId eq uid) }
            .orderBy(ChatMessages.createdAt to SortOrder.DESC, ChatMessages.id to SortOrder.DESC)
            .limit(1)
            .singleOrNull()?.toStored()
    }

    /**
     * A page of [uid]'s messages, newest first, strictly before [cursor] (created_at, id). No ghost bubbles: a reply
     * that a rerun replaced (not the newest reply of its message) and a failed reply without text are left out; a
     * failed reply with partial text stays while it is the newest one. (Old replies aren't deleted: app_api has no
     * DELETE, and the rate limit counts them as turn starts.)
     */
    suspend fun page(uid: String, cursor: PageCursor?, limit: Int): List<StoredMessage> = db.readCommitted {
        var where: Op<Boolean> = (ChatMessages.userId eq uid) and notExists(newerReply()) and
            not((ChatMessages.status eq MessageStatus.FAILED) and (ChatMessages.content eq ""))
        if (cursor != null) {
            where = where and (
                (ChatMessages.createdAt less cursor.createdAt) or
                    ((ChatMessages.createdAt eq cursor.createdAt) and (ChatMessages.id less cursor.id))
                )
        }
        ChatMessages.selectAll()
            .where(where)
            .orderBy(ChatMessages.createdAt to SortOrder.DESC, ChatMessages.id to SortOrder.DESC)
            .limit(limit)
            .map { it.toStored() }
    }

    /**
     * Marks a turn left `streaming` by a dead instance as failed (only while it is still streaming and stale, so a
     * turn that just finished isn't overwritten).
     */
    suspend fun failStale(uid: String, ids: List<UUID>, staleBefore: OffsetDateTime) = db.readCommitted {
        ChatMessages.update({
            (ChatMessages.userId eq uid) and (ChatMessages.id inList ids) and
                (ChatMessages.status eq MessageStatus.STREAMING) and (ChatMessages.updatedAt less staleBefore)
        }) {
            it[status] = MessageStatus.FAILED
            it[errorCode] = STALE
            it[updatedAt] = now()
        }
    }

    /** Reports [uid]'s assistant message [id] once (a repeat changes nothing). False = no such reply of theirs. */
    suspend fun report(uid: String, id: UUID, reason: String, comment: String?): Boolean = db.readCommitted {
        val own = ChatMessages.selectAll()
            .where {
                (ChatMessages.id eq id) and (ChatMessages.userId eq uid) and
                    (ChatMessages.role eq MessageRole.ASSISTANT)
            }
            .any()
        if (own) {
            val now = now()
            MessageReports.insertIgnore {
                it[MessageReports.id] = CardRepository.newId()
                it[messageId] = id
                it[userId] = uid
                it[MessageReports.reason] = reason
                it[MessageReports.comment] = comment
                it[createdAt] = now
                it[updatedAt] = now
            }
        }
        own
    }

    /** Another reply to the same message, started after this row (only replies have a reply_to_id). */
    private fun newerReply() = NEWER.selectAll().where {
        (NEWER[ChatMessages.replyToId] eq ChatMessages.replyToId) and (
            (NEWER[ChatMessages.createdAt] greater ChatMessages.createdAt) or (
                (NEWER[ChatMessages.createdAt] eq ChatMessages.createdAt) and
                    (NEWER[ChatMessages.id] greater ChatMessages.id)
                )
            )
    }

    private fun now(): OffsetDateTime = OffsetDateTime.now(clock).withOffsetSameInstant(ZoneOffset.UTC)

    companion object {
        private val NEWER = ChatMessages.alias("newer")

        /** error_code of a turn whose instance died mid-stream. */
        const val STALE = "turn_lost"
    }
}

/** How a turn ended, for both of its rows. */
data class TurnEnd(
    val status: String,
    val content: String,
    val errorCode: String? = null,
    val creditsCharged: Int = 0,
    val personaVersion: Int? = null,
)

/** Keyset position of a history page: the last message's created_at and id. */
data class PageCursor(val createdAt: OffsetDateTime, val id: UUID)

data class StoredMessage(
    val id: UUID,
    val userId: String,
    val role: String,
    val kind: String,
    val content: String,
    val contentHash: String?,
    val replyToId: UUID?,
    val status: String,
    val errorCode: String?,
    val creditsCharged: Int,
    val createdAt: OffsetDateTime,
    val updatedAt: OffsetDateTime,
) {
    companion object {
        fun newUser(id: UUID, uid: String, content: String, now: OffsetDateTime) = StoredMessage(
            id = id,
            userId = uid,
            role = MessageRole.USER,
            kind = MessageKind.CHAT,
            content = content,
            contentHash = MessageClaim.sha256(content),
            replyToId = null,
            status = MessageStatus.STREAMING,
            errorCode = null,
            creditsCharged = 0,
            createdAt = now,
            updatedAt = now,
        )
    }
}

internal fun ResultRow.toStored() = StoredMessage(
    id = this[ChatMessages.id],
    userId = this[ChatMessages.userId],
    role = this[ChatMessages.role],
    kind = this[ChatMessages.kind],
    content = this[ChatMessages.content],
    contentHash = this[ChatMessages.contentHash],
    replyToId = this[ChatMessages.replyToId],
    status = this[ChatMessages.status],
    errorCode = this[ChatMessages.errorCode],
    creditsCharged = this[ChatMessages.creditsCharged],
    createdAt = this[ChatMessages.createdAt],
    updatedAt = this[ChatMessages.updatedAt],
)
