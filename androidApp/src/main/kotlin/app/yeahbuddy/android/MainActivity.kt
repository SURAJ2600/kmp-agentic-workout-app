// The only Activity. It just hosts Compose: the theme and the root (welcome pages, onboarding, or the 4-tab app).
// The theme follows Profile › Appearance (shared AppearanceStore): System, or always Dark / Light. The status and
// navigation bar icons are set again whenever that answer changes, so they stay readable on the chosen background.
// M05: a tap on the rest notification arrives here (onCreate on a cold start, onNewIntent when running) and asks
// the open workout to show its session (OpenSessionRequests).
package app.yeahbuddy.android

import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.yeahbuddy.android.ui.root.RootRoute
import app.yeahbuddy.android.ui.theme.YeahBuddyTheme
import app.yeahbuddy.android.ui.theme.isDark
import app.yeahbuddy.android.workout.OpenSessionRequests
import app.yeahbuddy.settings.AppearanceStore
import org.koin.android.ext.android.inject

class MainActivity : ComponentActivity() {
    private val appearanceStore: AppearanceStore by inject()
    private val openSession: OpenSessionRequests by inject()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) openSession.handle(intent)
        enableEdgeToEdge()
        setContent {
            val appearance by appearanceStore.appearance.collectAsStateWithLifecycle()
            val dark = appearance.isDark(isSystemInDarkTheme())
            DisposableEffect(dark) {
                enableEdgeToEdge(
                    statusBarStyle = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT) { dark },
                    navigationBarStyle = SystemBarStyle.auto(LIGHT_NAV_SCRIM, DARK_NAV_SCRIM) { dark },
                )
                onDispose {}
            }
            YeahBuddyTheme(darkTheme = dark) {
                RootRoute()
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        openSession.handle(intent)
    }

    private companion object {
        // enableEdgeToEdge()'s own scrims for 3-button navigation (androidx.activity defaults).
        val LIGHT_NAV_SCRIM = Color.argb(0xe6, 0xFF, 0xFF, 0xFF)
        val DARK_NAV_SCRIM = Color.argb(0x80, 0x1b, 0x1b, 0x1b)
    }
}
