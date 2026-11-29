// Locally, nothing else tells the worker an export was requested, so it looks for queued ones every few seconds
// (jobs.privacy.exportPollMs; WorkerWiring only builds it with APP_ENV=local). M19 replaces it with Cloud Tasks.
// Like the task queue it is app-scoped work, so shutdown drains it (cancel + join) before the DB pool closes.
package app.yeahbuddy.server.worker.privacy

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineName
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.slf4j.LoggerFactory
import kotlin.time.Duration

class ExportPoller(private val interval: Duration, private val tick: suspend () -> Unit) {

    private val log = LoggerFactory.getLogger(ExportPoller::class.java)
    private val job = SupervisorJob()
    private val scope = CoroutineScope(job + Dispatchers.IO + CoroutineName("export-poller"))

    fun start() {
        scope.launch {
            while (isActive) {
                runTick()
                delay(interval)
            }
        }
    }

    /** Cancels the loop and waits up to [timeout] for a running build to finish (its transaction ends cleanly). */
    suspend fun drain(timeout: Duration) {
        if (withTimeoutOrNull(timeout) { job.cancelAndJoin() } == null) log.warn("export_poller_drain_timeout")
    }

    private suspend fun runTick() {
        try {
            tick()
        } catch (e: CancellationException) {
            throw e
        } catch (
            @Suppress("TooGenericExceptionCaught") e: Exception, // e.g. the DB is down: try again next tick
        ) {
            log.error("export_poller_failed error={}", e::class.simpleName)
        }
    }
}
