// The Exercises grid (s-exercises; the list pane of s-ad-exercises). ExerciseListRoute gets the ViewModel and collects
// its state; ExerciseListScreen is pure UI (state in, events out) for previews and tests. Search and filters run in
// :shared on the phone's catalog, so the grid works offline; pull down to fetch what the admin changed.
package app.yeahbuddy.android.ui.exercises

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
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.tooling.preview.PreviewLightDark
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.yeahbuddy.android.R
import app.yeahbuddy.android.ui.components.YbBanner
import app.yeahbuddy.android.ui.components.YbButton
import app.yeahbuddy.android.ui.components.YbButtonStyle
import app.yeahbuddy.android.ui.theme.LocalSpacing
import app.yeahbuddy.android.ui.theme.Sizes
import app.yeahbuddy.android.ui.theme.YeahBuddyTheme
import app.yeahbuddy.android.ui.theme.generated.YbTokens
import app.yeahbuddy.catalog.ChipKind
import app.yeahbuddy.catalog.ExerciseCard
import app.yeahbuddy.catalog.ExerciseListContent
import app.yeahbuddy.catalog.ExerciseListState
import app.yeahbuddy.catalog.FilterOption
import app.yeahbuddy.testing.TestIds
import org.koin.compose.viewmodel.koinViewModel

/**
 * [selectedId] rings the card shown in the detail pane (two-pane windows only). [header] replaces the "Exercises"
 * title (the Workouts tab puts its own title and Programs | Exercises switch there, M05).
 */
@Composable
fun ExerciseListRoute(
    onOpenExercise: (String) -> Unit,
    modifier: Modifier = Modifier,
    selectedId: String? = null,
    header: (@Composable () -> Unit)? = null,
    viewModel: ExercisesViewModel = koinViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    ExerciseListScreen(
        state = state,
        actions = ExerciseListActions(
            onQueryChange = viewModel::onQueryChange,
            onBodyPartSelected = viewModel::onBodyPartSelected,
            onEquipmentSelected = viewModel::onEquipmentSelected,
            onLevelSelected = viewModel::onLevelSelected,
            onCategorySelected = viewModel::onCategorySelected,
            onClearFilters = viewModel::onClearFilters,
            onRefresh = viewModel::refresh,
            onOpenExercise = onOpenExercise,
        ),
        selectedId = selectedId,
        header = header,
        modifier = modifier,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ExerciseListScreen(
    state: ExerciseListState,
    actions: ExerciseListActions,
    modifier: Modifier = Modifier,
    selectedId: String? = null,
    header: (@Composable () -> Unit)? = null,
) {
    val spacing = LocalSpacing.current
    var showFilters by rememberSaveable { mutableStateOf(false) }
    Surface(modifier.fillMaxSize().testTag(TestIds.EXERCISES_SCREEN), color = MaterialTheme.colorScheme.background) {
        PullToRefreshBox(
            isRefreshing = state.refreshing,
            onRefresh = actions.onRefresh,
            modifier = Modifier.windowInsetsPadding(
                WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal),
            ),
        ) {
            LazyVerticalGrid(
                columns = GridCells.Adaptive(CardMinWidth),
                contentPadding = PaddingValues(horizontal = spacing.xl, vertical = spacing.lg),
                horizontalArrangement = Arrangement.spacedBy(spacing.md),
                verticalArrangement = Arrangement.spacedBy(spacing.md),
                modifier = Modifier.fillMaxSize().testTag(TestIds.EXERCISES_GRID),
            ) {
                fullWidth("header") { ListHeader(state, actions, onOpenFilters = { showFilters = true }, header) }
                gridContent(state, actions, selectedId)
            }
        }
    }
    if (showFilters) {
        FilterSheet(
            state = state,
            onLevelSelect = actions.onLevelSelected,
            onCategorySelect = actions.onCategorySelected,
            onClearFilters = actions.onClearFilters,
            onDismiss = { showFilters = false },
        )
    }
}

private fun LazyGridScope.fullWidth(key: String, content: @Composable () -> Unit) =
    item(key = key, span = { GridItemSpan(maxLineSpan) }, contentType = key) { content() }

private fun LazyGridScope.gridContent(state: ExerciseListState, actions: ExerciseListActions, selectedId: String?) {
    when (val content = state.content) {
        ExerciseListContent.Loading -> fullWidth("loading") {
            Box(Modifier.fillMaxWidth().padding(LocalSpacing.current.xl3), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }

        ExerciseListContent.Empty -> fullWidth("empty") {
            EmptyMessage(
                title = stringResource(R.string.exercises_empty_title),
                body = stringResource(R.string.exercises_empty_body),
                modifier = Modifier.testTag(TestIds.EXERCISES_EMPTY),
            )
        }

        ExerciseListContent.NoResults -> fullWidth("no_results") {
            EmptyMessage(
                title = noResultsTitle(state),
                body = stringResource(R.string.exercises_no_results_body),
                modifier = Modifier.testTag(TestIds.EXERCISES_NO_RESULTS),
                action = if (state.filters.isEmpty) null else actions.onClearFilters,
            )
        }

        is ExerciseListContent.Content -> items(content.exercises, key = { it.id }, contentType = { "exercise" }) {
            ExerciseCardItem(it, selected = it.id == selectedId, onClick = { actions.onOpenExercise(it.id) })
        }
    }
}

/** Names what hid every exercise ("No exercises match “Bent Over” with Body only"), even a chip out of sight. */
@Composable
private fun noResultsTitle(state: ExerciseListState): String {
    val query = state.query.trim()
    val filters = state.activeFilters.joinToString(", ")
    return when {
        query.isNotEmpty() && filters.isNotEmpty() ->
            stringResource(R.string.exercises_no_results_query_filters, query, filters)

        query.isNotEmpty() -> stringResource(R.string.exercises_no_results_query, query)

        filters.isNotEmpty() -> stringResource(R.string.exercises_no_results_filters, filters)

        else -> stringResource(R.string.exercises_no_results_title)
    }
}

@Composable
private fun ListHeader(
    state: ExerciseListState,
    actions: ExerciseListActions,
    onOpenFilters: () -> Unit,
    header: (@Composable () -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val spacing = LocalSpacing.current
    Column(modifier, verticalArrangement = Arrangement.spacedBy(spacing.md)) {
        if (header != null) {
            header()
        } else {
            Text(
                stringResource(R.string.exercises_title),
                style = MaterialTheme.typography.headlineLarge,
                modifier = Modifier.semantics { heading() },
            )
        }
        SearchField(state.query, state.totalCount, actions.onQueryChange)
        FilterChips(state, actions, onOpenFilters)
        if (state.offline) {
            YbBanner(stringResource(R.string.exercises_offline), modifier = Modifier.testTag(TestIds.EXERCISES_OFFLINE))
        }
        (state.content as? ExerciseListContent.Content)?.let {
            Text(
                pluralStringResource(R.plurals.exercises_count, it.exercises.size, it.exercises.size),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.testTag(TestIds.EXERCISES_COUNT),
            )
        }
    }
}

@Composable
private fun SearchField(query: String, total: Int, onQueryChange: (String) -> Unit, modifier: Modifier = Modifier) {
    val label = stringResource(R.string.exercises_search_label)
    TextField(
        value = query,
        onValueChange = onQueryChange,
        singleLine = true,
        placeholder = { Text(pluralStringResource(R.plurals.exercises_search_hint, total, total)) },
        leadingIcon = { Icon(painterResource(R.drawable.ic_search), contentDescription = null) },
        trailingIcon = if (query.isEmpty()) {
            null
        } else {
            {
                IconButton(onClick = { onQueryChange("") }, modifier = Modifier.size(Sizes.touchMin)) {
                    Icon(
                        painterResource(R.drawable.ic_close),
                        contentDescription = stringResource(R.string.exercises_search_clear),
                    )
                }
            }
        },
        textStyle = MaterialTheme.typography.bodyLarge,
        shape = RoundedCornerShape(YbTokens.Radius.full), // a pill, as in the Android frame (s-ad-exercises)
        colors = TextFieldDefaults.colors(
            focusedContainerColor = MaterialTheme.colorScheme.surfaceContainer,
            unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainer,
            focusedIndicatorColor = MaterialTheme.colorScheme.surfaceContainer,
            unfocusedIndicatorColor = MaterialTheme.colorScheme.surfaceContainer,
            cursorColor = MaterialTheme.colorScheme.onSurface,
        ),
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = Sizes.touchMin)
            .semantics { contentDescription = label }
            .testTag(TestIds.EXERCISES_SEARCH),
    )
}

/**
 * Filters (level + category, in a sheet; its label counts every set filter), then the quick chips in the design's
 * order: tap a chip again to clear it. Chosen chips come first, so the row scrolls back to the start whenever the
 * filters change (and when it opens with some set): a chosen chip is never left scrolled out of sight.
 */
@Composable
private fun FilterChips(
    state: ExerciseListState,
    actions: ExerciseListActions,
    onOpenFilters: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val spacing = LocalSpacing.current
    val active = state.activeFilters.size
    val plain = stringResource(R.string.exercises_filters)
    val filtersText = if (active == 0) plain else stringResource(R.string.exercises_filters_count, active)
    val filtersDescription = if (active == 0) plain else stringResource(R.string.exercises_filters_with_count, active)
    val rowState = rememberLazyListState()
    LaunchedEffect(state.filters) { rowState.animateScrollToItem(0) }
    LazyRow(
        modifier.testTag(TestIds.EXERCISES_CHIPS),
        state = rowState,
        horizontalArrangement = Arrangement.spacedBy(spacing.sm),
    ) {
        item(key = "filters") {
            FilterChip(
                selected = active > 0,
                onClick = onOpenFilters,
                label = { Text(filtersText) },
                leadingIcon = { Icon(painterResource(R.drawable.ic_tune), contentDescription = null) },
                modifier = Modifier.semantics {
                    contentDescription = filtersDescription
                }.testTag(TestIds.EXERCISES_FILTERS),
            )
        }
        items(state.quickChips, key = { it.key }) { chip ->
            val current = if (chip.kind == ChipKind.BODY_PART) state.filters.bodyPart else state.filters.equipment
            val onSelect = if (chip.kind ==
                ChipKind.BODY_PART
            ) {
                actions.onBodyPartSelected
            } else {
                actions.onEquipmentSelected
            }
            OptionChip(chip.option, current, onSelect)
        }
    }
}

/** A single-choice chip: selecting the chosen one again sends null (any). */
@Composable
internal fun OptionChip(
    option: FilterOption,
    current: String?,
    onSelect: (String?) -> Unit,
    modifier: Modifier = Modifier,
) {
    val selected = option.value == current
    FilterChip(
        selected = selected,
        onClick = { onSelect(if (selected) null else option.value) },
        label = { Text(option.label) },
        leadingIcon = if (selected) {
            { Icon(painterResource(R.drawable.ic_check), contentDescription = null) }
        } else {
            null
        },
        modifier = modifier,
    )
}

@Composable
private fun ExerciseCardItem(
    card: ExerciseCard,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val spacing = LocalSpacing.current
    val shape = RoundedCornerShape(YbTokens.Radius.md)
    Column(
        modifier
            .fillMaxWidth()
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
            .clickable(onClickLabel = stringResource(R.string.exercises_open), onClick = onClick)
            .semantics(mergeDescendants = true) { this.selected = selected }
            .testTag(TestIds.EXERCISE_CARD),
    ) {
        ExercisePhoto(card.imageUrl, contentDescription = null, Modifier.fillMaxWidth().aspectRatio(CARD_IMAGE_RATIO))
        Column(Modifier.padding(spacing.md), verticalArrangement = Arrangement.spacedBy(spacing.xs)) {
            Text(
                card.name,
                style = MaterialTheme.typography.titleMedium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Row(
                horizontalArrangement = Arrangement.spacedBy(spacing.xs),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                SplitPictogram(card.split, Sizes.iconSmall)
                Text(
                    card.subtitle,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun EmptyMessage(title: String, body: String, modifier: Modifier = Modifier, action: (() -> Unit)? = null) {
    val spacing = LocalSpacing.current
    Column(
        modifier.fillMaxWidth().padding(vertical = spacing.xl3),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(spacing.sm),
    ) {
        Text(title, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
        Text(
            body,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        action?.let {
            YbButton(
                text = stringResource(R.string.exercises_clear_filters),
                onClick = it,
                style = YbButtonStyle.TONAL,
                modifier = Modifier.testTag(TestIds.EXERCISES_CLEAR_FILTERS),
            )
        }
    }
}

// Two columns in the 360dp list pane (and on a phone); more on wider single-pane windows.
private val CardMinWidth = (YbTokens.Layout.Pane.list - YbTokens.Space.xl * 2 - YbTokens.Space.md) / 2
private const val CARD_IMAGE_RATIO = 4f / 3f

@PreviewLightDark
@Preview(name = "Font 2.0", fontScale = 2f, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun ExerciseListPreview() = YeahBuddyTheme {
    ExerciseListScreen(ExercisePreviewData.list, ExercisePreviewData.noActions, selectedId = "row")
}

@PreviewLightDark
@Preview(name = "No results, font 2.0", fontScale = 2f, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun ExerciseListNoResultsPreview() = YeahBuddyTheme {
    ExerciseListScreen(ExercisePreviewData.noResults, ExercisePreviewData.noActions)
}
