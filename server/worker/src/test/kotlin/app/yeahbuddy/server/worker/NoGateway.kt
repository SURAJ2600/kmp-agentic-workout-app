// Test doubles for the worker: jobs whose DB is never touched (an Exposed Database connects lazily, on first use)
// and a gateway that must never be called.
package app.yeahbuddy.server.worker

import app.yeahbuddy.server.ai.AiCallContext
import app.yeahbuddy.server.ai.AiGateway
import app.yeahbuddy.server.ai.AiRequest
import app.yeahbuddy.server.worker.privacy.Anonymiser
import app.yeahbuddy.server.worker.privacy.ExportPoller
import app.yeahbuddy.server.worker.privacy.PrivacyJobs
import app.yeahbuddy.server.worker.privacy.PrivacyJobsConfig
import app.yeahbuddy.server.worker.privacy.PrivacyWiring
import app.yeahbuddy.server.worker.tasks.InProcessTaskQueue
import app.yeahbuddy.server.worker.tasks.WorkerTask
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import org.jetbrains.exposed.v1.jdbc.Database as ExposedDatabase

internal object NoGateway : AiGateway {
    override fun stream(ctx: AiCallContext, request: AiRequest) = error("no model calls in this test")

    override suspend fun complete(ctx: AiCallContext, request: AiRequest) = error("no model calls in this test")
}

/**
 * Real wiring over a database nobody can reach; [handler] replaces the queue's task handler and [exportTick] the
 * export poller's tick when given.
 */
internal fun unreachableJobs(
    drainTimeout: Duration = 5.seconds,
    handler: (suspend (WorkerTask) -> Unit)? = null,
    exportTick: (suspend () -> Unit)? = null,
): WorkerJobs {
    val db = ExposedDatabase.connect("jdbc:postgresql://127.0.0.1:1/unreachable", user = "x", password = "x")
    val config = PrivacyJobsConfig(exportPoll = 1.seconds, batch = 10, chatRetentionMonths = 12, guestInactiveDays = 30)
    val privacy = PrivacyWiring.jobs(config, db, db, Anonymiser(ByteArray(32)), erasers = emptyList()).let { real ->
        if (exportTick ==
            null
        ) {
            real
        } else {
            PrivacyJobs(
                real.exports,
                ExportPoller(config.exportPoll, exportTick),
                real.hardDelete,
                real.retention,
                real.guestPurge,
            )
        }
    }
    val jobs = WorkerWiring.jobs(MemoryJobsConfig(2, 10, drainTimeout), db, NoGateway, privacy)
    val queue = handler?.let { InProcessTaskQueue(2, it) } ?: jobs.queue
    return WorkerJobs(jobs.memory, queue, privacy, drainTimeout)
}
