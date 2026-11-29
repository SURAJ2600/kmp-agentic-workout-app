// Profile › Appearance → dark or light: System follows the phone, Dark and Light ignore it.
package app.yeahbuddy.android.ui.theme

import app.yeahbuddy.settings.Appearance
import kotlin.test.Test
import kotlin.test.assertEquals

class AppearanceTest {

    @Test
    fun given_eachAppearance_when_systemIsDarkOrLight_then_darkOnlyWhenChosenOrFollowed() {
        assertEquals(true, Appearance.SYSTEM.isDark(systemDark = true))
        assertEquals(false, Appearance.SYSTEM.isDark(systemDark = false))
        assertEquals(true, Appearance.DARK.isDark(systemDark = false))
        assertEquals(false, Appearance.LIGHT.isDark(systemDark = true))
    }
}
