// An inline message box (design `.banner`): an icon, an optional bold lead and the text.
// INFO sits on surfaceRaised; ERROR and WARNING tint the surface with their colour at 14% and colour the icon.
package app.yeahbuddy.android.ui.components

import android.content.res.Configuration
import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.tooling.preview.PreviewLightDark
import app.yeahbuddy.android.R
import app.yeahbuddy.android.ui.theme.LocalSpacing
import app.yeahbuddy.android.ui.theme.Sizes
import app.yeahbuddy.android.ui.theme.YbColors
import app.yeahbuddy.android.ui.theme.YeahBuddyTheme
import app.yeahbuddy.android.ui.theme.generated.YbTokens

/** TalkBack announces the banner when it appears (polite live region). */
@Composable
fun YbBanner(
    text: String,
    modifier: Modifier = Modifier,
    lead: String? = null,
    tone: YbBannerTone = YbBannerTone.INFO,
    @DrawableRes icon: Int = R.drawable.ic_info,
) {
    val spacing = LocalSpacing.current
    val (background, iconTint) = toneColors(tone)
    Row(
        modifier = modifier
            .fillMaxWidth()
            .background(background, RoundedCornerShape(YbTokens.Radius.sm))
            .padding(horizontal = spacing.lg, vertical = spacing.md)
            .semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
        horizontalArrangement = Arrangement.spacedBy(spacing.md),
    ) {
        Icon(
            painterResource(icon),
            contentDescription = null,
            tint = iconTint,
            modifier = Modifier.size(Sizes.iconSmall),
        )
        Text(
            buildAnnotatedString {
                lead?.let {
                    withStyle(SpanStyle(fontWeight = FontWeight.SemiBold)) { append(it) }
                    append(" ")
                }
                append(text)
            },
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface,
        )
    }
}

@Composable
private fun toneColors(tone: YbBannerTone): Pair<Color, Color> = when (tone) {
    YbBannerTone.INFO -> MaterialTheme.colorScheme.surfaceContainerHigh to MaterialTheme.colorScheme.onSurface

    YbBannerTone.WARNING -> YbColors.warning.copy(alpha = TINT_ALPHA).compositeOver(YbColors.surface) to
        YbColors.warning

    YbBannerTone.ERROR -> YbColors.error.copy(alpha = TINT_ALPHA).compositeOver(YbColors.surface) to YbColors.error
}

private const val TINT_ALPHA = 0.14f

@PreviewLightDark
@Preview(name = "Font 2.0", fontScale = 2f, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun YbBannerPreview() = YeahBuddyTheme {
    YbBanner("Continue with Google to reach the same account.", lead = "You signed up with Google.")
}
