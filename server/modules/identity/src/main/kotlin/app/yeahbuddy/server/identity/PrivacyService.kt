// GDPR data rights on /v1/me (M17): request an export (the worker builds it, S3a), list export and deletion
// requests, and download a built export. Like IdentityService: who the caller is comes from the verified token, the
// account must be `active` (AccountStatus.kt), and the rules sit between the routes and DataRequestRepository.
package app.yeahbuddy.server.identity

import app.yeahbuddy.model.account.DataRequestDto
import app.yeahbuddy.server.core.auth.VerifiedUser
import app.yeahbuddy.server.core.http.ApiException
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import org.slf4j.LoggerFactory
import java.time.Clock
import java.time.Duration
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.UUID

class PrivacyService(private val repository: IdentityRepository, private val clock: Clock = Clock.systemUTC()) {
    private val requests = repository.dataRequests

    /**
     * POST /v1/me/export: the queued export (or the one already open). 429 `rate_limited` (with Retry-After) after
     * [DataRequestRepository.EXPORTS_PER_DAY] in 24 h.
     */
    suspend fun requestExport(caller: VerifiedUser): DataRequestDto {
        val now = OffsetDateTime.now(clock).withOffsetSameInstant(ZoneOffset.UTC)
        return when (val outcome = requests.requestExport(caller.uid, now)) {
            is ExportOutcome.Queued -> outcome.request.also {
                log.info("data_export=requested uid={} request={}", caller.uid, it.id)
            }

            is ExportOutcome.RateLimited -> {
                // Whole seconds, at least 1 (a Retry-After of 0 invites an instant retry).
                val retryAfter = Duration.between(now, outcome.retryAt).toSeconds().coerceAtLeast(1)
                throw ApiException(
                    HttpStatusCode.TooManyRequests,
                    "rate_limited",
                    "At most ${DataRequestRepository.EXPORTS_PER_DAY} exports a day",
                    headers = mapOf(HttpHeaders.RetryAfter to retryAfter.toString()),
                )
            }

            is ExportOutcome.Inactive -> throw outcome.status?.let(::inactive) ?: noAccount()
        }
    }

    /** GET /v1/me/data-requests: the last 10, newest first. */
    suspend fun dataRequests(caller: VerifiedUser): List<DataRequestDto> {
        repository.activeUser(caller.uid)
        return requests.dataRequests(caller.uid)
    }

    /** GET /v1/me/data-requests/{id}/file: 404 unless it is the caller's done, unexpired export. */
    suspend fun exportFile(caller: VerifiedUser, requestId: String?): ExportFile {
        repository.activeUser(caller.uid)
        val id = requestId?.let { runCatching { UUID.fromString(it) }.getOrNull() }
        return id?.let { requests.exportFile(caller.uid, it, OffsetDateTime.now(clock)) }
            ?: throw ApiException.notFound("No such file")
    }

    private companion object {
        val log = LoggerFactory.getLogger(PrivacyService::class.java)
    }
}
