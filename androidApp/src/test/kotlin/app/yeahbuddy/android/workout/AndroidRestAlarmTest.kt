// The Android rest alarm under Robolectric: schedule() starts the timer service with the alert in its extras and sets
// the AlarmManager backup; cancel() stops the service and drops the backup.
package app.yeahbuddy.android.workout

import android.app.AlarmManager
import android.app.Application
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

@RunWith(RobolectricTestRunner::class)
class AndroidRestAlarmTest {

    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val alarms = shadowOf(app.getSystemService(AlarmManager::class.java))
    private val endsAt = System.currentTimeMillis() + REST_MS

    @Test
    fun given_rest_when_scheduled_then_timerServiceStartsWithTheAlert() {
        AndroidRestAlarm(app).schedule(endsAt, "Rest done", "Next: Barbell row, 80 kg × 8")

        val started = shadowOf(app).nextStartedService
        assertEquals(RestTimerService::class.java.name, started.component?.className)
        assertEquals(RestTimerService.ACTION_START, started.action)
        assertEquals(RestAlert(endsAt, "Rest done", "Next: Barbell row, 80 kg × 8"), RestAlert.from(started))
    }

    @Test
    fun given_longRest_when_scheduled_then_backupAlarmSetForTheEnd() {
        val fiveMinutes = System.currentTimeMillis() + 300_000L

        AndroidRestAlarm(app).schedule(fiveMinutes, "Rest done", "Next: Squat, 100 kg × 5")

        val alarm = assertNotNull(alarms.peekNextScheduledAlarm())
        assertEquals(AlarmManager.RTC_WAKEUP, alarm.type)
        assertEquals(fiveMinutes, alarm.triggerAtMs)
        assertEquals(true, alarm.isAllowWhileIdle)
    }

    @Test
    fun given_restMoved_when_scheduledAgain_then_stillOneBackupAlarm() {
        val alarm = AndroidRestAlarm(app)

        alarm.schedule(endsAt, "Rest done", "Next")
        alarm.schedule(endsAt + 15_000L, "Rest done", "Next")

        assertEquals(1, alarms.scheduledAlarms.size)
        assertEquals(endsAt + 15_000L, alarms.peekNextScheduledAlarm()?.triggerAtMs)
    }

    @Test
    fun given_scheduled_when_cancelled_then_serviceStoppedAndNoBackupAlarm() {
        val alarm = AndroidRestAlarm(app)
        alarm.schedule(endsAt, "Rest done", "Next")

        alarm.cancel()

        val stopped: Intent = shadowOf(app).nextStoppedService
        assertEquals(RestTimerService::class.java.name, stopped.component?.className)
        assertNull(alarms.peekNextScheduledAlarm())
    }

    private companion object {
        const val REST_MS = 90_000L
    }
}
