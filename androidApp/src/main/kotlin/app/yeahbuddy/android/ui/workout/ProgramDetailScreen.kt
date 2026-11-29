// One program (s-program-detail): a header card in the split's tint and band, the Gym / Home / Bodyweight switch
// (when the program has siblings), level + length, the numbered exercises with sets × reps and the weight to lift
// next time, and the orange "Start workout". Starting goes to the one ActiveWorkoutStore (SessionViewModel).
package app.yeahbuddy.android.ui.workout

import android.content.res.Configuration
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.tooling.preview.PreviewLightDark
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.yeahbuddy.android.R
import app.yeahbuddy.android.ui.components.YbBanner
import app.yeahbuddy.android.ui.components.YbButton
import app.yeahbuddy.android.ui.components.YbButtonStyle
import app.yeahbuddy.android.ui.components.YbSegment
import app.yeahbuddy.android.ui.components.YbSegmented
import app.yeahbuddy.android.ui.components.YbTopBar
import app.yeahbuddy.android.ui.theme.LocalSpacing
import app.yeahbuddy.android.ui.theme.Sizes
import app.yeahbuddy.android.ui.theme.YbColors
import app.yeahbuddy.android.ui.theme.YeahBuddyTheme
import app.yeahbuddy.android.ui.theme.generated.YbTokens
import app.yeahbuddy.program.ProgramDetail
import app.yeahbuddy.program.ProgramDetailState
import app.yeahbuddy.program.ProgramItemRow
import app.yeahbuddy.testing.TestIds
import org.koin.compose.viewmodel.koinViewModel

/** [onBack] null = shown next to the list (two panes): no back arrow, and a missing program shows a message. */
@Composable
fun ProgramDetailRoute(
    programId: String,
    onBack: (() -> Unit)?,
    onStart: (programId: String) -> Unit,
    modifier: Modifier = Modifier,
    // One per program: opening another never flashes the previous one (variants switch inside the same one).
    viewModel: ProgramDetailViewModel = koinViewModel(key = "program-$programId"),
) {
    LaunchedEffect(programId) { viewModel.show(programId) }
    val state by viewModel.state.collectAsStateWithLifecycle()
    val goBack by rememberUpdatedState(onBack)
    if (state == ProgramDetailState.NotFound && onBack != null) LaunchedEffect(Unit) { goBack?.invoke() }
    ProgramDetailScreen(state, onBack, onVariant = viewModel::show, onStart = onStart, modifier = modifier)
}

@Composable
fun ProgramDetailScreen(
    state: ProgramDetailState,
    onBack: (() -> Unit)?,
    onVariant: (programId: String) -> Unit,
    onStart: (programId: String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val spacing = LocalSpacing.current
    Surface(modifier.fillMaxSize().testTag(TestIds.PROGRAM_DETAIL), color = MaterialTheme.colorScheme.background) {
        Column(
            Modifier.windowInsetsPadding(
                WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal),
            ),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            val column = Modifier.widthIn(max = YbTokens.Layout.MaxWidth.reading).fillMaxWidth()
            onBack?.let {
                YbTopBar(
                    stringResource(R.string.programs_back),
                    it,
                    column.padding(horizontal = spacing.xs),
                    centred = false,
                )
            }
            when (state) {
                ProgramDetailState.Loading -> Unit

                ProgramDetailState.NotFound -> Text(
                    stringResource(R.string.programs_not_found),
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(spacing.xl),
                )

                is ProgramDetailState.Content -> {
                    ProgramBody(state.program, onVariant, column.weight(1f))
                    YbButton(
                        text = stringResource(R.string.programs_start),
                        onClick = { onStart(state.program.id) },
                        style = YbButtonStyle.ACCENT,
                        icon = R.drawable.ic_play_arrow,
                        modifier = column.padding(spacing.xl).testTag(TestIds.PROGRAM_START),
                    )
                }
            }
        }
    }
}

@Composable
private fun ProgramBody(program: ProgramDetail, onVariant: (String) -> Unit, modifier: Modifier = Modifier) {
    val spacing = LocalSpacing.current
    Column(
        modifier.verticalScroll(rememberScrollState()).padding(horizontal = spacing.xl).padding(top = spacing.sm),
        verticalArrangement = Arrangement.spacedBy(spacing.md),
    ) {
        HeaderCard(program)
        if (program.variants.size > 1) {
            YbSegmented(
                segments = program.variants.map { YbSegment(it.programId, it.label, TestIds.PROGRAM_VARIANT) },
                selected = (program.variants.firstOrNull { it.selected } ?: program.variants.first()).programId,
                onSelect = onVariant,
            )
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(spacing.sm)) {
            LevelChip(program.level)
            Text(
                program.summary,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        program.unavailable?.let { YbBanner(it) }
        ItemList(program.items)
    }
}

@Composable
private fun HeaderCard(program: ProgramDetail) {
    val spacing = LocalSpacing.current
    val hue = splitAccent(program.split)
    val tint = hue.copy(
        alpha = YbTokens.Color.Split.tintAlpha,
    ).compositeOver(MaterialTheme.colorScheme.surfaceContainer)
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(YbTokens.Radius.md)).background(tint)) {
        Box(Modifier.fillMaxWidth().height(YbTokens.Border.splitBand).background(hue))
        Row(
            Modifier.padding(spacing.lg),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(spacing.md),
        ) {
            SplitRoundel(program.split, Sizes.stepper)
            Column {
                Text(
                    program.name,
                    style = MaterialTheme.typography.headlineMedium,
                    modifier = Modifier.semantics {
                        heading()
                    },
                )
                program.muscles?.let {
                    Text(
                        it,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@Composable
private fun LevelChip(level: String) {
    val shape = RoundedCornerShape(YbTokens.Radius.sm)
    Box(
        Modifier
            .clip(shape)
            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .border(YbTokens.Border.hairline, MaterialTheme.colorScheme.onSurface, shape)
            .padding(horizontal = LocalSpacing.current.md, vertical = LocalSpacing.current.xs),
    ) {
        Text(level, style = MaterialTheme.typography.labelMedium)
    }
}

@Composable
private fun ItemList(items: List<ProgramItemRow>) {
    Column(
        Modifier.fillMaxWidth().clip(
            RoundedCornerShape(YbTokens.Radius.md),
        ).background(MaterialTheme.colorScheme.surfaceContainer),
    ) {
        items.forEachIndexed { index, item ->
            if (index > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            ItemRow(item)
        }
    }
}

@Composable
private fun ItemRow(item: ProgramItemRow) {
    val spacing = LocalSpacing.current
    val numeral = numeralAt(MaterialTheme.typography.titleLarge)
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = Sizes.buttonPrimary)
            .padding(horizontal = spacing.lg, vertical = spacing.sm)
            .semantics(mergeDescendants = true) {},
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(spacing.md),
    ) {
        Text("${item.number}", style = numeral, color = YbColors.textTertiary)
        Column(Modifier.weight(1f)) {
            Text(item.name, style = MaterialTheme.typography.titleMedium)
            item.weight?.let {
                Text(
                    it,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Text(item.setsReps, style = numeral)
    }
}

@PreviewLightDark
@Preview(name = "Font 2.0", fontScale = 2f, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun ProgramDetailPreview() = YeahBuddyTheme {
    ProgramDetailScreen(ProgramDetailState.Content(WorkoutPreviewData.programDetail), onBack = {
    }, onVariant = {}, onStart = {})
}
