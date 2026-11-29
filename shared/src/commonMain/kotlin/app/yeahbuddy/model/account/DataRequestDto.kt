// A data export or account deletion request (OpenAPI schema `DataRequest`). DELETE /v1/me answers with one:
// sessions are revoked now, data is hidden now, and permanently deleted at [dueAt] (30 days later).
package app.yeahbuddy.model.account

import kotlinx.serialization.Serializable
import kotlin.time.Instant

@Serializable
data class DataRequestDto(
    val id: String,
    /** One of [DataRequestKind]. */
    val kind: String,
    /** One of [DataRequestStatus]. */
    val status: String,
    val createdAt: Instant,
    /** For deletions, when data is permanently removed. */
    val dueAt: Instant? = null,
    val completedAt: Instant? = null,
    /** Done exports only: the file can be downloaded until then ([completedAt] + 7 days). Added in M17. */
    val downloadUntil: Instant? = null,
)

/** Body of `GET /v1/me/data-requests`: the last 10, newest first. */
@Serializable
data class DataRequestListResponse(val items: List<DataRequestDto>)

object DataRequestKind {
    const val EXPORT = "export"
    const val DELETION = "deletion"
}

object DataRequestStatus {
    const val QUEUED = "queued"
    const val RUNNING = "running"
    const val DONE = "done"
    const val FAILED = "failed"
}
