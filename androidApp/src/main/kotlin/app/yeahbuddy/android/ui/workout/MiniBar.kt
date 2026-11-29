// The 64dp mini bar (`.minibar`, s-rest-timer right frame): what the session collapses into, above the tab bar on
// every tab. Split roundel, "Rest 0:48" / "Pull day 24:18" in numerals, what's next, Skip (only while resting) and
// expand; a 3dp bar in the split's hue shows the rest left. Tapping anywhere on it opens the session again.
package app.yeahbuddy.android.ui.workout

import android.content.res.Configuration
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.tooling.preview.PreviewLightDark
import app.yeahbuddy.android.R
import app.yeahbuddy.android.ui.theme.LocalSpacing
import app.yeahbuddy.android.ui.theme.Sizes
import app.yeahbuddy.android.ui.theme.YbColors
import app.yeahbuddy.android.ui.theme.YeahBuddyTheme
import app.yeahbuddy.android.ui.theme.generated.YbTokens
import app.yeahbuddy.testing.TestIds
import app.yeahbuddy.workout.ActiveSession

private val ProgressHeight = YbTokens.Border.strong + YbTokens.Border.hairline // 3dp

@Composable
fun MiniBar(session: ActiveSession, onExpand: () -> Unit, onSkipRest: () -> Unit, modifier: Modifier = Modifier) {
    val spacing = LocalSpacing.current
    val hue = splitAccent(session.split)
    val rest = session.rest
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .padding(start = spacing.sm, end = spacing.sm, bottom = spacing.sm)
            .heightIn(min = Sizes.miniBar)
            .testTag(TestIds.MINI_BAR),
        shape = RoundedCornerShape(YbTokens.Radius.md),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        shadowElevation = YbTokens.Space.sm,
    ) {
        Box {
            MiniBarRow(session, onExpand, onSkipRest)
            if (rest != null && rest.totalSeconds > 0) {
                val left = rest.remainingSeconds.toFloat() / rest.totalSeconds
                Box(
                    Modifier
                        .align(Alignment.BottomStart)
                        .fillMaxWidth(left.coerceIn(0f, 1f))
                        .height(ProgressHeight)
                        .background(hue),
                )
            }
        }
    }
}

/** Roundel, the two lines of text, Skip (while resting) and expand. The whole row opens the session. */
@Composable
private fun MiniBarRow(session: ActiveSession, onExpand: () -> Unit, onSkipRest: () -> Unit) {
    val spacing = LocalSpacing.current
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = Sizes.miniBar)
            .clickable(onClickLabel = stringResource(R.string.mini_bar_open), onClick = onExpand)
            .padding(start = spacing.md, end = spacing.sm),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(spacing.md),
    ) {
        SplitRoundel(session.split, Sizes.pictogram)
        Column(Modifier.weight(1f)) {
            Text(
                session.miniBar.title,
                style = numeralAt(MaterialTheme.typography.titleLarge),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                session.miniBar.subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = YbColors.textTertiary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (session.rest != null) {
            IconButton(
                onClick = onSkipRest,
                modifier = Modifier.size(Sizes.touchMin).testTag(TestIds.MINI_BAR_SKIP),
            ) {
                Icon(painterResource(R.drawable.ic_skip_next), stringResource(R.string.rest_skip))
            }
        }
        IconButton(
            onClick = onExpand,
            modifier = Modifier.size(Sizes.touchMin).testTag(TestIds.MINI_BAR_EXPAND),
        ) {
            Icon(painterResource(R.drawable.ic_expand_less), stringResource(R.string.mini_bar_open))
        }
    }
}

@PreviewLightDark
@Preview(name = "Font 2.0", fontScale = 2f, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun MiniBarRestPreview() = YeahBuddyTheme {
    MiniBar(WorkoutPreviewData.resting, onExpand = {}, onSkipRest = {})
}

@Preview(name = "Not resting", uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun MiniBarPreview() = YeahBuddyTheme { MiniBar(WorkoutPreviewData.session, onExpand = {}, onSkipRest = {}) }
