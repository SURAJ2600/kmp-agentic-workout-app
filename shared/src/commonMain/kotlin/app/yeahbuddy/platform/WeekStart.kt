// M07: the first day of the week in the phone's locale (Monday in Germany, Sunday in the US), for the training
// streak (a streak week is a calendar week). A function, because the user can change the locale while the app runs.
// Each platform module binds one (Android/JVM: java.time WeekFields, iOS: NSCalendar.firstWeekday).
package app.yeahbuddy.platform

import kotlinx.datetime.DayOfWeek

fun interface WeekStart {
    fun firstDayOfWeek(): DayOfWeek
}

private const val DAYS_PER_WEEK = 7
private const val SUNDAY_TO_ISO_SHIFT = 5

/** A Foundation/Gregorian weekday number (1 = Sunday … 7 = Saturday) as a [DayOfWeek]. */
internal fun dayOfWeekFromCalendarWeekday(weekday: Int): DayOfWeek {
    require(weekday in 1..DAYS_PER_WEEK) { "weekday must be 1..7, was $weekday" }
    return DayOfWeek((weekday + SUNDAY_TO_ISO_SHIFT) % DAYS_PER_WEEK + 1)
}
