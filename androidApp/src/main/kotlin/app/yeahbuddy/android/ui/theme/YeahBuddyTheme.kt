// The app theme. Follows the system dark/light setting unless the user picked Dark or Light in Profile › Account ›
// Appearance (MainActivity passes [isDark]'s answer); every value comes from the generated YbTokens
// (docs/design/tokens.json), never hand-copied hex codes.
//
// Material 3 components read colour "roles" (primary, surface, onSurface, …). ybColorScheme maps our tokens onto
// those roles, with guards so the orange accent only shows on Start/Complete (decision 3, the owner 2026-11-17):
// surfaceTint is transparent (no orange wash on raised surfaces), secondary/tertiary are neutral, text buttons use
// YbTextButton (onSurface), and accent-as-text uses YbColors.accentInk.
package app.yeahbuddy.android.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import app.yeahbuddy.android.ui.theme.generated.YbColorScheme
import app.yeahbuddy.android.ui.theme.generated.YbTokens
import app.yeahbuddy.settings.Appearance

/** Our full colour set (split hues, accentInk, warning, …), including the ones M3 has no role for. */
val LocalYbColors = staticCompositionLocalOf { YbTokens.darkColors }

/** Spacing tokens, same names as tokens.json › space (`2xl` → `xl2`). */
val LocalSpacing = staticCompositionLocalOf { YbTokens.Space }

/** Size tokens (tokens.json › size): `Sizes.touchMin` 48dp, `Sizes.buttonPrimary` 56dp, … */
val Sizes = YbTokens.Size

/** The current scheme's colours: `YbColors.accentInk`, `YbColors.splitPush`, … */
val YbColors: YbColorScheme
    @Composable
    @ReadOnlyComposable
    get() = LocalYbColors.current

@Composable
fun YeahBuddyTheme(darkTheme: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    val tokens = if (darkTheme) YbTokens.darkColors else YbTokens.lightColors
    CompositionLocalProvider(LocalYbColors provides tokens, LocalSpacing provides YbTokens.Space) {
        MaterialTheme(colorScheme = ybColorScheme(tokens, darkTheme), typography = YbTypography, content = content)
    }
}

/** Profile › Appearance: System follows [systemDark]; Dark and Light ignore it. */
fun Appearance.isDark(systemDark: Boolean): Boolean = when (this) {
    Appearance.SYSTEM -> systemDark
    Appearance.DARK -> true
    Appearance.LIGHT -> false
}

/** Token → M3 role table from docs/plans/M01-foundation.md (step 9). Same mapping for both schemes. */
internal fun ybColorScheme(t: YbColorScheme, darkTheme: Boolean): ColorScheme {
    val base = if (darkTheme) darkColorScheme() else lightColorScheme()
    return base.copy(
        background = t.background,
        onBackground = t.text,
        surface = t.background,
        onSurface = t.text,
        surfaceContainerLowest = t.background,
        surfaceContainerLow = t.surface,
        surfaceContainer = t.surface,
        surfaceContainerHigh = t.surfaceRaised,
        surfaceContainerHighest = t.surfaceRaised,
        surfaceVariant = t.surfaceRaised,
        onSurfaceVariant = t.textSecondary,
        outline = t.outlineStrong,
        outlineVariant = t.outline,
        primary = t.accent,
        onPrimary = t.onAccent,
        primaryContainer = t.surfaceRaised,
        onPrimaryContainer = t.text,
        secondary = t.textSecondary,
        onSecondary = t.background,
        secondaryContainer = t.surfaceRaised, // the selected navigation pill
        onSecondaryContainer = t.text,
        tertiary = t.textSecondary,
        onTertiary = t.background,
        tertiaryContainer = t.surfaceRaised,
        onTertiaryContainer = t.text,
        error = t.error,
        // Light error red is dark enough for white text (the light surface); dark error is light, so it takes the
        // dark ground.
        onError = if (darkTheme) t.background else t.surface,
        scrim = t.scrim,
        inverseSurface = t.text,
        inverseOnSurface = t.background,
        inversePrimary = t.accentInk,
        surfaceTint = Color.Transparent,
    )
}
