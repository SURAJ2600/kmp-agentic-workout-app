// WeekStart from the default Locale's week rules (java.time, available from API 26).
package app.yeahbuddy.platform

import kotlinx.datetime.DayOfWeek
import java.time.temporal.WeekFields
import java.util.Locale

internal object AndroidWeekStart : WeekStart {
    override fun firstDayOfWeek(): DayOfWeek = DayOfWeek(WeekFields.of(Locale.getDefault()).firstDayOfWeek.value)
}
