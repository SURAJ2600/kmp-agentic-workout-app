// The rest timer (s-rest-timer): ticking a set starts a rest, and this sheet rises over the session — "Rest · set 4 of
// 4 next", the countdown big enough to read from a bench, segments in the split's hue, −15 s / +15 s / Skip rest and
// "Next: Barbell row, 80 kg × 8". Tapping the dimmed session behind it pushes the sheet aside (the rest keeps
// running in a 64dp bar above Complete set, tap it to bring the sheet back). Everything is display-ready from the
// shared RestState; the buttons go out through SessionActions (the store reschedules the alarm).
package app.yeahbuddy.android.ui.workout

import android.content.res.Configuration
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.tooling.preview.PreviewLightDark
import app.yeahbuddy.android.R
import app.yeahbuddy.android.ui.components.YbButton
import app.yeahbuddy.android.ui.components.YbButtonStyle
import app.yeahbuddy.android.ui.theme.LocalSpacing
import app.yeahbuddy.android.ui.theme.Sizes
import app.yeahbuddy.android.ui.theme.YbColors
import app.yeahbuddy.android.ui.theme.YeahBuddyTheme
import app.yeahbuddy.android.ui.theme.generated.YbTokens
import app.yeahbuddy.testing.TestIds
import app.yeahbuddy.workout.ActiveSession
import app.yeahbuddy.workout.RestState

/** The design's progress row has 18 segments (5 s each for a 90 s rest). */
private const val SEGMENTS = 18

/** The countdown is numeralXL at 1.5× on the sheet ("read from a bench, not held"). */
private const val SHEET_COUNTDOWN_SCALE = 1.5f

/** Announced once when the rest gets this close to the end (the alarm sounds at 0). */
private const val ANNOUNCE_AT_SECONDS = 10

/** True while this rest's sheet and its scrim cover the session (not pushed aside). */
internal fun SessionUi.restSheetShown(session: ActiveSession): Boolean =
    session.rest?.let { restHiddenFor != it.setId } ?: false

/** The banner inside the session, or nothing while the rest sheet covers it (BannerOverRest shows it then). */
internal fun (@Composable () -> Unit).unlessRestSheet(session: ActiveSession, ui: SessionUi): @Composable () -> Unit =
    if (ui.restSheetShown(session)) ({}) else this

/** Scrim + sheet while resting, unless the user pushed this rest's sheet aside. Lives in a Box over the session. */
@Composable
internal fun BoxScope.RestOverlay(session: ActiveSession, actions: SessionActions, ui: SessionUi) {
    val rest = session.rest ?: return
    if (!ui.restSheetShown(session)) return
    val hide = stringResource(R.string.rest_hide)
    Box(
        Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.scrim)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClickLabel = hide,
            ) { ui.restHiddenFor = rest.setId },
    )
    Surface(
        modifier = Modifier
            .align(Alignment.BottomCenter)
            .widthIn(max = YbTokens.Layout.MaxWidth.reading)
            .fillMaxWidth(),
        shape = RoundedCornerShape(topStart = YbTokens.Radius.lg, topEnd = YbTokens.Radius.lg),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
    ) {
        RestSheet(
            rest = rest,
            defaultSeconds = session.current?.restSeconds,
            hue = splitAccent(session.split),
            actions = actions,
            modifier = Modifier.windowInsetsPadding(WindowInsets.safeDrawing),
        )
    }
}

/**
 * The PR banner while the rest sheet is up: ticking a set starts the rest at once, so inside the session the banner
 * would sit dimmed under the scrim, and TalkBack skips covered nodes. Drawn after RestOverlay, at the top.
 */
@Composable
internal fun BoxScope.BannerOverRest(session: ActiveSession, ui: SessionUi, banner: @Composable () -> Unit) {
    if (!ui.restSheetShown(session)) return
    val spacing = LocalSpacing.current
    Box(
        Modifier
            .align(Alignment.TopCenter)
            .windowInsetsPadding(WindowInsets.safeDrawing)
            .widthIn(max = YbTokens.Layout.MaxWidth.reading)
            .fillMaxWidth()
            .padding(horizontal = spacing.xl, vertical = spacing.lg),
    ) { banner() }
}

/** The sheet's inside: title row, countdown, segments, the three buttons, what's next. */
@Composable
internal fun RestSheet(
    rest: RestState,
    defaultSeconds: Int?,
    hue: Color,
    actions: SessionActions,
    modifier: Modifier = Modifier,
) {
    val spacing = LocalSpacing.current
    Column(
        modifier
            .testTag(TestIds.REST_PANEL)
            .padding(start = spacing.xl, end = spacing.xl, top = spacing.md, bottom = spacing.lg),
    ) {
        Box(
            Modifier
                .align(Alignment.CenterHorizontally)
                .size(width = YbTokens.Space.xl3, height = spacing.xs)
                .background(MaterialTheme.colorScheme.outline, RoundedCornerShape(YbTokens.Radius.full)),
        )
        Row(Modifier.fillMaxWidth().padding(top = spacing.md), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(rest.title, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurface)
            defaultSeconds?.takeIf { it > 0 }?.let {
                Text(
                    stringResource(R.string.rest_default, it),
                    style = MaterialTheme.typography.bodySmall,
                    color = YbColors.textTertiary,
                )
            }
        }
        RestCountdown(
            rest,
            countdownStyle(SHEET_COUNTDOWN_SCALE),
            Modifier.fillMaxWidth().padding(top = spacing.xl, bottom = spacing.lg),
        )
        RestSegments(rest, hue)
        RestButtons(actions, Modifier.padding(top = spacing.xl2))
        rest.next?.let {
            Text(
                it,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().padding(top = spacing.lg).testTag(TestIds.REST_NEXT),
            )
        }
    }
}

/** numeralXL scaled up: 1.5× on the sheet, 3.4× across the tabletop's top half. */
@Composable
internal fun countdownStyle(scale: Float): TextStyle {
    val base = MaterialTheme.typography.displayLarge
    return base.copy(fontSize = base.fontSize * scale, lineHeight = base.lineHeight * scale)
}

/** "1:12". A hidden live region says "10 seconds of rest left" once (TalkBack; the alarm covers 0:00). */
@Composable
internal fun RestCountdown(rest: RestState, style: TextStyle, modifier: Modifier = Modifier) {
    val tenLeft = stringResource(R.string.rest_ten_left)
    Box(modifier) {
        Text(
            rest.remaining,
            style = style,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth().testTag(TestIds.REST_REMAINING),
        )
        Box(
            Modifier.semantics {
                liveRegion = LiveRegionMode.Polite
                contentDescription = if (rest.remainingSeconds <= ANNOUNCE_AT_SECONDS) tenLeft else ""
            },
        )
    }
}

/** 18 segments; the ones still to rest are in the split's hue. */
@Composable
internal fun RestSegments(rest: RestState, hue: Color, modifier: Modifier = Modifier) {
    val total = rest.totalSeconds.coerceAtLeast(1)
    val on = ((rest.remainingSeconds.toLong() * SEGMENTS + total - 1) / total).toInt().coerceIn(0, SEGMENTS)
    val description =
        pluralStringResource(R.plurals.rest_progress, rest.totalSeconds, rest.remainingSeconds, rest.totalSeconds)
    Row(
        modifier
            .fillMaxWidth()
            .semantics { contentDescription = description },
        horizontalArrangement = Arrangement.spacedBy(YbTokens.Border.strong + YbTokens.Border.hairline),
    ) {
        repeat(SEGMENTS) { i ->
            Box(
                Modifier
                    .weight(1f)
                    .height(LocalSpacing.current.xs)
                    .background(
                        if (i < on) hue else MaterialTheme.colorScheme.outlineVariant,
                        RoundedCornerShape(YbTokens.Radius.xs),
                    ),
            )
        }
    }
}

/** −15 s · +15 s · Skip rest. Skip is neutral (it neither starts nor completes anything), so not orange. */
@Composable
internal fun RestButtons(actions: SessionActions, modifier: Modifier = Modifier) {
    Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(LocalSpacing.current.sm)) {
        AdjustButton(R.string.rest_minus, R.string.rest_minus_label, TestIds.REST_MINUS, actions.onRestMinus)
        AdjustButton(R.string.rest_plus, R.string.rest_plus_label, TestIds.REST_PLUS, actions.onRestPlus)
        YbButton(
            text = stringResource(R.string.rest_skip),
            onClick = actions.onSkipRest,
            style = YbButtonStyle.FILLED,
            minHeight = Sizes.touchMin,
            modifier = Modifier.weight(SKIP_WEIGHT).testTag(TestIds.REST_SKIP),
        )
    }
}

private const val SKIP_WEIGHT = 1.3f

@Composable
private fun RowScope.AdjustButton(text: Int, label: Int, tag: String, onClick: () -> Unit) {
    val spoken = stringResource(label)
    YbButton(
        text = stringResource(text),
        onClick = onClick,
        style = YbButtonStyle.TONAL,
        modifier = Modifier.weight(1f).semantics { contentDescription = spoken }.testTag(tag),
    )
}

@PreviewLightDark
@Preview(name = "Font 2.0", fontScale = 2f, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun RestSheetPreview() = YeahBuddyTheme {
    Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh) {
        RestSheet(WorkoutPreviewData.resting.rest!!, 90, YbColors.splitPull, SessionActions.None)
    }
}

@Preview(name = "Session resting", uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun SessionRestingPreview() = YeahBuddyTheme {
    SessionScreen(WorkoutPreviewData.resting, SessionActions.None, onCollapse = {})
}
