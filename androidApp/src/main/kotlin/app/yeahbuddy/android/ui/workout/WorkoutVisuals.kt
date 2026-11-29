// Small pieces the workout screens share: the split roundel (pictogram on a 16% tint of the split's hue), the split's
// course colour, and the condensed numeral style at a given role's size (the design's `.num`).
package app.yeahbuddy.android.ui.workout

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Dp
import app.yeahbuddy.android.ui.exercises.SplitPictogram
import app.yeahbuddy.android.ui.exercises.splitColor
import app.yeahbuddy.android.ui.theme.generated.YbTokens

/** The pictogram takes 76% of the circle, as in the design's `.roundel svg`. */
private const val PICTOGRAM_SHARE = 0.76f

/** The split's hue (course dots, bands, mini bar progress); the text colour for a workout without a split. */
@Composable
internal fun splitAccent(split: String?): Color = splitColor(split) ?: MaterialTheme.colorScheme.onSurface

/** A circle tinted with the split's hue holding its pictogram (`.roundel`); a plain raised circle without a split. */
@Composable
internal fun SplitRoundel(split: String?, size: Dp, modifier: Modifier = Modifier) {
    val tint = splitColor(split)?.copy(alpha = YbTokens.Color.Split.tintAlpha)
        ?: MaterialTheme.colorScheme.surfaceContainerHigh
    Box(modifier.size(size).clip(CircleShape).background(tint), contentAlignment = Alignment.Center) {
        SplitPictogram(split, size * PICTOGRAM_SHARE)
    }
}

/** Condensed tabular numerals (numeralL's face) at [role]'s size: "24:18" in the top bar, "4 × 8" in a list. */
@Composable
@ReadOnlyComposable
internal fun numeralAt(role: TextStyle): TextStyle =
    MaterialTheme.typography.displayMedium.copy(fontSize = role.fontSize, lineHeight = role.lineHeight)
