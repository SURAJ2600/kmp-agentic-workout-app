// "Muscle balance · 7 days" on Today: the small front figure shaded by sets, and beside it the same numbers as text —
// the four rows (Chest, shoulders / Back, biceps / Core / Legs), most sets first, then "Sets per muscle group". The
// whole block opens the muscle map. Each row is its own TalkBack node (and E2E id) inside the tappable block: a node
// that merges its own children is never folded into its parent.
package app.yeahbuddy.android.ui.today

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import app.yeahbuddy.android.R
import app.yeahbuddy.android.ui.exercises.SplitPictogram
import app.yeahbuddy.android.ui.history.MuscleFigureCanvas
import app.yeahbuddy.android.ui.theme.LocalSpacing
import app.yeahbuddy.android.ui.theme.YbColors
import app.yeahbuddy.android.ui.theme.generated.YbTokens
import app.yeahbuddy.android.ui.workout.numeralAt
import app.yeahbuddy.history.ShadedRegion
import app.yeahbuddy.profile.BodyView
import app.yeahbuddy.testing.TestIds
import app.yeahbuddy.today.BalanceRowSets

@Composable
internal fun MuscleBalanceCard(
    rows: List<BalanceRowSets>,
    figure: List<ShadedRegion>,
    onOpen: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val spacing = LocalSpacing.current
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(spacing.sm)) {
        SectionHeader(stringResource(R.string.today_muscle_balance), action = stringResource(R.string.today_7_days))
        Row(
            Modifier
                .fillMaxWidth()
                .clip(MaterialTheme.shapes.small)
                .clickable(onClickLabel = stringResource(R.string.today_open_muscle_map), onClick = onOpen)
                .testTag(TestIds.MUSCLE_MAP_OPEN),
            horizontalArrangement = Arrangement.spacedBy(spacing.lg),
        ) {
            MuscleFigureCanvas(
                BodyView.FRONT,
                figure,
                stringResource(R.string.today_balance_figure),
                Modifier.width(FIGURE_WIDTH).aspectRatio(FIGURE_RATIO),
            )
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(spacing.xs + spacing.xxs)) {
                rows.forEach { BalanceRowItem(it) }
                Text(
                    stringResource(R.string.today_sets_per_group),
                    style = MaterialTheme.typography.bodySmall,
                    color = YbColors.textTertiary,
                )
            }
        }
    }
}

@Composable
private fun BalanceRowItem(row: BalanceRowSets) {
    val description = pluralStringResource(R.plurals.today_balance_row, row.sets, row.label, row.sets)
    Row(
        Modifier
            .fillMaxWidth()
            .testTag(TestIds.todayMuscleRow(row.row)) // before the clear: modifiers after it count as inside
            .semantics(mergeDescendants = true) {} // its own node, not folded into the tappable block
            .clearAndSetSemantics { contentDescription = description },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(LocalSpacing.current.sm),
    ) {
        SplitPictogram(row.row.split, YbTokens.Size.iconSmall)
        Text(
            row.label,
            style = MaterialTheme.typography.bodyMedium,
            color = YbColors.textSecondary,
            modifier = Modifier.weight(1f),
        )
        Text(row.sets.toString(), style = numeralAt(MaterialTheme.typography.titleMedium))
    }
}

/** Figure at the design's 64 × 128. */
private val FIGURE_WIDTH = YbTokens.Space.xl6
private const val FIGURE_RATIO = 0.5f
