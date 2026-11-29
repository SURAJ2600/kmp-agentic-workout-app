// The "Until …" caption of a short-lived memory (Q25): the weekday while it ends within 6 days ("Until Fri"), the
// date from 7 days on ("Until 12 Dec"), counted in calendar days in the user's zone.
package app.yeahbuddy.memory

import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Instant

class MemoryDatesTest {
    private val today = LocalDate(2026, 11, 24) // a Tuesday

    @Test
    fun given_anEnd_when_captioned_then_weekdayUpTo6DaysAway_elseTheDate() {
        val cases = listOf(
            "2026-11-24T20:00:00Z" to "Until Tue", // today
            "2026-11-25T08:00:00Z" to "Until Wed", // tomorrow
            "2026-11-30T23:59:00Z" to "Until Mon", // 6 days: still the weekday
            "2026-12-01T00:00:00Z" to "Until 1 Dec", // 7 days: the date
            "2026-12-12T10:00:00Z" to "Until 12 Dec",
            "2027-01-03T10:00:00Z" to "Until 3 Jan",
        )
        cases.forEach { (end, expected) ->
            assertEquals(expected, MemoryDates.until(Instant.parse(end), today, TimeZone.UTC), end)
        }
    }

    @Test
    fun given_aZoneAheadOfUtc_when_captioned_then_daysCountInThatZone() {
        // 23:30 UTC on Mon 30 Nov is already Tue 1 Dec in Berlin: 7 days away there.
        val berlin = TimeZone.of("Europe/Berlin")
        assertEquals("Until 1 Dec", MemoryDates.until(Instant.parse("2026-11-30T23:30:00Z"), today, berlin))
        assertEquals("Until Mon", MemoryDates.until(Instant.parse("2026-11-30T23:30:00Z"), today, TimeZone.UTC))
    }
}
