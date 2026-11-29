// The rest timer's channels and notifications: the alert channel is high importance (lock screen, sound), the
// countdown is quiet, and every PendingIntent is immutable.
package app.yeahbuddy.android.workout

import android.Manifest
import android.app.Application
import android.app.NotificationManager
import android.app.PendingIntent
import android.os.VibrationAttributes
import android.os.VibratorManager
import androidx.test.core.app.ApplicationProvider
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
class RestNotificationsTest {

    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val manager = app.getSystemService(NotificationManager::class.java)
    private val alert = RestAlert(System.currentTimeMillis() + 90_000L, "Rest done", "Next: Barbell row, 80 kg × 8")

    @BeforeTest
    fun setUp() = RestNotifications.createChannels(app)

    @Test
    fun given_channels_when_created_then_alertIsHighAndCountdownIsLow() {
        assertEquals(NotificationManager.IMPORTANCE_HIGH, manager.getNotificationChannel("rest_timer").importance)
        assertEquals(
            NotificationManager.IMPORTANCE_LOW,
            manager.getNotificationChannel("rest_timer_running").importance,
        )
    }

    @Test
    fun given_rest_when_countdownBuilt_then_countsDownToTheEndWithImmutableIntents() {
        val notification = RestNotifications.running(app, alert)

        assertEquals("rest_timer_running", notification.channelId)
        assertEquals(alert.endsAtMs, notification.`when`)
        assertTrue(notification.extras.getBoolean("android.chronometerCountDown"))
        assertImmutable(notification.contentIntent)
        assertEquals(1, notification.actions.size) // Skip rest
        assertImmutable(notification.actions.single().actionIntent)
    }

    @Test
    fun given_notificationsAllowed_when_restEnds_then_alertPostedOnTheHighChannel() {
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)

        RestNotifications.alert(app, "Rest done", "Next: Barbell row, 80 kg × 8")

        val posted = assertNotNull(shadowOf(manager).getNotification(RestNotifications.ID_ALERT))
        assertEquals("rest_timer", posted.channelId)
        assertEquals("Next: Barbell row, 80 kg × 8", posted.extras.getString("android.text"))
        assertImmutable(posted.contentIntent)
    }

    @Test
    fun given_notificationsDenied_when_restEnds_then_noNotificationButNoCrash() {
        shadowOf(app).denyPermissions(Manifest.permission.POST_NOTIFICATIONS)

        RestNotifications.alert(app, "Rest done", "Next")

        assertEquals(0, shadowOf(manager).size()) // it buzzes and rings instead
    }

    @Test
    fun given_notificationsDenied_when_restEnds_then_theBuzzIsANotification_soSilentModeAndDndStillWin() {
        shadowOf(app).denyPermissions(Manifest.permission.POST_NOTIFICATIONS)

        RestNotifications.alert(app, "Rest done", "Next")

        val vibrator = app.getSystemService(VibratorManager::class.java).defaultVibrator
        val attributes = shadowOf(vibrator).vibrationAttributesFromLastVibration as VibrationAttributes
        assertEquals(VibrationAttributes.USAGE_NOTIFICATION, attributes.usage)
    }

    private fun assertImmutable(intent: PendingIntent) =
        assertTrue(shadowOf(intent).flags and PendingIntent.FLAG_IMMUTABLE != 0, "PendingIntent must be immutable")
}
