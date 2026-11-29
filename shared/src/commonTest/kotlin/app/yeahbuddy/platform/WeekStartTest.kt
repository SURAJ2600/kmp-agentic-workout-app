// Unit tests for the iOS weekday mapping (NSCalendar.firstWeekday: 1 = Sunday … 7 = Saturday) used by IosWeekStart.
package app.yeahbuddy.platform

import kotlinx.datetime.DayOfWeek
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class WeekStartTest {

    @Test
    fun given_foundationWeekdays_when_mapped_then_sundayIsOne_saturdayIsSeven() {
        val mapped = (1..7).map(::dayOfWeekFromCalendarWeekday)

        assertEquals(
            listOf(
                DayOfWeek.SUNDAY,
                DayOfWeek.MONDAY,
                DayOfWeek.TUESDAY,
                DayOfWeek.WEDNESDAY,
                DayOfWeek.THURSDAY,
                DayOfWeek.FRIDAY,
                DayOfWeek.SATURDAY,
            ),
            mapped,
        )
    }

    @Test
    fun given_outOfRangeWeekday_when_mapped_then_fails() {
        assertFailsWith<IllegalArgumentException> { dayOfWeekFromCalendarWeekday(0) }
        assertFailsWith<IllegalArgumentException> { dayOfWeekFromCalendarWeekday(8) }
    }
}
