// The background sync job: WorkManager's test builder makes a real SyncWorker around a real SyncScheduler (virtual
// time, a fake runner instead of the network). A sync that went through → success; a failed one → retry (WorkManager
// backs off and runs it again); nobody may sync (signed out, or the owner check said no) → success with nothing
// pushed, because retrying would never help.
package app.yeahbuddy.android.sync

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.work.ListenableWorker
import androidx.work.WorkerFactory
import androidx.work.WorkerParameters
import androidx.work.testing.TestListenableWorkerBuilder
import app.yeahbuddy.platform.AssumeOnline
import app.yeahbuddy.platform.NoBackgroundSync
import app.yeahbuddy.sync.LocalSyncProgress
import app.yeahbuddy.sync.SyncAccount
import app.yeahbuddy.sync.SyncOutcome
import app.yeahbuddy.sync.SyncRunner
import app.yeahbuddy.sync.SyncScheduler
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.testTimeSource
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.seconds

@RunWith(RobolectricTestRunner::class)
class SyncWorkerTest {

    private val context = ApplicationProvider.getApplicationContext<Context>()

    /** Counts the syncs that reached the network (each would push the outbox). */
    private class FakeRunner(private val outcome: SyncOutcome) : SyncRunner {
        var pushes = 0

        override suspend fun sync(uid: String?, isGuest: Boolean): SyncOutcome {
            pushes++
            return outcome
        }
    }

    private fun TestScope.scheduler(runner: SyncRunner, account: SyncAccount?) = SyncScheduler(
        runner = runner,
        accounts = MutableStateFlow(account),
        progress = MutableStateFlow(LocalSyncProgress(pending = 1, lastSuccessAtMs = null)),
        connectivity = AssumeOnline,
        background = NoBackgroundSync,
        scope = backgroundScope,
        timeSource = testTimeSource,
    ).also { runCurrent() }

    private fun worker(scheduler: SyncScheduler): SyncWorker = TestListenableWorkerBuilder.from(
        context,
        SyncWorker::class.java,
    ).setWorkerFactory(
        object : WorkerFactory() {
            override fun createWorker(
                appContext: Context,
                workerClassName: String,
                workerParameters: WorkerParameters,
            ) = SyncWorker(appContext, workerParameters, scheduler::syncInBackground)
        },
    ).build()

    @Test
    fun given_anAccount_when_theSyncGoesThrough_then_success() = runTest {
        val runner = FakeRunner(SyncOutcome.Success(pushed = 3, pulled = 0))
        val scheduler = scheduler(runner, SyncAccount("u1", isGuest = false))
        val before = runner.pushes // the account being ready already ran one

        val result = worker(scheduler).doWork()

        assertEquals(ListenableWorker.Result.success(), result)
        assertEquals(before + 1, runner.pushes)
    }

    @Test
    fun given_anAccount_when_theSyncFails_then_retry() = runTest {
        val runner = FakeRunner(SyncOutcome.Failed(backoff = 30.seconds))
        val scheduler = scheduler(runner, SyncAccount("u1", isGuest = false))

        assertEquals(ListenableWorker.Result.retry(), worker(scheduler).doWork())
    }

    @Test
    fun given_rateLimited_when_run_then_retry() = runTest {
        val runner = FakeRunner(SyncOutcome.RateLimited(retryAfter = 60.seconds))
        val scheduler = scheduler(runner, SyncAccount("u1", isGuest = false))

        assertEquals(ListenableWorker.Result.retry(), worker(scheduler).doWork())
    }

    @Test
    fun given_theOwnerCheckDeniesSync_when_run_then_successWithNothingPushed() = runTest {
        // LocalDataOwner lets nobody sync (another account's workouts, or signed out): the job waits for the session,
        // then gives up without a retry.
        val runner = FakeRunner(SyncOutcome.Success(pushed = 1, pulled = 0))
        val scheduler = scheduler(runner, account = null)

        val result = worker(scheduler).doWork()

        assertEquals(ListenableWorker.Result.success(), result)
        assertEquals(0, runner.pushes)
    }
}
