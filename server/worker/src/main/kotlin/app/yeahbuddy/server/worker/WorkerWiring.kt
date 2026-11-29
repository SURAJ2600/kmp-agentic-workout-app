// What the worker runs, decided at START-UP from APP_ENV (like AiWiring for the API):
//
//   APP_ENV          job endpoints                  why
//   local            yes (loopback callers only)    scripts/memory-nightly.sh and privacy-run.sh drive them by hand
//   dev / unset      no (/healthz only, no DB)      nothing to run there yet
//   staging / prod   REFUSES TO START               the endpoints need Cloud Scheduler/Tasks OIDC tokens checked
//                                                   first (M19); without that anyone could trigger paid AI calls
package app.yeahbuddy.server.worker

import app.yeahbuddy.server.ai.AiGateway
import app.yeahbuddy.server.core.auth.DeployEnv
import app.yeahbuddy.server.memory.MemoryStore
import app.yeahbuddy.server.memory.consolidation.ConsolidationJob
import app.yeahbuddy.server.memory.consolidation.ConsolidationStore
import app.yeahbuddy.server.memory.consolidation.Sweep
import app.yeahbuddy.server.worker.privacy.PrivacyJobs
import app.yeahbuddy.server.worker.tasks.InProcessTaskQueue
import app.yeahbuddy.server.worker.tasks.MemoryTasks
import io.ktor.server.config.ApplicationConfig
import java.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import org.jetbrains.exposed.v1.jdbc.Database as ExposedDatabase

/** `jobs.memory { }` in application.conf. */
data class MemoryJobsConfig(val concurrency: Int, val maxUsersPerRun: Int, val drainTimeout: Duration) {
    companion object {
        fun from(config: ApplicationConfig) = MemoryJobsConfig(
            concurrency = config.property("jobs.memory.concurrency").getString().toInt(),
            maxUsersPerRun = config.property("jobs.memory.maxUsersPerRun").getString().toInt(),
            drainTimeout = config.property("jobs.memory.drainMs").getString().toLong().milliseconds,
        )
    }
}

/** The running jobs: the memory run and the queue it feeds, and the privacy jobs. [drain] stops all of them. */
class WorkerJobs(
    val memory: MemoryTasks,
    val queue: InProcessTaskQueue,
    val privacy: PrivacyJobs,
    val drainTimeout: Duration,
) {
    /** Starts the background loops (the local export poller). */
    fun start() = privacy.poller.start()

    suspend fun drain() {
        privacy.poller.drain(drainTimeout)
        queue.drain(drainTimeout)
    }
}

object WorkerWiring {
    /** True = mount the job endpoints. Throws [IllegalStateException] (no start) in staging/prod. */
    fun jobsEnabled(env: DeployEnv?): Boolean {
        check(env != DeployEnv.STAGING && env != DeployEnv.PROD) {
            "The worker's job endpoints have no caller check yet (M19 OIDC): it must not start with APP_ENV=" +
                env?.name?.lowercase()
        }
        return env == DeployEnv.LOCAL
    }

    /** The memory jobs over [db] and the AI [gateway], fed by a bounded in-process queue, next to [privacy]. */
    fun jobs(config: MemoryJobsConfig, db: ExposedDatabase, gateway: AiGateway, privacy: PrivacyJobs): WorkerJobs {
        val clock = Clock.systemUTC()
        val store = MemoryStore(db, clock)
        val memory = MemoryTasks(
            job = ConsolidationJob(ConsolidationStore(db, store, clock), gateway),
            sweep = Sweep(db, store, clock),
            maxUsersPerRun = config.maxUsersPerRun,
        )
        return WorkerJobs(memory, InProcessTaskQueue(config.concurrency, memory::handle), privacy, config.drainTimeout)
    }
}
