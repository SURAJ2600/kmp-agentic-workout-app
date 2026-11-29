// Builds queued GDPR exports (plan M17 §3a). The identity.data_requests row is the queue: the API inserts it, the
// worker (the local poller every 10 s, or POST /jobs/privacy/exports) picks it up. One transaction per request:
//   claim the oldest queued export (FOR UPDATE SKIP LOCKED: two workers never build the same one)
//   -> lock the account row FOR SHARE (a DELETE /v1/me waits until the file is done, or wins and we see `deleting`)
//   -> not active? request `failed`, error `account_deleting` (no file is ever written)
//   -> stream the JSON through gzip -> ExportStore -> request `done`, completed_at = now
// A crash rolls everything back and the request stays queued for the next run. A build error marks it `failed`
// (`build_failed`), so one bad request can't be retried forever. Logs carry request and user ids only.
package app.yeahbuddy.server.worker.privacy

import app.yeahbuddy.model.account.UserStatus
import app.yeahbuddy.server.identity.ExportFiles
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jetbrains.exposed.v1.jdbc.Database
import org.jetbrains.exposed.v1.jdbc.JdbcTransaction
import org.slf4j.LoggerFactory
import java.io.ByteArrayOutputStream
import java.time.Clock
import java.time.OffsetDateTime
import java.util.UUID
import java.util.zip.GZIPOutputStream

class ExportJob(
    private val db: Database,
    private val store: ExportStore,
    private val clock: Clock,
    private val maxPerRun: Int,
) {
    private val log = LoggerFactory.getLogger(ExportJob::class.java)

    /** Builds queued exports, oldest first, until none is left (or [maxPerRun]): files built / requests `failed`. */
    suspend fun runQueued(): JobRunResponse = withContext(Dispatchers.IO) {
        var processed = 0
        var failed = 0
        while (processed + failed < maxPerRun) {
            when (runOne() ?: break) {
                true -> processed++
                false -> failed++
            }
        }
        JobRunResponse(processed, failed)
    }

    /** null = nothing queued; true = built; false = the request ended `failed`. */
    private fun runOne(): Boolean? {
        var claimed: Claim? = null
        return try {
            db.once {
                claim()?.let {
                    claimed = it
                    build(it)
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (
            @Suppress("TooGenericExceptionCaught") e: Exception, // any build error ends this request, not the run
        ) {
            val request = claimed ?: throw e
            log.error(
                "privacy_export request={} user={} outcome=build_failed error={}",
                request.id,
                request.uid,
                e::class.simpleName,
            )
            db.once { markFailed(request, BUILD_FAILED, now()) }
            false
        }
    }

    private fun JdbcTransaction.claim(): Claim? = jdbc.query(
        "SELECT id, user_id FROM identity.data_requests WHERE kind = 'export' AND status = 'queued' " +
            "ORDER BY created_at, id LIMIT 1 FOR UPDATE SKIP LOCKED",
    ) { Claim(it.getObject("id", UUID::class.java), it.getString("user_id")) }.singleOrNull()

    private fun JdbcTransaction.build(request: Claim): Boolean {
        val now = now()
        val status = jdbc.query("SELECT status FROM identity.users WHERE id = ? FOR SHARE", request.uid) {
            it.getString("status")
        }.singleOrNull()
        if (status != UserStatus.ACTIVE) {
            markFailed(request, if (status == UserStatus.DELETING) ACCOUNT_DELETING else ACCOUNT_INACTIVE, now)
            log.info("privacy_export request={} user={} outcome=account_{}", request.id, request.uid, status)
            return false
        }
        val gzip = ByteArrayOutputStream().also { bytes ->
            GZIPOutputStream(bytes).use { ExportBuilder(jdbc, request.uid).write(now, it) }
        }.toByteArray()
        store.save(jdbc, BuiltExport(request.id, request.uid, gzip, now.plusDays(ExportFiles.DOWNLOAD_DAYS)))
        jdbc.update(
            "UPDATE identity.data_requests SET status = 'done', completed_at = ?, error = NULL WHERE id = ?",
            now,
            request.id,
        )
        log.info("privacy_export request={} user={} outcome=done bytes={}", request.id, request.uid, gzip.size)
        return true
    }

    private fun JdbcTransaction.markFailed(request: Claim, error: String, now: OffsetDateTime) {
        jdbc.update(
            "UPDATE identity.data_requests SET status = 'failed', error = ?, completed_at = ? " +
                "WHERE id = ? AND status IN ('queued', 'running')",
            error,
            now,
            request.id,
        )
    }

    private fun now(): OffsetDateTime = OffsetDateTime.now(clock)

    private class Claim(val id: UUID, val uid: String)

    companion object {
        /** data_requests.error when the account started deleting before its export was built. */
        const val ACCOUNT_DELETING = "account_deleting"
        const val ACCOUNT_INACTIVE = "account_inactive"
        const val BUILD_FAILED = "build_failed"
    }
}
