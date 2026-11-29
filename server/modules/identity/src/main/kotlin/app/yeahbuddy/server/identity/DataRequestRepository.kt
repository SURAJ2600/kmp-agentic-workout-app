// Database access for GDPR export and deletion requests (identity.data_requests, V003) and the built export files
// (identity.export_files, V016). Every query filters by the caller's uid. Writes lock the user's row first
// (FOR UPDATE), so a deletion and an export, or two taps, are serialised and see each other's rows.
package app.yeahbuddy.server.identity

import app.yeahbuddy.model.account.DataRequestDto
import app.yeahbuddy.model.account.DataRequestKind
import app.yeahbuddy.model.account.DataRequestStatus
import app.yeahbuddy.model.account.UserStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jetbrains.exposed.v1.core.JoinType
import org.jetbrains.exposed.v1.core.ResultRow
import org.jetbrains.exposed.v1.core.SortOrder
import org.jetbrains.exposed.v1.core.and
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.core.greater
import org.jetbrains.exposed.v1.core.inList
import org.jetbrains.exposed.v1.jdbc.Database
import org.jetbrains.exposed.v1.jdbc.JdbcTransaction
import org.jetbrains.exposed.v1.jdbc.insert
import org.jetbrains.exposed.v1.jdbc.select
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.jetbrains.exposed.v1.jdbc.update
import java.time.OffsetDateTime
import java.util.UUID
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid
import kotlin.uuid.toJavaUuid

/** Result of [DataRequestRepository.requestExport]. */
sealed interface ExportOutcome {
    /** The new request, or the export already queued or running (a double tap gets the same one). */
    data class Queued(val request: DataRequestDto) : ExportOutcome

    /** [DataRequestRepository.EXPORTS_PER_DAY] already in the last 24 h; one more fits at [retryAt]. */
    data class RateLimited(val retryAt: OffsetDateTime) : ExportOutcome

    /** No `active` account: [status] is its status, null when there is no row. Nothing was queued. */
    data class Inactive(val status: String?) : ExportOutcome
}

class DataRequestRepository(private val db: Database) {

    /**
     * Marks the user `deleting` and queues a deletion request due at [dueAt]. If one is already open (a repeat call)
     * that request is returned instead. The row lock (FOR UPDATE) makes two concurrent calls queue only one.
     */
    suspend fun requestDeletion(uid: String, now: OffsetDateTime, dueAt: OffsetDateTime): DataRequestDto? =
        inTransaction {
            val status = lockUser(uid) ?: return@inTransaction null
            val open = openRequest(uid, DataRequestKind.DELETION)
            if (status == UserStatus.DELETING && open != null) return@inTransaction open

            Users.update({ Users.id eq uid }) {
                it[Users.status] = UserStatus.DELETING
                it[deletionRequestedAt] = now
                it[updatedAt] = now
            }
            insertRequest(uid, DataRequestKind.DELETION, now, dueAt)
        }

    /**
     * POST /v1/me/export: queues an export unless one is already open (that one is returned) or
     * [EXPORTS_PER_DAY] were requested in the 24 h before [now]. The user row lock (FOR UPDATE) serialises
     * concurrent calls, and a `deleting` account (locked by the same row) can never queue one.
     */
    suspend fun requestExport(uid: String, now: OffsetDateTime): ExportOutcome = inTransaction {
        val status = lockUser(uid)
        val open = openRequest(uid, DataRequestKind.EXPORT)
        val recent by lazy {
            // only read when a new export would be queued
            DataRequests.select(DataRequests.createdAt)
                .where {
                    (DataRequests.userId eq uid) and (DataRequests.kind eq DataRequestKind.EXPORT) and
                        (DataRequests.createdAt greater now.minusHours(HOURS_PER_DAY))
                }
                .orderBy(DataRequests.createdAt to SortOrder.ASC)
                .map { it[DataRequests.createdAt] }
        }
        when {
            status != UserStatus.ACTIVE -> ExportOutcome.Inactive(status)
            open != null -> ExportOutcome.Queued(open)
            recent.size >= EXPORTS_PER_DAY -> ExportOutcome.RateLimited(recent.first().plusHours(HOURS_PER_DAY))
            else -> ExportOutcome.Queued(insertRequest(uid, DataRequestKind.EXPORT, now, dueAt = null))
        }
    }

    /** GET /v1/me/data-requests: [uid]'s last [DATA_REQUESTS_SHOWN] requests, newest first. */
    suspend fun dataRequests(uid: String): List<DataRequestDto> = inTransaction {
        DataRequests.selectAll()
            .where { DataRequests.userId eq uid }
            .orderBy(DataRequests.createdAt to SortOrder.DESC, DataRequests.id to SortOrder.DESC)
            .limit(DATA_REQUESTS_SHOWN)
            .map { it.toDataRequest() }
    }

    /**
     * [uid]'s file for export request [requestId] if it is done and not expired at [now]; null otherwise. The
     * caller can't tell "not yours" from "doesn't exist" (404 either way), so ids can't be probed.
     */
    suspend fun exportFile(uid: String, requestId: UUID, now: OffsetDateTime): ExportFile? = inTransaction {
        ExportFiles.join(DataRequests, JoinType.INNER, ExportFiles.requestId, DataRequests.id)
            .select(ExportFiles.body, ExportFiles.createdAt)
            .where {
                (ExportFiles.requestId eq requestId) and (ExportFiles.userId eq uid) and
                    (DataRequests.status eq DataRequestStatus.DONE) and (ExportFiles.expiresAt greater now)
            }
            .singleOrNull()
            ?.let { ExportFile(it[ExportFiles.body], it[ExportFiles.createdAt]) }
    }

    /** Locks [uid]'s users row (FOR UPDATE) and returns its status; null = no account. */
    private fun lockUser(uid: String): String? =
        Users.select(Users.status).where { Users.id eq uid }.forUpdate().singleOrNull()?.get(Users.status)

    /** [uid]'s newest queued or running request of [kind]. */
    private fun openRequest(uid: String, kind: String): DataRequestDto? = DataRequests.selectAll()
        .where {
            (DataRequests.userId eq uid) and (DataRequests.kind eq kind) and
                (DataRequests.status inList listOf(DataRequestStatus.QUEUED, DataRequestStatus.RUNNING))
        }
        .orderBy(DataRequests.createdAt to SortOrder.DESC)
        .limit(1)
        .singleOrNull()
        ?.toDataRequest()

    private fun insertRequest(uid: String, kind: String, now: OffsetDateTime, dueAt: OffsetDateTime?): DataRequestDto {
        val requestId = newId()
        DataRequests.insert {
            it[id] = requestId
            it[userId] = uid
            it[DataRequests.kind] = kind
            it[status] = DataRequestStatus.QUEUED
            it[DataRequests.dueAt] = dueAt
            it[createdAt] = now
        }
        return DataRequests.selectAll().where { DataRequests.id eq requestId }.single().toDataRequest()
    }

    private suspend fun <T> inTransaction(block: JdbcTransaction.() -> T): T = withContext(Dispatchers.IO) {
        transaction(db) { block() }
    }

    companion object {
        /** Exports a user may request per 24 hours (plan M17 §5). */
        const val EXPORTS_PER_DAY = 3

        /** GET /v1/me/data-requests shows this many, newest first. */
        const val DATA_REQUESTS_SHOWN = 10
        private const val HOURS_PER_DAY = 24L

        @OptIn(ExperimentalUuidApi::class)
        private fun newId(): UUID = Uuid.generateV7().toJavaUuid() // UUIDv7, like every id made in Kotlin
    }
}

/** `downloadUntil` only on a done export: completedAt + [ExportFiles.DOWNLOAD_DAYS]. */
private fun ResultRow.toDataRequest(): DataRequestDto {
    val completedAt = this[DataRequests.completedAt]
    val doneExport =
        this[DataRequests.kind] == DataRequestKind.EXPORT && this[DataRequests.status] == DataRequestStatus.DONE
    return DataRequestDto(
        id = this[DataRequests.id].toString(),
        kind = this[DataRequests.kind],
        status = this[DataRequests.status],
        createdAt = this[DataRequests.createdAt].toKotlinInstant(),
        dueAt = this[DataRequests.dueAt]?.toKotlinInstant(),
        completedAt = completedAt?.toKotlinInstant(),
        downloadUntil = completedAt?.takeIf { doneExport }?.plusDays(ExportFiles.DOWNLOAD_DAYS)?.toKotlinInstant(),
    )
}
