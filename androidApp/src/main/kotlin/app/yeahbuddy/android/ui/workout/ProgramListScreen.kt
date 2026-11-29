// Workouts → Programs (s-programs): programs grouped by split, each group led by its roundel and muscles, each
// program a split-band card ("Gym · 6 ex · 55 min"). No programs are bundled yet (the owner writes them in admin), so
// "No programs yet" is a normal, designed state that points at the two other ways to start.
package app.yeahbuddy.android.ui.workout

import android.content.res.Configuration
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.tooling.preview.PreviewLightDark
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.yeahbuddy.android.R
import app.yeahbuddy.android.ui.theme.LocalSpacing
import app.yeahbuddy.android.ui.theme.Sizes
import app.yeahbuddy.android.ui.theme.YbColors
import app.yeahbuddy.android.ui.theme.YeahBuddyTheme
import app.yeahbuddy.android.ui.theme.generated.YbTokens
import app.yeahbuddy.program.ProgramCard
import app.yeahbuddy.program.ProgramGroup
import app.yeahbuddy.program.ProgramListState
import app.yeahbuddy.testing.TestIds
import org.koin.compose.viewmodel.koinViewModel

/** Three cards across a phone (the design's grid), more on wider panes. */
private val CardMinWidth = 96.dp

@Composable
fun ProgramListRoute(
    header: @Composable () -> Unit,
    onOpenProgram: (String) -> Unit,
    modifier: Modifier = Modifier,
    selectedId: String? = null,
    viewModel: ProgramListViewModel = koinViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    ProgramListScreen(state, header, onOpenProgram, modifier, selectedId)
}

/** [header] is the Workouts header (title, Programs | Exercises, +), scrolled with the list. */
@Composable
fun ProgramListScreen(
    state: ProgramListState,
    header: @Composable () -> Unit,
    onOpenProgram: (String) -> Unit,
    modifier: Modifier = Modifier,
    selectedId: String? = null,
) {
    val spacing = LocalSpacing.current
    Surface(modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        LazyVerticalGrid(
            columns = GridCells.Adaptive(CardMinWidth),
            contentPadding = PaddingValues(horizontal = spacing.xl, vertical = spacing.lg),
            horizontalArrangement = Arrangement.spacedBy(spacing.sm),
            verticalArrangement = Arrangement.spacedBy(spacing.sm),
            modifier = Modifier
                .windowInsetsPadding(
                    WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal),
                )
                .testTag(TestIds.PROGRAMS_LIST),
        ) {
            fullWidth("header") { header() }
            when (state) {
                ProgramListState.Loading -> Unit
                ProgramListState.Empty -> fullWidth("empty") { EmptyPrograms() }
                is ProgramListState.Content -> state.groups.forEach { group(it, selectedId, onOpenProgram) }
            }
        }
    }
}

private fun LazyGridScope.fullWidth(key: String, content: @Composable () -> Unit) =
    item(key = key, span = { GridItemSpan(maxLineSpan) }, contentType = key) { content() }

private fun LazyGridScope.group(group: ProgramGroup, selectedId: String?, onOpen: (String) -> Unit) {
    fullWidth("group-${group.split}") { GroupHeader(group) }
    items(group.programs, key = { it.id }, contentType = { "program" }) { card ->
        ProgramCardItem(card, group.split, selected = card.id == selectedId) { onOpen(card.id) }
    }
}

@Composable
private fun GroupHeader(group: ProgramGroup) {
    val spacing = LocalSpacing.current
    Row(
        Modifier.padding(top = spacing.sm),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(spacing.md),
    ) {
        SplitRoundel(group.split, YbTokens.Space.xl3)
        Column {
            Text(group.label, style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
            group.muscles?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = YbColors.textTertiary) }
        }
    }
}

@Composable
private fun ProgramCardItem(card: ProgramCard, split: String, selected: Boolean, onClick: () -> Unit) {
    val spacing = LocalSpacing.current
    val shape = RoundedCornerShape(YbTokens.Radius.md)
    val description = stringResource(R.string.programs_card_description, card.name, card.locationLabel, card.summary)
    Column(
        Modifier
            .fillMaxWidth()
            .heightIn(min = Sizes.touchMin)
            .clip(shape)
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .then(
                if (selected) {
                    Modifier.border(
                        YbTokens.Border.strong,
                        MaterialTheme.colorScheme.onSurface,
                        shape,
                    )
                } else {
                    Modifier
                },
            )
            .clickable(onClickLabel = stringResource(R.string.programs_open), onClick = onClick)
            .semantics { contentDescription = description }
            .testTag(TestIds.PROGRAM_CARD),
    ) {
        Box(Modifier.fillMaxWidth().height(YbTokens.Border.splitBand).background(splitAccent(split)))
        Column(Modifier.padding(start = spacing.md, end = spacing.md, top = spacing.sm, bottom = spacing.md)) {
            Text(card.locationLabel, style = MaterialTheme.typography.labelLarge)
            Text(card.summary, style = MaterialTheme.typography.bodySmall, color = YbColors.textTertiary)
        }
    }
}

@Composable
private fun EmptyPrograms(modifier: Modifier = Modifier) {
    val spacing = LocalSpacing.current
    Column(
        modifier.fillMaxWidth().padding(vertical = spacing.xl3).testTag(TestIds.PROGRAMS_EMPTY),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(spacing.sm),
    ) {
        Text(
            stringResource(R.string.programs_empty_title),
            style = MaterialTheme.typography.titleLarge,
            textAlign = TextAlign.Center,
            modifier = Modifier.semantics { heading() },
        )
        Text(
            stringResource(R.string.programs_empty_body),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
    }
}

@PreviewLightDark
@Preview(name = "Font 2.0", fontScale = 2f, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun ProgramListPreview() = YeahBuddyTheme {
    ProgramListScreen(ProgramListState.Content(WorkoutPreviewData.programGroups), header = {}, onOpenProgram = {})
}

@Preview(name = "No programs", uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun ProgramListEmptyPreview() = YeahBuddyTheme {
    ProgramListScreen(ProgramListState.Empty, header = {}, onOpenProgram = {})
}
