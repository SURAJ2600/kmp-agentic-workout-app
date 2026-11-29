// Token → Material 3 role mapping. Guards decision 3 (the owner, 2026-11-17): orange is `primary`, but nothing that
// M3 draws as text or as a raised-surface tint may be orange.
package app.yeahbuddy.android.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.sp
import app.yeahbuddy.android.ui.theme.generated.YbTokens
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals

class ThemeMappingTest {

    private val dark = ybColorScheme(YbTokens.darkColors, darkTheme = true)
    private val light = ybColorScheme(YbTokens.lightColors, darkTheme = false)

    @Test
    fun given_darkTokens_when_mapped_then_primaryIsOlympicOrange() {
        assertEquals(Color(0xFFFF8A2A), dark.primary)
        assertEquals(YbTokens.darkColors.onAccent, dark.onPrimary)
    }

    @Test
    fun given_eitherScheme_when_mapped_then_onErrorComesFromTokens() {
        assertEquals(YbTokens.lightColors.surface, light.onError) // white on the dark light-mode red
        assertEquals(YbTokens.darkColors.background, dark.onError) // dark ground on the light dark-mode red
    }

    @Test
    fun given_eitherScheme_when_mapped_then_surfaceTintIsTransparent() {
        assertEquals(Color.Transparent, dark.surfaceTint)
        assertEquals(Color.Transparent, light.surfaceTint)
    }

    @Test
    fun given_lightTokens_when_mapped_then_accentIsNeverUsedAsText() {
        val accent = YbTokens.lightColors.accent
        val textRoles = with(light) {
            listOf(
                onSurface,
                onBackground,
                onSurfaceVariant,
                onPrimaryContainer,
                onSecondaryContainer,
                secondary,
                tertiary,
                inverseSurface,
            )
        }

        textRoles.forEach { assertNotEquals(accent, it) }
        assertEquals(YbTokens.lightColors.text, light.onSurface)
    }

    @Test
    fun given_eitherScheme_when_mapped_then_secondaryAndTertiaryAreNeutral() {
        listOf(YbTokens.darkColors to dark, YbTokens.lightColors to light).forEach { (tokens, scheme) ->
            assertEquals(tokens.textSecondary, scheme.secondary)
            assertEquals(tokens.textSecondary, scheme.tertiary)
            assertEquals(tokens.surfaceRaised, scheme.secondaryContainer) // selected nav pill: neutral, not orange
            assertEquals(tokens.text, scheme.onSecondaryContainer)
        }
    }

    @Test
    fun given_tokens_when_mapped_then_surfacesFollowThePlanTable() {
        val t = YbTokens.darkColors
        with(dark) {
            assertEquals(t.background, background)
            assertEquals(t.background, surface)
            assertEquals(t.surface, surfaceContainer)
            assertEquals(t.surface, surfaceContainerLow)
            assertEquals(t.surfaceRaised, surfaceContainerHigh)
            assertEquals(t.surfaceRaised, surfaceContainerHighest)
            assertEquals(t.outlineStrong, outline)
            assertEquals(t.outline, outlineVariant)
            assertEquals(t.scrim, scrim)
        }
    }

    @Test
    fun given_eachScheme_when_mapped_then_onErrorIsReadable() {
        assertEquals(YbTokens.darkColors.background, dark.onError)
        assertEquals(Color.White, light.onError)
    }

    @Test
    fun given_typeTokens_when_mapped_then_archivoForDisplayAndPlatformFontForUi() {
        assertEquals(34.sp, YbTypography.headlineLarge.fontSize)
        assertNotEquals(FontFamily.Default, YbTypography.headlineLarge.fontFamily)
        assertEquals(FontFamily.Default, YbTypography.bodyLarge.fontFamily)
        assertEquals("tnum", YbTypography.displayLarge.fontFeatureSettings) // numerals don't jump
    }
}
