// M06: the WorkManager job behind every background sync (soon after a change, right after a finished workout, and
// every 12 h). It only asks the shared SyncScheduler for one run, so the app's own triggers and the OS's never sync at
// the same time. The process may have been started just for this job: the scheduler waits for the session first.
// Its answer maps onto WorkManager: SUCCESS → done (also when nobody may sync: retrying wouldn't help), RETRY → again
// after WorkManager's backoff.
package app.yeahbuddy.android.sync

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import app.yeahbuddy.sync.BackgroundSyncResult
import app.yeahbuddy.sync.SyncScheduler
import org.koin.core.context.GlobalContext

class SyncWorker internal constructor(
    context: Context,
    params: WorkerParameters,
    private val sync: suspend () -> BackgroundSyncResult,
) : CoroutineWorker(context, params) {

    /** The constructor WorkManager calls: the app-wide scheduler from Koin (started in YeahBuddyApp). */
    constructor(context: Context, params: WorkerParameters) :
        this(context, params, { GlobalContext.get().get<SyncScheduler>().syncInBackground() })

    override suspend fun doWork(): Result = when (sync()) {
        BackgroundSyncResult.SUCCESS -> Result.success()
        BackgroundSyncResult.RETRY -> Result.retry()
    }
}
