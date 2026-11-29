// Exposed DSL mapping of identity.export_files (V016): one built GDPR export per done export request.
// [body] is the export JSON (schemaVersion 1, interfaces §1), UTF-8 then gzip. Only the worker writes it (M17 S3a);
// the API only streams it, unzipped, to its owner. It cascades with its request and with the account.
package app.yeahbuddy.server.identity

import org.jetbrains.exposed.v1.core.Table
import org.jetbrains.exposed.v1.core.java.javaUUID
import org.jetbrains.exposed.v1.javatime.timestampWithTimeZone
import java.time.OffsetDateTime
import java.time.ZoneOffset

object ExportFiles : Table("identity.export_files") {
    val requestId = javaUUID("request_id").references(DataRequests.id)
    val userId = text("user_id").references(Users.id)
    val body = binary("body") // gzip of the JSON
    val byteSize = integer("byte_size") // of body
    val expiresAt = timestampWithTimeZone("expires_at") // completed + DOWNLOAD_DAYS; retention deletes it after
    val createdAt = timestampWithTimeZone("created_at")

    override val primaryKey = PrimaryKey(requestId)

    /** Days a done export can be downloaded (`downloadUntil` = completedAt + this; the worker sets expires_at). */
    const val DOWNLOAD_DAYS = 7L
}

/** An export its owner may download now: [gzipBody] as stored, [createdAt] dates the file name. */
class ExportFile(val gzipBody: ByteArray, val createdAt: OffsetDateTime) {
    /** `yeahbuddy-export-2026-11-27.json` (UTC date). We make it, so it never needs escaping. */
    val fileName: String
        get() = "yeahbuddy-export-${createdAt.withOffsetSameInstant(ZoneOffset.UTC).toLocalDate()}.json"
}
