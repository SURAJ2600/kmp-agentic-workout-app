// The rest timer's notifications. Two channels:
//  - rest_timer (high importance): the "Rest done" alert at 0:00, with sound + vibration, shown on the lock screen.
//  - rest_timer_running (low): the quiet ongoing countdown the foreground service must show while it runs.
// When notifications are turned off (Android 13+ asks; we only ask after the first finished workout), the alert still
// vibrates and plays the notification sound itself, so a rest never ends silently.
// Every PendingIntent is FLAG_IMMUTABLE: other apps that get hold of it can't change where it goes.
package app.yeahbuddy.android.workout

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.os.Build
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import app.yeahbuddy.android.MainActivity
import app.yeahbuddy.android.R

object RestNotifications {
    const val CHANNEL_ALERT = "rest_timer"
    const val CHANNEL_RUNNING = "rest_timer_running"
    const val ID_RUNNING = 4101
    const val ID_ALERT = 4102

    /** Short-long-short buzz: noticeable in a gym bag or on a bench. */
    private val VIBRATION = longArrayOf(0, 250, 150, 500, 150, 250)

    /** Creates both channels (safe to call on every start; Android keeps the user's changes). */
    fun createChannels(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        val alert = NotificationChannel(
            CHANNEL_ALERT,
            context.getString(R.string.rest_channel_alert),
            NotificationManager.IMPORTANCE_HIGH,
        ).apply {
            description = context.getString(R.string.rest_channel_alert_description)
            enableVibration(true)
            vibrationPattern = VIBRATION
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            setSound(
                RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION),
                AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_NOTIFICATION_EVENT).build(),
            )
        }
        val running = NotificationChannel(
            CHANNEL_RUNNING,
            context.getString(R.string.rest_channel_running),
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = context.getString(R.string.rest_channel_running_description)
            setShowBadge(false)
        }
        manager.createNotificationChannels(listOf(alert, running))
    }

    /** The ongoing countdown ("Rest · 1:12", counting down by itself) with a Skip action; tap opens the app. */
    fun running(context: Context, rest: RestAlert): Notification = NotificationCompat.Builder(context, CHANNEL_RUNNING)
        .setSmallIcon(R.drawable.ic_timer)
        .setContentTitle(context.getString(R.string.rest_running_title))
        .setContentText(rest.body)
        .setWhen(rest.endsAtMs)
        .setShowWhen(true)
        .setUsesChronometer(true)
        .setChronometerCountDown(true)
        .setOngoing(true)
        .setOnlyAlertOnce(true)
        .setSilent(true)
        .setCategory(NotificationCompat.CATEGORY_STOPWATCH)
        .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
        .setContentIntent(openApp(context))
        .addAction(0, context.getString(R.string.rest_skip), skip(context))
        .build()

    /** "Rest done / Next: Barbell row, 80 kg × 8" — or, with notifications off, the same buzz and sound without it. */
    fun alert(context: Context, title: String, body: String) {
        if (canNotify(context)) {
            val notification = NotificationCompat.Builder(context, CHANNEL_ALERT)
                .setSmallIcon(R.drawable.ic_timer)
                .setContentTitle(title)
                .setContentText(body)
                .setPriority(NotificationCompat.PRIORITY_HIGH) // Android 7 and older (no channels)
                .setCategory(NotificationCompat.CATEGORY_ALARM)
                .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
                .setVibrate(VIBRATION)
                .setDefaults(NotificationCompat.DEFAULT_SOUND)
                .setOnlyAlertOnce(true) // the fallback alarm may post the same alert again: buzz once
                .setAutoCancel(true)
                .setContentIntent(openApp(context))
                .build()
            notifyIfAllowed(context, ID_ALERT, notification)
        } else {
            buzzAndRing(context)
        }
    }

    /** Removes a "Rest done" alert still in the shade (a new rest started, or the workout ended). */
    fun clearAlert(context: Context) = NotificationManagerCompat.from(context).cancel(ID_ALERT)

    /**
     * Opens the app on the session (expanded, not the mini bar). SINGLE_TOP + CLEAR_TOP: the running MainActivity
     * gets the intent in onNewIntent instead of a second copy being stacked; a cold start reads it in onCreate.
     */
    fun openApp(context: Context): PendingIntent {
        val intent = Intent.makeMainActivity(ComponentName(context, MainActivity::class.java))
            .addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP,
            )
            .putExtra(OpenSessionRequests.EXTRA_OPEN_SESSION, true)
        return PendingIntent.getActivity(context, 0, intent, IMMUTABLE_UPDATE)
    }

    private fun skip(context: Context): PendingIntent = PendingIntent.getService(
        context,
        0,
        Intent(context, RestTimerService::class.java).setAction(RestTimerService.ACTION_SKIP),
        IMMUTABLE_UPDATE,
    )

    private fun canNotify(context: Context): Boolean {
        val permitted = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED
        return permitted && NotificationManagerCompat.from(context).areNotificationsEnabled()
    }

    private fun notifyIfAllowed(context: Context, id: Int, notification: Notification) {
        val allowed = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED
        if (allowed) NotificationManagerCompat.from(context).notify(id, notification)
    }

    private fun buzzAndRing(context: Context) {
        RingtoneManager.getRingtone(context, RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION))?.apply {
            audioAttributes = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_NOTIFICATION_EVENT).build()
            play()
        }
        // Notification usage, like the alert it stands in for: silent mode and Do Not Disturb still win (DND/Focus:
        // system wins). Not "unknown" usage either: that vibration from a background app is muted to zero.
        val buzz = VibrationEffect.createWaveform(VIBRATION, -1)
        val vibrator = vibrator(context) ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            vibrator.vibrate(buzz, VibrationAttributes.createForUsage(VibrationAttributes.USAGE_NOTIFICATION))
        } else {
            @Suppress("DEPRECATION") // the AudioAttributes overload is the pre-33 way to say "notification"
            vibrator.vibrate(buzz, AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_NOTIFICATION).build())
        }
    }

    private fun vibrator(context: Context): Vibrator? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        context.getSystemService(VibratorManager::class.java)?.defaultVibrator
    } else {
        @Suppress("DEPRECATION") // VibratorManager is API 31+
        context.getSystemService(Vibrator::class.java)
    }

    private const val IMMUTABLE_UPDATE = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
}
