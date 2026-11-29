// The rest timer service under Robolectric (its main looper is paused, so time only moves when the test says so):
// it goes foreground with the countdown, fires the alert at the end and stops itself; on the shortService timeout it
// hands the rest to the backup alarm.
package app.yeahbuddy.android.workout

import android.Manifest
import android.app.AlarmManager
import android.app.Application
import android.app.NotificationManager
import androidx.test.core.app.ApplicationProvider
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import java.time.Duration
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
class RestTimerServiceTest {

    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val manager = app.getSystemService(NotificationManager::class.java)
    private val alarms = shadowOf(app.getSystemService(AlarmManager::class.java))

    @BeforeTest
    fun setUp() {
        RestNotifications.createChannels(app)
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
    }

    @Test
    fun given_rest_when_started_then_foregroundWithCountdown_andNoAlertYet() {
        val service = start(RestAlert(now() + 60_000L, "Rest done", "Next: Squat"))

        val foreground = assertNotNull(shadowOf(service).lastForegroundNotification)
        assertEquals("rest_timer_running", foreground.channelId)
        assertNull(shadowOf(manager).getNotification(RestNotifications.ID_ALERT))
        assertFalse(shadowOf(service).isStoppedBySelf)
    }

    @Test
    fun given_runningRest_when_itEnds_then_alertPostedAndServiceStops() {
        val service = start(RestAlert(now() + 60_000L, "Rest done", "Next: Squat"))

        shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofSeconds(61))

        val alert = assertNotNull(shadowOf(manager).getNotification(RestNotifications.ID_ALERT))
        assertEquals("Next: Squat", alert.extras.getString("android.text"))
        assertTrue(shadowOf(service).isStoppedBySelf)
    }

    @Test
    fun given_restAlreadyOver_when_started_then_alertsAtOnce() {
        val service = start(RestAlert(now() - 1_000L, "Rest done", "Next: Squat"))

        assertNotNull(shadowOf(manager).getNotification(RestNotifications.ID_ALERT))
        assertTrue(shadowOf(service).isStoppedBySelf)
    }

    @Test
    fun given_longRest_when_shortServiceTimesOut_then_backupAlarmSetAndServiceStops() {
        val endsAt = now() + 300_000L
        val service = start(RestAlert(endsAt, "Rest done", "Next: Squat"))

        service.onTimeout(1)

        assertEquals(endsAt, alarms.peekNextScheduledAlarm()?.triggerAtMs)
        assertTrue(shadowOf(service).isStoppedBySelf)
        assertNull(shadowOf(manager).getNotification(RestNotifications.ID_ALERT))
    }

    @Test
    fun given_startWithoutAlert_when_started_then_stopsWithoutAlerting() {
        val controller = Robolectric.buildService(RestTimerService::class.java).create()

        controller.startCommand(0, 1)

        assertTrue(shadowOf(controller.get()).isStoppedBySelf)
        assertNull(shadowOf(manager).getNotification(RestNotifications.ID_ALERT))
    }

    private fun start(alert: RestAlert): RestTimerService =
        Robolectric.buildService(RestTimerService::class.java, RestTimerService.startIntent(app, alert))
            .create()
            .startCommand(0, 1)
            .get()

    private fun now() = System.currentTimeMillis() // wall clock (end time); the Handler delay runs on the fake looper
}
