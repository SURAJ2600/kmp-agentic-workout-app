// WeekStart from the user's current calendar (Settings > General > Language & Region > First Day of Week).
package app.yeahbuddy.platform

import kotlinx.datetime.DayOfWeek
import platform.Foundation.NSCalendar

internal object IosWeekStart : WeekStart {
    // currentCalendar (not autoupdatingCurrentCalendar) is read fresh on every call, so a change is picked up.
    override fun firstDayOfWeek(): DayOfWeek =
        dayOfWeekFromCalendarWeekday(NSCalendar.currentCalendar.firstWeekday.toInt())
}
