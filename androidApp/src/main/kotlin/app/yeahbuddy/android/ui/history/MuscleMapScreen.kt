// Muscle balance in full (s-muscle-map): 7 days | 30 days, the front and back figures shaded in each group's split hue
// (more hue = more sets), the "Fewer sets → More" legend, then the 8 groups as text with a meter each — the same data
// the figures show, which is what TalkBack reads (hue alone never carries meaning). Rex's line is M10.
package app.yeahbuddy.android.ui.history

import android.content.res.Configuration
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.yeahbuddy.android.R
import app.yeahbuddy.android.ui.components.YbListDivider
import app.yeahbuddy.android.ui.components.YbSegment
import app.yeahbuddy.android.ui.components.YbSegmented
import app.yeahbuddy.android.ui.components.YbTopBar
import app.yeahbuddy.android.ui.exercises.SplitPictogram
import app.yeahbuddy.android.ui.exercises.splitColor
import app.yeahbuddy.android.ui.onboarding.SideLetters
import app.yeahbuddy.android.ui.theme.LocalSpacing
import app.yeahbuddy.android.ui.theme.Sizes
import app.yeahbuddy.android.ui.theme.YbColors
import app.yeahbuddy.android.ui.theme.YeahBuddyTheme
import app.yeahbuddy.android.ui.theme.generated.YbTokens
import app.yeahbuddy.android.ui.workout.numeralAt
import app.yeahbuddy.history.MuscleGroupSets
import app.yeahbuddy.history.MuscleMapPeriod
import app.yeahbuddy.history.MuscleMapState
import app.yeahbuddy.history.ShadedRegion
import app.yeahbuddy.profile.BodyView
import app.yeahbuddy.testing.TestIds
import org.koin.compose.viewmodel.koinViewModel

@Composable
fun MuscleMapRoute(onBack: () -> Unit, modifier: Modifier = Modifier, viewModel: MuscleMapViewModel = koinViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    MuscleMapScreen(state, onBack = onBack, onSelectPeriod = viewModel::selectPeriod, modifier = modifier)
}

@Composable
fun MuscleMapScreen(
    state: MuscleMapState,
    onBack: () -> Unit,
    onSelectPeriod: (MuscleMapPeriod) -> Unit,
    modifier: Modifier = Modifier,
) {
    val spacing = LocalSpacing.current
    Surface(modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(
            Modifier
                .windowInsetsPadding(
                    WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal),
                )
                .verticalScroll(rememberScrollState())
                .padding(start = spacing.xl, end = spacing.xl, bottom = spacing.xl2),
            verticalArrangement = Arrangement.spacedBy(spacing.lg),
        ) {
            YbTopBar(stringResource(R.string.today_muscle_balance), onBack = onBack)
            YbSegmented(
                segments = listOf(
                    YbSegment(MuscleMapPeriod.WEEK, stringResource(R.string.muscle_map_7_days)),
                    YbSegment(MuscleMapPeriod.MONTH, stringResource(R.string.muscle_map_30_days)),
                ),
                selected = state.period,
                onSelect = onSelectPeriod,
                modifier = Modifier.testTag(TestIds.MUSCLE_MAP_PERIOD),
            )
            Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(spacing.xl2, Alignment.CenterHorizontally)) {
                Figure(BodyView.FRONT, state.front, R.string.injuries_front, R.string.muscle_map_figure_front)
                Figure(BodyView.BACK, state.back, R.string.injuries_back, R.string.muscle_map_figure_back)
            }
            Legend()
            if (!state.loading) GroupList(state.groups)
        }
    }
}

@Composable
private fun Figure(view: BodyView, regions: List<ShadedRegion>, caption: Int, description: Int) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(LocalSpacing.current.xs),
    ) {
        Box(Modifier.width(FIGURE_WIDTH).aspectRatio(FIGURE_RATIO)) {
            MuscleFigureCanvas(view, regions, stringResource(description), Modifier.fillMaxSize())
            // The design's R / L under the feet (front mirrored), inset like its x = 14 / 100 of 120.
            SideLetters(view, Modifier.padding(horizontal = LocalSpacing.current.md))
        }
        Text(stringResource(caption), style = MaterialTheme.typography.bodySmall, color = YbColors.textTertiary)
    }
}

/** "Fewer sets ▭ More": surfaceRaised fading into textSecondary, as in the design. */
@Composable
private fun Legend() {
    val spacing = LocalSpacing.current
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(spacing.sm, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            stringResource(R.string.muscle_map_fewer),
            style = MaterialTheme.typography.bodySmall,
            color = YbColors.textTertiary,
        )
        Box(
            Modifier
                .size(LEGEND_WIDTH, spacing.sm)
                .background(
                    Brush.horizontalGradient(listOf(YbColors.surfaceRaised, YbColors.textSecondary)),
                    RoundedCornerShape(YbTokens.Radius.xs),
                ),
        )
        Text(
            stringResource(R.string.muscle_map_more),
            style = MaterialTheme.typography.bodySmall,
            color = YbColors.textTertiary,
        )
    }
}

@Composable
private fun GroupList(groups: List<MuscleGroupSets>) {
    Surface(shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surfaceContainer) {
        Column {
            groups.forEachIndexed { index, group ->
                if (index > 0) YbListDivider()
                GroupRow(group)
            }
        }
    }
}

/** "Chest ▬▬▬ 12": the row's pictogram, the group, a meter (share of the busiest group) and the sets. */
@Composable
private fun GroupRow(group: MuscleGroupSets) {
    val spacing = LocalSpacing.current
    val description = pluralStringResource(R.plurals.today_balance_row, group.sets, group.label, group.sets)
    val hue = splitColor(group.row.split) ?: YbColors.text
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = Sizes.touchMin)
            .clearAndSetSemantics { contentDescription = description }
            .padding(horizontal = spacing.lg),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(spacing.md),
    ) {
        SplitPictogram(group.row.split, YbTokens.Size.iconSmall)
        Text(group.label, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
        Box(
            Modifier
                .size(METER_WIDTH, spacing.sm)
                .background(YbColors.outline, RoundedCornerShape(YbTokens.Radius.xs)),
        ) {
            Box(
                Modifier
                    .fillMaxHeight()
                    .fillMaxWidth(group.fraction.coerceIn(0f, 1f))
                    .background(hue, RoundedCornerShape(YbTokens.Radius.xs)),
            )
        }
        Text(
            group.sets.toString(),
            style = numeralAt(MaterialTheme.typography.titleMedium),
            modifier = Modifier.width(spacing.xl3),
            textAlign = TextAlign.End,
        )
    }
}

/** The figures at the design's 120 × 240. */
private val FIGURE_WIDTH = YbTokens.Space.xl6 * 2 - YbTokens.Space.sm
private const val FIGURE_RATIO = 0.5f
private val LEGEND_WIDTH = YbTokens.Space.xl5 * 2
private val METER_WIDTH = YbTokens.Space.xl4 * 2 + YbTokens.Space.md - YbTokens.Space.xxs

@Preview(name = "Muscle map", uiMode = Configuration.UI_MODE_NIGHT_YES)
@Preview(name = "Muscle map, light")
@Composable
private fun MuscleMapPreview() = YeahBuddyTheme {
    MuscleMapScreen(HistoryPreviewData.muscleMap, onBack = {}, onSelectPeriod = {})
}
