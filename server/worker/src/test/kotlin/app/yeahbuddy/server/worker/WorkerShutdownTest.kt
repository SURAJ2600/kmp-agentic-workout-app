// "App-scoped work needs a drain" (plan M11 §4 row 4): on shutdown the task queue and the M17 export poller are
// cancelled AND joined while the AI clients and the DB pool are still open (a task's finally blocks release its
// lease; the gateway settles spend; an export build's transaction ends), and only then are they closed. A queue that
// has drained accepts nothing more.
package app.yeahbuddy.server.worker

import app.yeahbuddy.server.worker.tasks.WorkerTask
import io.ktor.server.config.MapApplicationConfig
import io.ktor.server.testing.TestApplication
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.runBlocking
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

class WorkerShutdownTest {

    @Test
    fun given_runningTask_when_stopping_then_drainedBeforeAiAndDbClose() = runBlocking {
        val order = CopyOnWriteArrayList<String>()
        val started = CompletableDeferred<Unit>()
        val jobs = unreachableJobs(
            handler = { _ ->
                started.complete(Unit)
                try {
                    awaitCancellation()
                } finally {
                    order += "task finished"
                }
            },
        )
        val app = TestApplication {
            environment { config = MapApplicationConfig() }
            application {
                installShutdown(
                    jobs,
                    listOf(
                        AutoCloseable { order += "ai closed" },
                        AutoCloseable {
                            order +=
                                "db closed"
                        },
                    ),
                )
            }
        }
        app.start()
        jobs.queue.enqueue(listOf(WorkerTask.ConsolidateMemory("uid-1")))
        started.await()

        app.stop()

        assertEquals(listOf("task finished", "ai closed", "db closed"), order)
        assertFalse(jobs.queue.enqueue(listOf(WorkerTask.ConsolidateMemory("uid-2"))))
    }

    @Test
    fun given_exportBuildRunning_when_stopping_then_pollerDrainedBeforeDbCloses() = runBlocking {
        val order = CopyOnWriteArrayList<String>()
        val started = CompletableDeferred<Unit>()
        val jobs = unreachableJobs(
            exportTick = {
                started.complete(Unit)
                try {
                    awaitCancellation()
                } finally {
                    order += "export finished"
                }
            },
        )
        val app = TestApplication {
            environment { config = MapApplicationConfig() }
            application { installShutdown(jobs, listOf(AutoCloseable { order += "db closed" })) }
        }
        app.start()
        jobs.start()
        started.await()

        app.stop()

        assertEquals(listOf("export finished", "db closed"), order)
    }
}
