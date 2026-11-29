// The backup for the rest alert: an AlarmManager alarm at the rest's end, delivered to RestAlarmReceiver.
// setAndAllowWhileIdle needs no permission (unlike exact alarms) and still fires in Doze, but Android may deliver it
// a little late — so it is only the backup: RestTimerService fires on time and cancels it. It covers the cases the
// service can't: the shortService ~3 min limit (API 34+), a killed process, and an app that can't start a
// foreground service from the background.
package app.yeahbuddy.android.workout

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

object RestAlarmFallback {
    fun set(context: Context, alert: RestAlert) {
        val alarms = context.getSystemService(AlarmManager::class.java) ?: return
        alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, alert.endsAtMs, pendingIntent(context, alert))
    }

    fun cancel(context: Context) {
        context.getSystemService(AlarmManager::class.java)?.cancel(pendingIntent(context, null))
    }

    /** One alarm at a time: the same request code + intent means a new one replaces the old (extras updated). */
    private fun pendingIntent(context: Context, alert: RestAlert?): PendingIntent {
        val intent = Intent(context, RestAlarmReceiver::class.java).setAction(ACTION_ALERT)
        alert?.into(intent)
        return PendingIntent.getBroadcast(
            context,
            0,
            intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
    }

    private const val ACTION_ALERT = "app.yeahbuddy.rest.ALERT"
}

/** Posts the "Rest done" alert when the backup alarm goes off. Not exported: only our own PendingIntent reaches it. */
class RestAlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val alert = RestAlert.from(intent) ?: return
        RestNotifications.alert(context, alert.title, alert.body)
    }
}
