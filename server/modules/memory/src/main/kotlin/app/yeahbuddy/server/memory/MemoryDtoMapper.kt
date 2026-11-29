// MemoryRecord -> the shared MemoryDto the apps decode (docs/plans/M11-interfaces.md §1). Entities, the fingerprint and
// the source message stay on the server.
package app.yeahbuddy.server.memory

import app.yeahbuddy.model.memory.MemoryDto
import java.time.OffsetDateTime
import kotlin.time.Instant

internal fun MemoryRecord.toDto() = MemoryDto(
    id = id.toString(),
    category = category,
    text = text,
    severity = severity,
    source = source,
    editedByUser = userEditedAt != null,
    expiresAt = expiresAt?.toKotlinInstant(),
    revision = revision,
    createdAt = createdAt.toKotlinInstant(),
    updatedAt = updatedAt.toKotlinInstant(),
)

private fun OffsetDateTime.toKotlinInstant(): Instant = Instant.fromEpochSeconds(toEpochSecond(), nano)
