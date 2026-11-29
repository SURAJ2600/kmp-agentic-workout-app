// The M17 privacy jobs and their settings (`jobs.privacy { }` in application.conf). Built only with APP_ENV=local
// until M19 (WorkerWiring): the job endpoints have no caller check before then.
package app.yeahbuddy.server.worker.privacy

import app.yeahbuddy.server.core.db.DbConfig
import io.ktor.server.config.ApplicationConfig
import kotlinx.serialization.Serializable
import java.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import org.jetbrains.exposed.v1.jdbc.Database as ExposedDatabase

/** `jobs.privacy { }`: [batch] = most rows or requests one statement or run handles. */
data class PrivacyJobsConfig(
    val exportPoll: Duration,
    val batch: Int,
    val chatRetentionMonths: Long,
    val guestInactiveDays: Long,
) {
    companion object {
        fun from(config: ApplicationConfig) = PrivacyJobsConfig(
            exportPoll = config.property("jobs.privacy.exportPollMs").getString().toLong().milliseconds,
            batch = config.property("jobs.privacy.batch").getString().toInt(),
            chatRetentionMonths = config.property("jobs.privacy.chatRetentionMonths").getString().toLong(),
            guestInactiveDays = config.property("jobs.privacy.guestInactiveDays").getString().toLong(),
        )
    }
}

/** What every privacy job endpoint answers (interfaces §1). */
@Serializable
data class JobRunResponse(val processed: Int, val failed: Int)

/** The privacy jobs: exports (with the local poller that runs them), the 30-day hard delete and the clean-ups. */
class PrivacyJobs(
    val exports: ExportJob,
    val poller: ExportPoller,
    val hardDelete: HardDeleteJob,
    val retention: RetentionJob,
    val guestPurge: GuestPurgeJob,
)

object PrivacyWiring {
    /** [workerDb] logs in as app_worker, [privacyDb] as app_privacy (the only role that may delete accounts). */
    fun jobs(
        config: PrivacyJobsConfig,
        workerDb: ExposedDatabase,
        privacyDb: ExposedDatabase,
        anonymiser: Anonymiser,
        erasers: List<AccountEraser>,
        clock: Clock = Clock.systemUTC(),
    ): PrivacyJobs {
        val exports = ExportJob(workerDb, DbExportStore, clock, config.batch)
        val accounts = AccountRows(anonymiser)
        return PrivacyJobs(
            exports = exports,
            poller = ExportPoller(config.exportPoll) { exports.runQueued() },
            hardDelete = HardDeleteJob(privacyDb, erasers, accounts, clock, config.batch),
            retention = RetentionJob(workerDb, clock, config.chatRetentionMonths, config.batch),
            guestPurge = GuestPurgeJob(privacyDb, accounts, clock, config.guestInactiveDays, config.batch),
        )
    }

    /** The app_privacy login (`db.privacy.*`) on the worker's database (`db.url`). */
    fun privacyDbConfig(config: ApplicationConfig) = DbConfig(
        url = config.property("db.url").getString(),
        user = config.property("db.privacy.user").getString(),
        password = config.property("db.privacy.password").getString(),
    )
}
