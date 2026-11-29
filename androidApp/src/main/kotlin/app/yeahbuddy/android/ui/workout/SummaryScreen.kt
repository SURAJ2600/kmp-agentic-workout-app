// The finish summary (s-summary): "Pull day complete · Mon 16 Nov · 52 min", the course all filled in, each PR
// with its previous best, then volume / sets / minutes / calories. Calories are always "estimated", with an info
// tip saying how (and, without a body weight, that 70 kg was assumed). No Rex line and no Share yet (M10, M16).
// Dates are formatted here, in the phone's time zone and language; every other text comes from the shared store.
package app.yeahbuddy.android.ui.workout

import android.content.res.Configuration
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.tooling.preview.PreviewLightDark
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.yeahbuddy.android.R
import app.yeahbuddy.android.ui.components.YbButton
import app.yeahbuddy.android.ui.theme.LocalSpacing
import app.yeahbuddy.android.ui.theme.Sizes
import app.yeahbuddy.android.ui.theme.YbColors
import app.yeahbuddy.android.ui.theme.YeahBuddyTheme
import app.yeahbuddy.android.ui.theme.generated.YbTokens
import app.yeahbuddy.testing.TestIds
import app.yeahbuddy.workout.SummaryPr
import app.yeahbuddy.workout.WorkoutSummary
import app.yeahbuddy.workout.WorkoutSummaryState
import org.koin.compose.viewmodel.koinViewModel
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Shows [workoutId]'s summary; [onDone] closes it (also when the workout isn't on the phone any more). */
@Composable
fun SummaryRoute(
    workoutId: String,
    split: String?,
    onDone: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: SummaryViewModel = koinViewModel(key = "summary-$workoutId"),
) {
    LaunchedEffect(viewModel, workoutId) { viewModel.show(workoutId) }
    val state by viewModel.state.collectAsStateWithLifecycle()
    val done by rememberUpdatedState(onDone)
    LaunchedEffect(state) { if (state == WorkoutSummaryState.NotFound) done() }
    (state as? WorkoutSummaryState.Content)?.let { SummaryScreen(it.summary, split, onDone, modifier) }
}

/** [split] colours the roundel and course (the session's split; the shared summary doesn't carry it). */
@Composable
fun SummaryScreen(summary: WorkoutSummary, split: String?, onDone: () -> Unit, modifier: Modifier = Modifier) {
    val spacing = LocalSpacing.current
    Surface(
        modifier.fillMaxSize().semantics { testTagsAsResourceId = true }.testTag(TestIds.SUMMARY_SCREEN),
        color = MaterialTheme.colorScheme.background,
    ) {
        Column(
            Modifier.windowInsetsPadding(WindowInsets.safeDrawing),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            val column = Modifier.widthIn(max = YbTokens.Layout.MaxWidth.reading).fillMaxWidth()
            Row(column.heightIn(min = YbTokens.Space.xl6).padding(horizontal = spacing.xs), Arrangement.End) {
                TextButton(onClick = onDone, modifier = Modifier.heightIn(min = Sizes.touchMin)) {
                    Text(
                        stringResource(R.string.summary_done),
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                }
            }
            SummaryBody(summary, split, column.weight(1f))
            YbButton(
                text = stringResource(R.string.summary_done),
                onClick = onDone,
                modifier = column
                    .padding(horizontal = spacing.xl, vertical = spacing.md)
                    .testTag(TestIds.SUMMARY_DONE),
            )
        }
    }
}

/** The on-device line and its caption "Written on your phone", read together. */
@Composable
private fun SummaryAiLine(line: String) {
    Column(Modifier.semantics(mergeDescendants = true) {}.testTag(TestIds.SUMMARY_AI_LINE)) {
        Text(line, style = MaterialTheme.typography.bodyLarge)
        Text(
            WorkoutSummary.SUMMARY_LINE_CAPTION,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun SummaryBody(summary: WorkoutSummary, split: String?, modifier: Modifier = Modifier) {
    val spacing = LocalSpacing.current
    Column(
        modifier.verticalScroll(rememberScrollState()).padding(horizontal = spacing.xl),
        verticalArrangement = Arrangement.spacedBy(spacing.xl2),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(spacing.md)) {
            SplitRoundel(split, YbTokens.Space.xl6 - spacing.sm)
            Column {
                Text(
                    summary.title,
                    style = MaterialTheme.typography.headlineMedium,
                    modifier = Modifier.semantics { heading() },
                )
                Text(
                    stringResource(R.string.summary_when, formatDay(summary.startedAtMs), summary.duration.text),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        // M10 D20: one line from the phone's own model, only when shared says so.
        if (summary.showSummaryLine) SummaryAiLine(summary.summaryLine.orEmpty())
        if (summary.course.isNotEmpty()) CourseStrip(summary.course, splitAccent(split), onSelect = null)
        summary.prs.forEach { pr -> PrCard(pr.toCard(), Modifier.testTag(TestIds.SUMMARY_PR)) }
        SummaryStats(summary)
    }
}

/** 2 × 2 numerals: volume, sets, minutes, calories (+ the info tip). */
@Composable
private fun SummaryStats(summary: WorkoutSummary) {
    val spacing = LocalSpacing.current
    var showTip by rememberSaveable { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(spacing.xl)) {
        Row(horizontalArrangement = Arrangement.spacedBy(spacing.lg)) {
            Stat(
                summary.volume.value,
                stringResource(R.string.summary_volume, summary.volume.label),
                Modifier.weight(1f),
                TestIds.SUMMARY_VOLUME,
            )
            Stat(summary.counts.value, summary.counts.label, Modifier.weight(1f))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(spacing.lg)) {
            Stat(summary.duration.value, summary.duration.label, Modifier.weight(1f))
            summary.calories?.let { calories ->
                Column(Modifier.weight(1f).testTag(TestIds.SUMMARY_CALORIES)) {
                    Text(calories.value, style = MaterialTheme.typography.displayMedium)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            stringResource(R.string.summary_calories, calories.label),
                            style = MaterialTheme.typography.labelMedium,
                            color = YbColors.textSecondary,
                        )
                        // 48dp target around a small icon, pulled in so the icon sits right after the label.
                        IconButton(
                            onClick = { showTip = !showTip },
                            modifier = Modifier.size(Sizes.touchMin).offset(x = -spacing.md),
                        ) {
                            Icon(
                                painterResource(R.drawable.ic_info),
                                contentDescription = stringResource(R.string.summary_calories_info),
                                tint = YbColors.textSecondary,
                                modifier = Modifier.size(spacing.lg),
                            )
                        }
                    }
                }
            } ?: Column(Modifier.weight(1f)) {}
        }
        if (showTip && summary.calories != null) {
            Text(
                summary.caloriesTip,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun Stat(value: String, label: String, modifier: Modifier = Modifier, tag: String? = null) {
    Column(if (tag != null) modifier.testTag(tag) else modifier) {
        Text(value, style = MaterialTheme.typography.displayMedium)
        Text(label, style = MaterialTheme.typography.labelMedium, color = YbColors.textSecondary)
    }
}

@Composable
private fun SummaryPr.toCard(): PrCardUi {
    val previous = previousBest?.let { best ->
        previousAtMs?.let { stringResource(R.string.summary_previous_on, best, formatShortDay(it)) } ?: best
    }
    return PrCardUi(label, value, listOfNotNull(exerciseName, previous).joinToString(" · "))
}

/** "Mon 16 Nov" in the phone's time zone and language. */
private fun formatDay(epochMs: Long): String = format(epochMs, "EEE d MMM")

/** "2 Nov". */
private fun formatShortDay(epochMs: Long): String = format(epochMs, "d MMM")

private fun format(epochMs: Long, pattern: String): String = DateTimeFormatter.ofPattern(pattern, Locale.getDefault())
    .format(Instant.ofEpochMilli(epochMs).atZone(ZoneId.systemDefault()))

@PreviewLightDark
@Preview(name = "Font 2.0", fontScale = 2f, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun SummaryScreenPreview() = YeahBuddyTheme {
    SummaryScreen(WorkoutPreviewData.summary, "pull", onDone = {})
}

@Preview(name = "No PR, no calories", uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun SummaryPlainPreview() = YeahBuddyTheme {
    SummaryScreen(WorkoutPreviewData.summary.copy(prs = emptyList(), calories = null), null, onDone = {})
}
