package app.yeahbuddy.settings

import com.russhwolf.settings.MapSettings
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull

class AppearanceStoreTest {

    private val settings = AppSettings(MapSettings())

    @Test
    fun given_freshInstall_when_read_then_followsTheSystem() {
        assertEquals(Appearance.SYSTEM, AppearanceStore(settings).appearance.value)
    }

    @Test
    fun given_darkChosen_when_signedOutAndReopened_then_stillDark_butTheOnboardingFlagIsGone() {
        AppearanceStore(settings).setAppearance(Appearance.DARK)
        settings.onboardingPending = true

        settings.clearUserScoped()

        assertEquals(Appearance.DARK, AppearanceStore(settings).appearance.value)
        assertFalse(settings.onboardingPending)
    }

    @Test
    fun given_lightThenSystem_when_stored_then_systemRemovesTheValue() {
        val store = AppearanceStore(settings)
        store.setAppearance(Appearance.LIGHT)
        assertEquals("light", settings.appearance)

        store.setAppearance(Appearance.SYSTEM)

        assertNull(settings.appearance)
        assertEquals(Appearance.SYSTEM, store.appearance.value)
    }
}
