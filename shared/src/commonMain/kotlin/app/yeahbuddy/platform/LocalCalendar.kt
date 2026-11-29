// M07: "now" as the Today stats see it — the instant (injected Clock), the phone's CURRENT time zone (re-read every
// time, so travel and DST changes are picked up) and the locale's first day of the week — plus a ticker that fires
// at every local midnight, so a screen left open across midnight rolls its 7-day window. No Clock.System in logic:
// tests pass a clock that follows the coroutine scheduler's virtual time.
package app.yeahbuddy.platform

import app.yeahbuddy.rules.LocalNow
import app.yeahbuddy.rules.TrainingStats
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.TimeZone
import kotlinx.datetime.plus
import kotlin.time.Clock

/** The phone's current time zone. A function: the user can travel or change it while the app runs. */
fun interface ZoneSource {
    fun zone(): TimeZone
}

/** The system's zone (kotlinx-datetime reads it on every platform). */
object SystemZone : ZoneSource {
    override fun zone(): TimeZone = TimeZone.currentSystemDefault()
}

class LocalCalendar(private val clock: Clock, private val zones: ZoneSource, private val weekStart: WeekStart) {
    fun now(): LocalNow = LocalNow(clock.now().toEpochMilliseconds(), zones.zone(), weekStart.firstDayOfWeek())

    fun zone(): TimeZone = zones.zone()

    /** Emits [now] at once, then again at every local midnight (DST-safe: the next day's start in the zone). */
    fun midnights(): Flow<LocalNow> = flow {
        while (true) {
            val now = now()
            emit(now)
            val tomorrow = TrainingStats.localDate(now.nowMs, now.tz).plus(DatePeriod(days = 1))
            delay((TrainingStats.startOfDayMs(tomorrow, now.tz) - now.nowMs).coerceAtLeast(1))
        }
    }
}
