// Text styles from tokens.json › type. Archivo (bundled, OFL) for titles and numerals; the platform font
// (Roboto) for body, labels and controls, so they match the system and scale with the user's font size.
package app.yeahbuddy.android.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.em
import app.yeahbuddy.android.R
import app.yeahbuddy.android.ui.theme.generated.TypeToken
import app.yeahbuddy.android.ui.theme.generated.YbTokens

/** Archivo's normal width; tokens below it (75) use the condensed cut. */
private const val NORMAL_WIDTH = 100

private val Archivo = FontFamily(
    Font(R.font.archivo_semibold, FontWeight.SemiBold),
    Font(R.font.archivo_bold, FontWeight.Bold),
)

private val ArchivoCondensed = FontFamily(Font(R.font.archivo_condensed_bold, FontWeight.Bold))

private fun TypeToken.toTextStyle() = TextStyle(
    fontFamily = when {
        width == null -> FontFamily.Default
        width < NORMAL_WIDTH -> ArchivoCondensed
        else -> Archivo
    },
    fontWeight = FontWeight(weight),
    fontSize = size,
    lineHeight = lineHeight,
    letterSpacing = letterSpacingEm.em,
    fontFeatureSettings = if (tabularNumerals) "tnum" else null,
)

/** M3 type roles filled from our tokens (numerals → display, screen titles → headline, …). */
val YbTypography = with(YbTokens.Type) {
    Typography(
        displayLarge = numeralXL.toTextStyle(),
        displayMedium = numeralL.toTextStyle(),
        displaySmall = headlineL.toTextStyle(),
        headlineLarge = headlineL.toTextStyle(),
        headlineMedium = headlineM.toTextStyle(),
        headlineSmall = titleL.toTextStyle(),
        titleLarge = titleL.toTextStyle(),
        titleMedium = titleM.toTextStyle(),
        titleSmall = labelL.toTextStyle(),
        bodyLarge = bodyL.toTextStyle(),
        bodyMedium = bodyM.toTextStyle(),
        bodySmall = caption.toTextStyle(),
        labelLarge = labelL.toTextStyle(),
        labelMedium = labelM.toTextStyle(),
        labelSmall = caption.toTextStyle(),
    )
}
