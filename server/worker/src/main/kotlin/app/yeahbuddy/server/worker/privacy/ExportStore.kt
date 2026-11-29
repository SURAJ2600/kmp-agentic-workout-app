// Where a built export goes. Now: the identity.export_files row (V016), written in the job's transaction so the file
// and "request done" commit together. M19 swaps in Cloud Storage + a signed URL behind the same interface.
package app.yeahbuddy.server.worker.privacy

import java.sql.Connection
import java.time.OffsetDateTime
import java.util.UUID

/** A finished export: [gzipBody] is the gzip of the JSON; the API serves it until [expiresAt]. */
class BuiltExport(val requestId: UUID, val userId: String, val gzipBody: ByteArray, val expiresAt: OffsetDateTime)

fun interface ExportStore {
    /** Saves [file] inside the caller's transaction on [connection]. */
    fun save(connection: Connection, file: BuiltExport)
}

/** identity.export_files (the worker may insert; the API may only read). */
object DbExportStore : ExportStore {
    override fun save(connection: Connection, file: BuiltExport) {
        connection.update(
            "INSERT INTO identity.export_files (request_id, user_id, body, byte_size, expires_at) " +
                "VALUES (?, ?, ?, ?, ?)",
            file.requestId,
            file.userId,
            file.gzipBody,
            file.gzipBody.size,
            file.expiresAt,
        )
    }
}
