// Profile › Appearance: follow the system (default), or always dark / always light. Install-level (kept on sign-out,
// like Android's per-app theme). One instance for the whole app: Android's MainActivity/YeahBuddyTheme and iOS's
// window style follow [appearance]; the Profile screen changes it.
package app.yeahbuddy.settings

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class Appearance(val key: String) {
    SYSTEM("system"),
    DARK("dark"),
    LIGHT("light"),
}

class AppearanceStore(private val settings: AppSettings) {
    private val _appearance =
        MutableStateFlow(Appearance.entries.firstOrNull { it.key == settings.appearance } ?: Appearance.SYSTEM)
    val appearance: StateFlow<Appearance> = _appearance.asStateFlow()

    fun setAppearance(appearance: Appearance) {
        settings.appearance = appearance.key.takeUnless { appearance == Appearance.SYSTEM }
        _appearance.value = appearance
    }
}
