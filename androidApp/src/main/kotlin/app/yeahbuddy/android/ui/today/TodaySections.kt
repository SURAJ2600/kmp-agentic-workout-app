// The blocks Today is built from (s-today / s-android-today): the Today card (split band, pictogram, "Pull day",
// when it was last trained, the one orange Start workout), the stats line under the strip, the History rows with
// See all, and the empty state (s-states). Every number arrives display-ready from the shared TodayStore; this file
// only picks the words around them. The Today card's "6 exercises · about 55 min · Gym" and Rex's line are not in
// M07 (no program lookup yet, Rex is M10).
package app.yeahbuddy.android.ui.today

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import app.yeahbuddy.android.R
import app.yeahbuddy.android.ui.components.YbButton
import app.yeahbuddy.android.ui.components.YbButtonStyle
import app.yeahbuddy.android.ui.components.YbListDivider
import app.yeahbuddy.android.ui.history.HistoryRow
import app.yeahbuddy.android.ui.theme.LocalSpacing
import app.yeahbuddy.android.ui.theme.Sizes
import app.yeahbuddy.android.ui.theme.YbColors
import app.yeahbuddy.android.ui.theme.generated.YbTokens
import app.yeahbuddy.android.ui.workout.SplitRoundel
import app.yeahbuddy.android.ui.workout.splitAccent
import app.yeahbuddy.history.HistoryEntry
import app.yeahbuddy.testing.TestIds
import app.yeahbuddy.today.TodayPlan
import app.yeahbuddy.today.WeekLine
import java.text.NumberFormat

/** A section title ("Muscle balance") with a quiet word or action on the right ("7 days", "See all"). */
@Composable
internal fun SectionHeader(
    title: String,
    modifier: Modifier = Modifier,
    action: String? = null,
    actionTag: String? = null,
    onAction: (() -> Unit)? = null,
) {
    Row(modifier.fillMaxWidth().heightIn(min = Sizes.touchMin), verticalAlignment = Alignment.CenterVertically) {
        Text(
            title,
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.weight(1f).semantics { heading() },
        )
        action?.let {
            val tappable = onAction?.let { click ->
                Modifier
                    .heightIn(min = Sizes.touchMin)
                    .clip(MaterialTheme.shapes.small)
                    .clickable(onClick = click)
                    .padding(horizontal = LocalSpacing.current.sm)
            } ?: Modifier
            Box(tappable.then(actionTag?.let { tag -> Modifier.testTag(tag) } ?: Modifier), Alignment.Center) {
                Text(it, style = MaterialTheme.typography.bodyMedium, color = YbColors.textSecondary)
            }
        }
    }
}

/** The Today card: the suggested split and its Start workout (the only orange on the screen). */
@Composable
internal fun TodayPlanCard(plan: TodayPlan, onStart: () -> Unit, modifier: Modifier = Modifier) {
    val spacing = LocalSpacing.current
    Surface(
        modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainer,
    ) {
        Column {
            Box(Modifier.fillMaxWidth().height(YbTokens.Border.splitBand).background(splitAccent(plan.split)))
            Column(Modifier.padding(spacing.lg), verticalArrangement = Arrangement.spacedBy(spacing.lg)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(spacing.md),
                ) {
                    SplitRoundel(plan.split, YbTokens.Space.xl6 - spacing.sm)
                    Column {
                        Text(plan.title, style = MaterialTheme.typography.titleLarge)
                        Text(
                            lastTrained(plan.daysSinceTrained),
                            style = MaterialTheme.typography.bodyMedium,
                            color = YbColors.textSecondary,
                        )
                    }
                }
                YbButton(
                    text = stringResource(R.string.today_start_workout),
                    onClick = onStart,
                    style = YbButtonStyle.ACCENT,
                    icon = R.drawable.ic_play_arrow,
                    modifier = Modifier.testTag(TestIds.TODAY_CARD_START),
                )
            }
        }
    }
}

/** "Trained today" / "Last trained yesterday" / "Last trained 8 days ago" / "Not trained in the last 4 weeks". */
@Composable
internal fun lastTrained(daysSince: Int?): String = when (daysSince) {
    null -> stringResource(R.string.today_not_trained)
    0 -> stringResource(R.string.today_trained_today)
    1 -> stringResource(R.string.today_trained_yesterday)
    else -> pluralStringResource(R.plurals.today_trained_days_ago, daysSince, daysSince)
}

/**
 * "3 of 4 sessions · 12,480 kg · ~920 kcal estimated ⓘ · 3-week streak". Each part is its own text with its own id
 * (E2E reads them one by one); calories are left out when nothing has an estimate, the streak when it is 0.
 */
@Composable
internal fun StatsLine(stats: WeekLine, modifier: Modifier = Modifier) {
    var showTip by rememberSaveable { mutableStateOf(false) }
    val parts = buildList<@Composable () -> Unit> {
        add { StatPart(sessionsText(stats), TestIds.TODAY_WEEK_SESSIONS) }
        add { StatPart(stats.volume.text, TestIds.TODAY_WEEK_VOLUME) }
        stats.caloriesKcal?.let { kcal ->
            add {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    StatPart(
                        stringResource(R.string.today_week_calories, NumberFormat.getIntegerInstance().format(kcal)),
                        TestIds.TODAY_WEEK_CALORIES,
                    )
                    IconButton(onClick = { showTip = !showTip }, modifier = Modifier.size(Sizes.touchMin)) {
                        Icon(
                            painterResource(R.drawable.ic_info),
                            contentDescription = stringResource(R.string.today_calories_info),
                            tint = YbColors.textSecondary,
                            modifier = Modifier.size(LocalSpacing.current.lg),
                        )
                    }
                }
            }
        }
        if (stats.streakWeeks > 0) {
            add { StatPart(stringResource(R.string.today_week_streak, stats.streakWeeks), TestIds.TODAY_WEEK_STREAK) }
        }
    }
    val gap = Arrangement.spacedBy(LocalSpacing.current.xs + LocalSpacing.current.xxs)
    Column(modifier.fillMaxWidth()) {
        FlowRow(horizontalArrangement = gap, itemVerticalAlignment = Alignment.CenterVertically) {
            parts.forEachIndexed { index, part ->
                // The " · " leads the part it introduces, so a wrap carries it to the next line (never left alone at
                // the end of a line). The part keeps its own id'd Text.
                Row(horizontalArrangement = gap, verticalAlignment = Alignment.CenterVertically) {
                    if (index > 0) Separator()
                    part()
                }
            }
        }
        if (showTip && stats.caloriesKcal != null) {
            Text(stats.caloriesTip, style = MaterialTheme.typography.bodySmall, color = YbColors.textSecondary)
        }
    }
}

@Composable
private fun sessionsText(stats: WeekLine): String = stats.target?.let { target ->
    pluralStringResource(R.plurals.today_week_sessions_of, target, stats.sessions, target)
} ?: pluralStringResource(R.plurals.today_week_sessions, stats.sessions, stats.sessions)

@Composable
private fun StatPart(text: String, tag: String) {
    Text(text, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.testTag(tag))
}

@Composable
private fun Separator() {
    Text(
        stringResource(R.string.today_stats_separator),
        style = MaterialTheme.typography.bodyMedium,
        color = YbColors.textTertiary,
    )
}

/** "History · See all" and the newest three workouts on one rounded surface. */
@Composable
internal fun RecentHistory(
    entries: List<HistoryEntry>,
    onSeeAll: () -> Unit,
    onOpenWorkout: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(LocalSpacing.current.sm)) {
        SectionHeader(
            stringResource(R.string.today_history),
            action = stringResource(R.string.today_see_all),
            actionTag = TestIds.TODAY_SEE_ALL,
            onAction = onSeeAll,
        )
        Surface(shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surfaceContainer) {
            Column {
                entries.forEachIndexed { index, entry ->
                    if (index > 0) YbListDivider()
                    HistoryRow(entry, TestIds.TODAY_HISTORY_ROW, onOpenWorkout)
                }
            }
        }
    }
}

/** s-states › Empty history: no finished workout on this phone yet (Today and the History list; [showHeader] off
 * under History's own top bar). */
@Composable
internal fun EmptyHistory(onBrowsePrograms: () -> Unit, modifier: Modifier = Modifier, showHeader: Boolean = true) {
    val spacing = LocalSpacing.current
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(spacing.sm)) {
        if (showHeader) SectionHeader(stringResource(R.string.today_history))
        Column(
            Modifier.fillMaxWidth().padding(top = spacing.xl2),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(spacing.xs),
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(spacing.sm)) {
                listOf("push", "pull", "legs").forEach { SplitRoundel(it, YbTokens.Space.xl3) }
            }
            Text(
                stringResource(R.string.today_empty_title),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.padding(top = spacing.md),
            )
            Text(
                stringResource(R.string.today_empty_body),
                style = MaterialTheme.typography.bodyMedium,
                color = YbColors.textSecondary,
                textAlign = TextAlign.Center,
                modifier = Modifier.widthIn(max = EMPTY_TEXT_WIDTH),
            )
            YbButton(
                text = stringResource(R.string.today_browse_programs),
                onClick = onBrowsePrograms,
                style = YbButtonStyle.TONAL,
                modifier = Modifier.padding(top = spacing.md),
                fillWidth = false, // s-states: hugs its label, centred
            )
        }
    }
}

private val EMPTY_TEXT_WIDTH = YbTokens.Layout.Pane.list - YbTokens.Space.xl6 // ~the design's 30ch
