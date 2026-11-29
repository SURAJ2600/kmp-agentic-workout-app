// SyncScheduler on virtual time with a fake runner: which trigger runs a sync when (session ready, app opened, a
// change + 5 s quiet, a finished workout, back online), how failures back off and 429s hold every trigger, and what
// the background jobs and the UI status get.
package app.yeahbuddy.sync

import app.yeahbuddy.platform.BackgroundSync
import app.yeahbuddy.platform.Connectivity
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.testTimeSource
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

@OptIn(ExperimentalCoroutinesApi::class)
class SyncSchedulerTest {

    private class FakeRunner : SyncRunner {
        val runs = mutableListOf<Long>() // virtual ms of each run
        val outcomes = ArrayDeque<SyncOutcome>()
        lateinit var now: () -> Long

        override suspend fun sync(uid: String?, isGuest: Boolean): SyncOutcome {
            runs += now()
            return outcomes.removeFirstOrNull() ?: SyncOutcome.Success(pushed = 0, pulled = 0)
        }
    }

    private class FakeConnectivity : Connectivity {
        var onChange: (Boolean) -> Unit = {}

        override fun watch(onChange: (online: Boolean) -> Unit) {
            this.onChange = onChange
            onChange(true)
        }
    }

    private class FakeBackground : BackgroundSync {
        val calls = mutableListOf<String>()

        override fun scheduleSoon() {
            calls += "soon"
        }

        override fun scheduleNow() {
            calls += "now"
        }

        override fun schedulePeriodic() {
            calls += "periodic"
        }

        override fun cancelAll() {
            calls += "cancel"
        }
    }

    private val runner = FakeRunner()
    private val accounts = MutableStateFlow<SyncAccount?>(null)
    private val progress = MutableStateFlow(LocalSyncProgress(pending = 0, lastSuccessAtMs = null))
    private var pending: Long
        get() = progress.value.pending
        set(value) {
            progress.value = progress.value.copy(pending = value)
        }
    private val connectivity = FakeConnectivity()
    private val background = FakeBackground()

    private fun TestScope.scheduler(): SyncScheduler {
        runner.now = { testScheduler.currentTime }
        return SyncScheduler(
            runner,
            accounts,
            progress,
            connectivity,
            background,
            backgroundScope,
            testTimeSource,
        ).also { runCurrent() }
    }

    private fun TestScope.signIn() {
        accounts.value = SyncAccount("u1", isGuest = false)
        runCurrent()
    }

    @Test
    fun given_noAccount_when_triggered_then_nothingRuns() = runTest {
        val scheduler = scheduler()

        scheduler.onForeground()
        pending = 3
        advanceTimeBy(1.minutes)

        assertEquals(emptyList(), runner.runs)
        assertEquals(SyncOutcome.NotAllowed, scheduler.syncNow())
    }

    @Test
    fun given_anAccountMayNowSync_when_ready_then_runsAtOnce_andKeepsThePeriodicJob() = runTest {
        scheduler()

        signIn()

        assertEquals(listOf(0L), runner.runs)
        assertEquals(listOf("periodic"), background.calls)
    }

    @Test
    fun given_coldStart_when_nobodyIsSignedInYet_then_backgroundJobsAreKept() = runTest {
        // WorkManager may have started this process to run a sync job: cancelling now would cancel that very job.
        scheduler()

        assertEquals(emptyList(), background.calls)
    }

    @Test
    fun given_theAccountGoesAway_when_signedOut_then_backgroundJobsAreCancelled() = runTest {
        scheduler()
        signIn()

        accounts.value = null
        runCurrent()

        assertEquals("cancel", background.calls.last())
    }

    @Test
    fun given_threeQuickChanges_when_saved_then_oneRunFiveSecondsAfterTheLast() = runTest {
        scheduler()
        signIn()
        runner.runs.clear()

        repeat(3) {
            pending += 1
            advanceTimeBy(2.seconds)
        }
        // changes at 0, 2 and 4 s → due at 9 s
        advanceTimeBy(2.seconds)
        assertEquals(emptyList(), runner.runs)
        advanceTimeBy(1.seconds + 1.milliseconds)

        assertEquals(listOf(9_000L), runner.runs)
        assertEquals(3, background.calls.count { it == "soon" })
    }

    @Test
    fun given_theOutboxShrinks_when_pushed_then_noNewRun() = runTest {
        pending = 5
        scheduler()
        signIn()
        runner.runs.clear()

        pending = 0
        advanceTimeBy(1.minutes)

        assertEquals(emptyList(), runner.runs)
    }

    @Test
    fun given_signedIn_when_appComesToTheFront_then_runsNow() = runTest {
        val scheduler = scheduler()
        signIn()
        advanceTimeBy(10.seconds)

        scheduler.onForeground()
        runCurrent()

        assertEquals(listOf(0L, 10_000L), runner.runs)
    }

    @Test
    fun given_aFinishedWorkout_when_requested_then_runsNow_andAsksForExpeditedBackgroundWork() = runTest {
        val scheduler = scheduler()
        signIn()
        advanceTimeBy(3.seconds)

        scheduler.requestSync(immediate = true)
        runCurrent()

        assertEquals(listOf(0L, 3_000L), runner.runs)
        assertEquals("now", background.calls.last())
    }

    @Test
    fun given_changesWaiting_when_theNetworkComesBack_then_runsNow() = runTest {
        scheduler()
        signIn()
        connectivity.onChange(false)
        pending = 2
        runCurrent()
        runner.runs.clear()
        advanceTimeBy(2.seconds)

        connectivity.onChange(true)
        runCurrent()

        assertEquals(listOf(2_000L), runner.runs)
    }

    @Test
    fun given_nothingWaiting_when_theNetworkComesBack_then_noRun() = runTest {
        scheduler()
        signIn()
        connectivity.onChange(false)
        runCurrent()
        runner.runs.clear()

        connectivity.onChange(true)
        runCurrent()

        assertEquals(emptyList(), runner.runs)
    }

    @Test
    fun given_aFailedRun_when_waiting_then_retriedAfterItsBackoff_andChangesDontJumpAhead() = runTest {
        runner.outcomes += SyncOutcome.Failed(30.seconds)
        scheduler()
        signIn() // run at 0 fails → again at 30 s

        advanceTimeBy(20.seconds)
        pending += 1 // debounce (25 s) must not run before the backoff ends
        advanceTimeBy(9.seconds)
        assertEquals(listOf(0L), runner.runs)
        advanceTimeBy(1.seconds + 1.milliseconds)

        assertEquals(listOf(0L, 30_000L), runner.runs)
        advanceTimeBy(15.minutes)
        assertEquals(2, runner.runs.size) // succeeded: nothing more
    }

    @Test
    fun given_aFailedRun_when_theAppComesToTheFront_then_runsNowAnyway() = runTest {
        runner.outcomes += SyncOutcome.Failed(15.minutes)
        val scheduler = scheduler()
        signIn()
        advanceTimeBy(1.minutes)

        scheduler.onForeground()
        runCurrent()

        assertEquals(listOf(0L, 60_000L), runner.runs)
    }

    @Test
    fun given_rateLimited_when_anyTriggerComesEarly_then_waitsForRetryAfter() = runTest {
        runner.outcomes += SyncOutcome.RateLimited(60.seconds)
        val scheduler = scheduler()
        signIn()
        advanceTimeBy(10.seconds)

        scheduler.onForeground()
        scheduler.requestSync(immediate = true)
        val early = async { scheduler.syncNow() }
        runCurrent()
        assertEquals(listOf(0L), runner.runs)
        assertEquals(SyncOutcome.RateLimited(50.seconds), early.await())
        advanceTimeBy(50.seconds + 1.seconds)

        assertEquals(listOf(0L, 60_000L), runner.runs)
    }

    @Test
    fun given_needsSession_when_ended_then_noRetryTimer() = runTest {
        runner.outcomes += SyncOutcome.NeedsSession(401, "unauthenticated")
        scheduler()
        signIn()

        advanceTimeBy(1.minutes)

        assertEquals(listOf(0L), runner.runs)
    }

    @Test
    fun given_noSessionInTime_when_aBackgroundJobRuns_then_successWithoutARun() = runTest {
        val scheduler = scheduler()

        val result = async { scheduler.syncInBackground() }
        advanceTimeBy(SyncScheduler.SESSION_WAIT + 1.seconds)

        assertEquals(BackgroundSyncResult.SUCCESS, result.await())
        assertEquals(emptyList(), runner.runs)
    }

    @Test
    fun given_aBackgroundJob_when_theRunFails_then_retry_andWhenItWorks_then_success() = runTest {
        val scheduler = scheduler()
        signIn()
        runner.outcomes += SyncOutcome.Failed(30.seconds)

        assertEquals(BackgroundSyncResult.RETRY, scheduler.syncInBackground())
        assertEquals(BackgroundSyncResult.SUCCESS, scheduler.syncInBackground())
    }

    @Test
    fun given_outboxAndLastSuccess_when_theyChange_then_statusFollows() = runTest {
        val scheduler = scheduler()

        progress.value = LocalSyncProgress(pending = 4, lastSuccessAtMs = 1_700_000_000_000)
        runCurrent()

        assertEquals(
            SyncStatus(pending = 4, lastSuccessAt = Instant.fromEpochMilliseconds(1_700_000_000_000)),
            scheduler.status.value,
        )
    }
}
