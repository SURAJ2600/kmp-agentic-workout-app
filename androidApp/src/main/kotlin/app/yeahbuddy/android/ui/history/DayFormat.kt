// Dates on Today and in History, formatted on the phone in its language (the shared stores hand over plain
// CalendarDay values and epoch millis; the contract keeps date wording on each platform, like SummaryScreen does).
package app.yeahbuddy.android.ui.history

import app.yeahbuddy.history.CalendarDay
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale

/** "Monday 16 November" (Today's date line). */
internal fun longDate(day: CalendarDay): String = pattern("EEEE d MMMM").format(day.toLocalDate())

/** "Sat 14 Nov" (a history row). */
internal fun shortDate(day: CalendarDay): String = pattern("EEE d MMM").format(day.toLocalDate())

/** "Tue" (a strip cell). */
internal fun shortWeekday(day: CalendarDay): String =
    DayOfWeek.of(day.isoDayOfWeek).getDisplayName(TextStyle.SHORT, Locale.getDefault())

/** "Tuesday" (a strip cell for TalkBack). */
internal fun longWeekday(day: CalendarDay): String =
    DayOfWeek.of(day.isoDayOfWeek).getDisplayName(TextStyle.FULL, Locale.getDefault())

/** "November 2026" (a month header in History). */
internal fun monthLabel(year: Int, month: Int): String = pattern("LLLL yyyy").format(YearMonth.of(year, month))

/** "Tue 10 Nov · 07:12" in the phone's zone (History detail). */
internal fun dateAndTime(epochMs: Long): String =
    pattern("EEE d MMM · HH:mm").format(Instant.ofEpochMilli(epochMs).atZone(ZoneId.systemDefault()))

private fun CalendarDay.toLocalDate(): LocalDate = LocalDate.of(year, month, day)

private fun pattern(pattern: String): DateTimeFormatter = DateTimeFormatter.ofPattern(pattern, Locale.getDefault())
