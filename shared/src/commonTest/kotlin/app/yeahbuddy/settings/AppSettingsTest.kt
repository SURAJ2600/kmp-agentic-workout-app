// AppSettings over MapSettings (an in-memory Settings): no SharedPreferences/NSUserDefaults needed.
package app.yeahbuddy.settings

import app.yeahbuddy.model.account.ConsentUpdateItem
import com.russhwolf.settings.MapSettings
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Duration.Companion.days

class AppSettingsTest {

    private val stored = MapSettings()
    private val settings = AppSettings(stored)

    @Test
    fun given_deletionDates_when_read_then_aComingOneStays_andAPassedOneIsRemoved() {
        val coming = (Clock.System.now() + 1.days).toEpochMilliseconds()
        settings.saveDeletionDueAt("u1", coming)
        settings.saveDeletionDueAt("u2", 1_000) // 1970: that account is long gone

        assertEquals(coming, settings.deletionDueAt("u1"))
        assertNull(settings.deletionDueAt("u2"))
        assertEquals(listOf("deletion_due_at.u1"), stored.keys.filter { it.startsWith("deletion_due_at.") })
    }

    @Test
    fun given_nothingSaved_when_cachedApiBaseUrl_then_null() {
        assertNull(settings.cachedApiBaseUrl("dev"))
    }

    @Test
    fun given_savedUrl_when_cachedApiBaseUrl_then_returnsIt() {
        settings.saveApiBaseUrl("dev", "https://api.example.test/")

        assertEquals("https://api.example.test/", settings.cachedApiBaseUrl("dev"))
    }

    @Test
    fun given_urlSavedForStaging_when_readForDev_then_null() {
        settings.saveApiBaseUrl("staging", "https://staging.example.test/")

        assertNull(settings.cachedApiBaseUrl("dev"))
    }

    @Test
    fun given_freshInstall_when_read_then_welcomeNotSeen_andFirstRunNotDone() {
        assertFalse(settings.welcomeSeen)
        assertFalse(settings.firstRunDone)
    }

    @Test
    fun given_flagsSet_when_read_then_true() {
        settings.welcomeSeen = true
        settings.firstRunDone = true

        assertTrue(settings.welcomeSeen)
        assertTrue(settings.firstRunDone)
    }

    @Test
    fun given_deviceIdsPerUser_when_read_then_eachUserHasItsOwn() {
        settings.saveDeviceId("u1", "d1")
        settings.saveDeviceId("u2", "d2")

        assertEquals("d1", settings.deviceId("u1"))
        assertEquals("d2", settings.deviceId("u2"))
        assertNull(settings.deviceId("u3"))
    }

    @Test
    fun given_userAndInstallValues_when_clearUserScoped_then_onlyUserValuesGo() {
        settings.welcomeSeen = true
        settings.firstRunDone = true
        settings.saveDeviceId("u1", "d1")
        settings.needsFreshToken = true
        settings.savePendingConsents("u1", listOf(ConsentUpdateItem("terms", granted = true, policyVersion = "t-1")))
        settings.saveApiBaseUrl("dev", "https://api.example.test/")

        settings.clearUserScoped()

        assertFalse(settings.welcomeSeen)
        assertNull(settings.deviceId("u1"))
        assertFalse(settings.needsFreshToken)
        assertEquals(emptyList(), settings.pendingConsents("u1"))
        assertTrue(settings.firstRunDone)
        assertEquals("https://api.example.test/", settings.cachedApiBaseUrl("dev"))
    }

    @Test
    fun given_pendingConsents_when_savedPerUser_then_readBack_emptyRemoves_andJunkReadsAsEmpty() {
        val raw = MapSettings()
        val settings = AppSettings(raw)
        val items = listOf(ConsentUpdateItem("terms", granted = true, policyVersion = "t-1"))

        settings.savePendingConsents("u1", items)
        assertEquals(items, settings.pendingConsents("u1"))
        assertEquals(emptyList(), settings.pendingConsents("u2"))

        settings.savePendingConsents("u1", emptyList())
        assertEquals(emptySet(), raw.keys)

        raw.putString("pending_consents.u1", "not json")
        assertEquals(emptyList(), settings.pendingConsents("u1"))
    }
}
