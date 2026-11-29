// TaskQueue inside this JVM: every task is a coroutine in the queue's own scope, at most [concurrency] running at
// once (a Semaphore, like a fixed thread pool). No retries: a failed task is logged (ids and the error's class only)
// and dropped. Shutdown (plan §4 row 4, "app-scoped work needs a drain"): [drain] cancels the scope AND waits for every
// task to finish its finally blocks (lease released, spend settled by the gateway) before the DB and AI clients close.
package app.yeahbuddy.server.worker.tasks

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineName
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.isActive
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull
import org.slf4j.LoggerFactory
import kotlin.time.Duration

class InProcessTaskQueue(concurrency: Int, private val handler: suspend (WorkerTask) -> Unit) : TaskQueue {

    private val log = LoggerFactory.getLogger(InProcessTaskQueue::class.java)
    private val job = SupervisorJob()
    private val scope = CoroutineScope(job + Dispatchers.IO + CoroutineName("worker-tasks"))
    private val permits = Semaphore(concurrency)

    override fun enqueue(tasks: List<WorkerTask>): Boolean {
        if (!scope.isActive) return false
        tasks.forEach { task -> scope.launch { permits.withPermit { runOne(task) } } }
        return true
    }

    /** Waits until every task accepted so far has finished (the local script and tests). */
    suspend fun awaitIdle() {
        while (true) {
            val running = job.children.toList().ifEmpty { return }
            running.joinAll()
        }
    }

    /** Cancels every task and waits up to [timeout] for them to finish; accepts nothing afterwards. */
    suspend fun drain(timeout: Duration) {
        if (withTimeoutOrNull(timeout) { job.cancelAndJoin() } == null) {
            log.warn("worker_tasks_drain_timeout running={}", job.children.count())
        }
    }

    private suspend fun runOne(task: WorkerTask) {
        try {
            handler(task)
        } catch (e: CancellationException) {
            throw e
        } catch (
            @Suppress("TooGenericExceptionCaught") e: Exception, // one task's failure must not stop the others
        ) {
            log.error("worker_task_failed task={} error={}", task.name, e::class.simpleName)
        }
    }

    private val WorkerTask.name: String
        get() = when (this) {
            is WorkerTask.ConsolidateMemory -> "consolidate_memory user=$userId"
        }
}
