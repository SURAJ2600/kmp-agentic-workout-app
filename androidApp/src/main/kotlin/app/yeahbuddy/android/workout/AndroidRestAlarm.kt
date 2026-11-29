// Android's side of the shared RestAlarm: the shared ActiveWorkoutStore decides WHEN a rest ends (and saves it in the
// DB), this class makes the phone alert then — even locked, even if the app was swiped away.
// schedule(): start (or restart) RestTimerService with the new end time, and set the AlarmManager backup.
// cancel(): stop both and clear a "Rest done" alert still showing.
package app.yeahbuddy.android.workout

import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.core.content.ContextCompat
import app.yeahbuddy.platform.RestAlarm

class AndroidRestAlarm(private val context: Context) : RestAlarm {

    override fun schedule(endsAtMs: Long, title: String, body: String) {
        val alert = RestAlert(endsAtMs, title, body)
        RestNotifications.clearAlert(context)
        RestAlarmFallback.set(context, alert) // first: it still alerts if the service can't start
        try {
            ContextCompat.startForegroundService(context, RestTimerService.startIntent(context, alert))
        } catch (e: IllegalStateException) {
            // Android 12+ refuses to start a foreground service from the background (ForegroundServiceStartNot-
            // AllowedException), e.g. when the app restores a running rest while it isn't on screen. The backup
            // alarm above still alerts, maybe a little late.
            Log.i(TAG, "Foreground service start refused; the backup alarm will alert", e)
        }
    }

    override fun cancel() {
        RestAlarmFallback.cancel(context)
        context.stopService(Intent(context, RestTimerService::class.java))
        RestNotifications.clearAlert(context)
    }

    private companion object {
        const val TAG = "RestAlarm"
    }
}
