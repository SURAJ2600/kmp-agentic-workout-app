// WeekStart on the JVM (tests only): the default Locale's week rules, like Android.
package app.yeahbuddy.platform

import kotlinx.datetime.DayOfWeek
import java.time.temporal.WeekFields
import java.util.Locale

internal object JvmWeekStart : WeekStart {
    override fun firstDayOfWeek(): DayOfWeek = DayOfWeek(WeekFields.of(Locale.getDefault()).firstDayOfWeek.value)
}
