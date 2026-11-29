// The privacy texts that carry a value (a date, a store, a name) read exactly as docs/plans/M17-interfaces.md §4.
package app.yeahbuddy.privacy

import kotlinx.datetime.TimeZone
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Instant

class PrivacyTextTest {

    private val berlin = TimeZone.of("Europe/Berlin")

    @Test
    fun given_downloadUntil_when_shown_then_dayAndShortMonthInTheUsersZone() {
        // 23:30 UTC on 3 Dec is already 4 Dec in Berlin.
        val until = Instant.parse("2026-12-03T23:30:00Z")

        assertEquals("Ready until 4 Dec", PrivacyText.exportReadyUntil(until, berlin))
        assertEquals("Ready until 3 Dec", PrivacyText.exportReadyUntil(until, TimeZone.UTC))
    }

    @Test
    fun given_dueAt_when_shown_then_theNoticeHasDayMonthAndYear() {
        // The last day of the year in UTC is already the next year in Berlin.
        val due = Instant.parse("2026-12-31T23:30:00Z")

        assertEquals(
            "This account is being deleted. It'll be gone by 1 Jan 2027.",
            PrivacyText.deletingNotice(due, berlin),
        )
        assertEquals(
            "This account is being deleted. It'll be gone by 31 Dec 2026.",
            PrivacyText.deletingNotice(due, TimeZone.UTC),
        )
    }

    @Test
    fun given_platform_when_deleteSubtitleShown_then_itNamesThatStore() {
        assertEquals(
            "Removes workouts, chats and memories within 30 days. Cancel your subscription in the App Store first.",
            PrivacyText.deleteSubtitle(ios = true),
        )
        assertEquals(
            "Removes workouts, chats and memories within 30 days. Cancel your subscription in Google Play first.",
            PrivacyText.deleteSubtitle(ios = false),
        )
    }

    @Test
    fun given_platform_when_adTrackingSubtitleShown_then_iosPointsToSettings() {
        assertEquals("Managed in iOS Settings", PrivacyText.adTrackingSubtitle(ios = true))
        assertEquals("Measures our ads. Never sold.", PrivacyText.adTrackingSubtitle(ios = false))
    }

    @Test
    fun given_companionName_when_resetTitleShown_then_itAsksByName() {
        assertEquals("Reset Rex?", PrivacyText.resetTitle(" Rex "))
    }
}
