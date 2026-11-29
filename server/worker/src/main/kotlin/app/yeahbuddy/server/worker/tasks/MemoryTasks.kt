// The nightly memory run (plan M11 S5): sweep (no model) -> who is due -> one ConsolidateMemory task per user. When
// the run's last task ends it logs one summary line with counts only:
//   memory_consolidation users=3 ops=4 ok=2 nothing_new=1 … expired=1 purged=0 paused_by=none
// AiBlocked in any task pauses the job (ConsolidationJob): the run's remaining tasks end as "skipped" without a call.
package app.yeahbuddy.server.worker.tasks

import app.yeahbuddy.server.memory.consolidation.ConsolidationJob
import app.yeahbuddy.server.memory.consolidation.ConsolidationOutcome
import app.yeahbuddy.server.memory.consolidation.ConsolidationResult
import app.yeahbuddy.server.memory.consolidation.Sweep
import org.slf4j.LoggerFactory
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

class MemoryTasks(private val job: ConsolidationJob, private val sweep: Sweep, private val maxUsersPerRun: Int) {

    private val log = LoggerFactory.getLogger(MemoryTasks::class.java)
    private val run = AtomicReference<Tally?>()

    /** Starts a nightly run on [queue]; returns how many users were enqueued. */
    suspend fun startNightly(queue: TaskQueue): Int {
        val swept = sweep.run(maxUsersPerRun)
        val users = job.startRun(maxUsersPerRun)
        val tally = Tally(users.size, swept)
        run.set(tally)
        if (users.isEmpty()) {
            tally.finish()
        } else {
            check(queue.enqueue(users.map(WorkerTask::ConsolidateMemory))) { "The task queue is shutting down" }
        }
        return users.size
    }

    /** A queued task (part of the current run's tally). */
    suspend fun handle(task: WorkerTask) = when (task) {
        is WorkerTask.ConsolidateMemory -> {
            var result: ConsolidationResult? = null
            try {
                result = job.consolidate(task.userId)
            } finally {
                run.get()?.record(result)
            }
        }
    }

    /** One user right now (POST /tasks/memory/consolidate): not part of a run's tally. */
    suspend fun consolidate(userId: String): ConsolidationResult = job.consolidate(userId)

    private inner class Tally(private val users: Int, private val swept: Sweep.Result) {
        private val remaining = AtomicInteger(users)
        private val ops = AtomicInteger()
        private val outcomes = ConcurrentHashMap<String, AtomicInteger>()

        /** [result] null = the task failed or was cancelled. */
        fun record(result: ConsolidationResult?) {
            ops.addAndGet(result?.ops ?: 0)
            outcomes.computeIfAbsent(result?.outcome?.wire ?: FAILED) { AtomicInteger() }.incrementAndGet()
            if (remaining.decrementAndGet() == 0) finish()
        }

        fun finish() {
            val counts = ConsolidationOutcome.entries.map { it.wire }.plus(FAILED)
                .joinToString(" ") { "$it=${outcomes[it]?.get() ?: 0}" }
            log.info(
                "memory_consolidation users={} ops={} {} expired={} purged={} paused_by={}",
                users,
                ops.get(),
                counts,
                swept.expired,
                swept.purged,
                job.pausedBy ?: "none",
            )
        }
    }

    private companion object {
        const val FAILED = "failed"
    }
}
