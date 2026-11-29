// Keeps the rest countdown exact while the phone is locked: a foreground service (an ongoing notification the user
// can see) holding a PARTIAL_WAKE_LOCK until the rest ends, so the CPU doesn't sleep and the alert fires on time.
// Android analogy: the same as a music player's service, only it lives for at most a few minutes.
//
// Android 14+ (API 34): type "shortService" — no special permission or Play declaration, but the system stops it
// after ~3 minutes and calls onTimeout(). Rests run up to 5:00, so AndroidRestAlarm also sets an inexact
// AlarmManager alarm (RestAlarmReceiver) for the same moment; whichever fires first posts the alert, the other one
// re-posts the same notification silently (setOnlyAlertOnce). Below 14 it's a plain foreground service (no limit).
package app.yeahbuddy.android.workout

import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import app.yeahbuddy.workout.ActiveWorkoutStore
import org.koin.core.context.GlobalContext

class RestTimerService : Service() {
    private val handler = Handler(Looper.getMainLooper())
    private var wakeLock: PowerManager.WakeLock? = null
    private var rest: RestAlert? = null
    private val fire = Runnable { rest?.let(::alertAndStop) }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> RestAlert.from(intent)?.let(::run) ?: stopNow(alreadyForeground = false)

            // The notification's Skip: the shared store saves it and cancels the alarm (which stops this service).
            ACTION_SKIP -> {
                GlobalContext.getOrNull()?.get<ActiveWorkoutStore>()?.onSkipRest()
                stopNow(alreadyForeground = true)
            }

            else -> stopNow(alreadyForeground = false)
        }
        return START_NOT_STICKY // after process death the app restores the rest itself (ActiveWorkoutStore)
    }

    private fun run(alert: RestAlert) {
        rest = alert
        // startForegroundService() demands startForeground() within seconds, even if the rest is already over.
        goForeground(alert)
        handler.removeCallbacks(fire)
        val remaining = alert.endsAtMs - System.currentTimeMillis()
        if (remaining <= 0) {
            alertAndStop(alert)
            return
        }
        holdWakeLock(remaining + WAKE_LOCK_SLACK_MS)
        handler.postDelayed(fire, remaining)
    }

    private fun goForeground(alert: RestAlert) {
        val notification = RestNotifications.running(this, alert)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(
                RestNotifications.ID_RUNNING,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SHORT_SERVICE,
            )
        } else {
            startForeground(RestNotifications.ID_RUNNING, notification)
        }
    }

    private fun alertAndStop(alert: RestAlert) {
        RestAlarmFallback.cancel(this) // this one fired on time: the late backup isn't needed
        RestNotifications.alert(this, alert.title, alert.body)
        stopNow(alreadyForeground = true)
    }

    /** The ~3 minute shortService limit (API 34): hand the rest of the wait to the AlarmManager backup and stop. */
    override fun onTimeout(startId: Int) {
        rest?.let { RestAlarmFallback.set(this, it) }
        stopNow(alreadyForeground = true)
    }

    override fun onTimeout(startId: Int, fgsType: Int) = onTimeout(startId)

    override fun onDestroy() {
        handler.removeCallbacks(fire)
        releaseWakeLock()
        super.onDestroy()
    }

    private fun stopNow(alreadyForeground: Boolean) {
        handler.removeCallbacks(fire)
        releaseWakeLock()
        if (alreadyForeground) stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun holdWakeLock(timeoutMs: Long) {
        releaseWakeLock()
        val power = getSystemService(PowerManager::class.java) ?: return
        wakeLock = power.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, WAKE_LOCK_TAG).apply {
            setReferenceCounted(false)
            acquire(timeoutMs) // released when the rest ends, or by itself after the timeout
        }
    }

    private fun releaseWakeLock() {
        wakeLock?.takeIf { it.isHeld }?.release()
        wakeLock = null
    }

    companion object {
        const val ACTION_START = "app.yeahbuddy.rest.START"
        const val ACTION_SKIP = "app.yeahbuddy.rest.SKIP"
        private const val WAKE_LOCK_TAG = "YeahBuddy:rest"
        private const val WAKE_LOCK_SLACK_MS = 10_000L

        fun startIntent(context: Context, alert: RestAlert): Intent =
            alert.into(Intent(context, RestTimerService::class.java).setAction(ACTION_START))
    }
}
