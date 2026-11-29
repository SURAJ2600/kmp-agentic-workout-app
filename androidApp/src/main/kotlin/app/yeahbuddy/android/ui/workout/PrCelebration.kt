// The personal-record moment — the one place orange celebrates (s-summary's note): an orange medal, "PR" in
// accentInk on a 12% accent card, and a short haptic. It pops in with a small scale; when the system's "Remove
// animations" is on (animator duration scale 0) it just appears, the haptic stays. The live one shows at the top
// of the session for a few seconds after the set is ticked; the summary reuses PrCard for the day's records.
package app.yeahbuddy.android.ui.workout

import android.animation.ValueAnimator
import android.content.res.Configuration
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.tooling.preview.PreviewLightDark
import app.yeahbuddy.android.R
import app.yeahbuddy.android.ui.theme.LocalSpacing
import app.yeahbuddy.android.ui.theme.Sizes
import app.yeahbuddy.android.ui.theme.YbColors
import app.yeahbuddy.android.ui.theme.YeahBuddyTheme
import app.yeahbuddy.android.ui.theme.generated.YbTokens
import app.yeahbuddy.testing.TestIds
import app.yeahbuddy.workout.ActiveWorkoutEvent

/** The card's tint: accent at 12% over the surface (design `color-mix(accent 12%, surface)`). */
private const val PR_TINT = 0.12f

/** Where the pop-in starts (a small scale-up, not a bounce). */
private const val POP_FROM = 0.85f

/** One PR as both the live celebration and the summary show it. */
data class PrCardUi(val label: String, val value: String, val detail: String)

/** The live celebration for [pr]: haptic once per set, pop-in unless animations are off. */
@Composable
fun PrCelebration(
    pr: ActiveWorkoutEvent.PrAchieved,
    modifier: Modifier = Modifier,
    animate: Boolean = rememberAnimationsEnabled(),
) {
    val haptics = LocalHapticFeedback.current
    val scale = remember(pr.setId) { Animatable(if (animate) POP_FROM else 1f) }
    LaunchedEffect(pr.setId) {
        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
        if (animate) scale.animateTo(1f, tween(YbTokens.Motion.base, easing = YbTokens.Motion.easeOut))
    }
    PrCard(
        PrCardUi(pr.label, pr.value, pr.exerciseName),
        modifier
            .graphicsLayer {
                scaleX = scale.value
                scaleY = scale.value
            }
            .testTag(TestIds.PR_CELEBRATION),
    )
}

/** Medal · PR · label, the value in numerals, then the exercise (and "previous best …" on the summary). */
@Composable
fun PrCard(pr: PrCardUi, modifier: Modifier = Modifier) {
    val spacing = LocalSpacing.current
    val badge = stringResource(R.string.pr_badge)
    val spoken = stringResource(R.string.pr_spoken, pr.detail, pr.label, pr.value)
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .clearAndSetSemantics {
                contentDescription = spoken
                liveRegion = LiveRegionMode.Polite
            },
        shape = RoundedCornerShape(YbTokens.Radius.md),
        color = YbColors.accent.copy(alpha = PR_TINT).compositeOver(YbColors.surface),
    ) {
        Column(Modifier.padding(spacing.lg), verticalArrangement = Arrangement.spacedBy(spacing.sm)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(spacing.sm),
            ) {
                Icon(
                    painterResource(R.drawable.ic_military_tech),
                    contentDescription = null,
                    tint = YbColors.accent,
                    modifier = Modifier.size(Sizes.icon),
                )
                Text(badge, style = numeralAt(MaterialTheme.typography.titleMedium), color = YbColors.accentInk)
                Text(
                    pr.label,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }
            Text(pr.value, style = MaterialTheme.typography.displayMedium, color = MaterialTheme.colorScheme.onSurface)
            Text(
                pr.detail,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** False when the user turned on "Remove animations" (animator duration scale 0): celebrations then just appear. */
@Composable
fun rememberAnimationsEnabled(): Boolean = remember { ValueAnimator.areAnimatorsEnabled() }

@PreviewLightDark
@Preview(name = "Font 2.0", fontScale = 2f, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun PrCelebrationPreview() = YeahBuddyTheme {
    PrCelebration(WorkoutPreviewData.pr, animate = false)
}
