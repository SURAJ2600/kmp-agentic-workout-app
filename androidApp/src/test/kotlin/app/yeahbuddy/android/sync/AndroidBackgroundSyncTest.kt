// The WorkManager jobs behind background sync, on WorkManager's in-memory test instance: one "sync" job 10 s after a
// change (a new change replaces it), one immediate job after a finished workout, one 12-hourly job (online, battery not
// low) that re-scheduling keeps, and sign-out cancels them all.
package app.yeahbuddy.android.sync

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import androidx.work.NetworkType
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.testing.SynchronousExecutor
import androidx.work.testing.WorkManagerTestInitHelper
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.concurrent.TimeUnit
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
class AndroidBackgroundSyncTest {

    private val context = ApplicationProvider.getApplicationContext<Context>()
    private lateinit var sync: AndroidBackgroundSync

    @BeforeTest
    fun setUp() {
        WorkManagerTestInitHelper.initializeTestWorkManager(
            context,
            Configuration.Builder().setExecutor(SynchronousExecutor()).build(),
        )
        sync = AndroidBackgroundSync(context)
    }

    private fun jobs(name: String): List<WorkInfo> =
        WorkManager.getInstance(context).getWorkInfosForUniqueWork(name).get()

    private fun waiting(name: String) = jobs(name).filter { it.state == WorkInfo.State.ENQUEUED }

    @Test
    fun given_changes_when_scheduledSoon_then_oneJob_tenSecondsLater_onceOnline() {
        sync.scheduleSoon()
        val first = waiting(AndroidBackgroundSync.SYNC_SOON).single()
        sync.scheduleSoon()

        val job = waiting(AndroidBackgroundSync.SYNC_SOON).single()
        assertTrue(job.id != first.id) // REPLACE: the wait starts again after the last change
        assertEquals(TimeUnit.SECONDS.toMillis(10), job.initialDelayMillis)
        assertEquals(NetworkType.CONNECTED, job.constraints.requiredNetworkType)
    }

    @Test
    fun given_aFinishedWorkout_when_scheduledNow_then_aJobWithoutDelay_onceOnline() {
        sync.scheduleNow()

        val job = waiting(AndroidBackgroundSync.SYNC_NOW).single()
        assertEquals(0, job.initialDelayMillis)
        assertEquals(NetworkType.CONNECTED, job.constraints.requiredNetworkType)
    }

    @Test
    fun given_anAccount_when_periodicScheduledTwice_then_oneTwelveHourJob_kept() {
        sync.schedulePeriodic()
        val first = waiting(AndroidBackgroundSync.SYNC_PERIODIC).single()
        sync.schedulePeriodic()

        val job = waiting(AndroidBackgroundSync.SYNC_PERIODIC).single()
        assertEquals(first.id, job.id) // KEEP: an app start doesn't push the next run back
        assertEquals(TimeUnit.HOURS.toMillis(12), job.periodicityInfo?.repeatIntervalMillis)
        assertEquals(NetworkType.CONNECTED, job.constraints.requiredNetworkType)
        assertTrue(job.constraints.requiresBatteryNotLow())
    }

    @Test
    fun given_jobs_when_cancelled_then_noneLeft() {
        sync.scheduleSoon()
        sync.scheduleNow()
        sync.schedulePeriodic()

        sync.cancelAll()

        listOf(
            AndroidBackgroundSync.SYNC_SOON,
            AndroidBackgroundSync.SYNC_NOW,
            AndroidBackgroundSync.SYNC_PERIODIC,
        ).forEach { assertEquals(emptyList(), waiting(it), it) }
    }
}
