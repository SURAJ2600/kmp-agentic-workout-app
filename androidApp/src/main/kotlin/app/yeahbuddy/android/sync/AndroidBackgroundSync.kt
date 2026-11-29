// M06: how Android runs sync when the app is closed or killed: WorkManager jobs (like a JobScheduler that also
// survives reboots), each running SyncWorker. Three unique jobs, so calling again never piles up copies:
// - "sync": 10 s after the last change, once online. REPLACE restarts the 10 s on every change (a debounce).
// - "sync_now": right after a finished workout, expedited (runs at once, even in Doze) on Android 12+. Older versions
//   would run an expedited job as a foreground service with a notification, so there it is an ordinary job.
// - "sync_periodic": every 12 h while online and the battery isn't low. KEEP: re-scheduling at every app start
//   doesn't push the next run back.
package app.yeahbuddy.android.sync

import android.content.Context
import android.os.Build
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequest
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import app.yeahbuddy.platform.BackgroundSync
import java.util.concurrent.TimeUnit

class AndroidBackgroundSync(context: Context) : BackgroundSync {
    private val appContext = context.applicationContext
    private val work by lazy { WorkManager.getInstance(appContext) }

    override fun scheduleSoon() {
        val request = oneTime { setInitialDelay(SOON_DELAY_SECONDS, TimeUnit.SECONDS) }
        work.enqueueUniqueWork(SYNC_SOON, ExistingWorkPolicy.REPLACE, request)
    }

    override fun scheduleNow() {
        val request = oneTime {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
            }
        }
        work.enqueueUniqueWork(SYNC_NOW, ExistingWorkPolicy.REPLACE, request)
    }

    override fun schedulePeriodic() {
        val request = PeriodicWorkRequestBuilder<SyncWorker>(PERIOD_HOURS, TimeUnit.HOURS)
            .setConstraints(
                Constraints.Builder()
                    .setRequiredNetworkType(NetworkType.CONNECTED)
                    .setRequiresBatteryNotLow(true)
                    .build(),
            )
            .build()
        work.enqueueUniquePeriodicWork(SYNC_PERIODIC, ExistingPeriodicWorkPolicy.KEEP, request)
    }

    override fun cancelAll() {
        listOf(SYNC_SOON, SYNC_NOW, SYNC_PERIODIC).forEach(work::cancelUniqueWork)
    }

    private fun oneTime(configure: OneTimeWorkRequest.Builder.() -> Unit): OneTimeWorkRequest =
        OneTimeWorkRequestBuilder<SyncWorker>()
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .apply(configure)
            .build()

    companion object {
        const val SYNC_SOON = "sync"
        const val SYNC_NOW = "sync_now"
        const val SYNC_PERIODIC = "sync_periodic"
        const val SOON_DELAY_SECONDS = 10L
        const val PERIOD_HOURS = 12L
    }
}
