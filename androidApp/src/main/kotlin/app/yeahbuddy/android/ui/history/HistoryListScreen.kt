// The full History (Today › See all): every finished workout, newest first, under a month header ("November 2026",
// formatted on the phone). It is a lazy list that asks the store for 30 more when the user scrolls near the end, so
// years of history never load at once. Nothing logged yet → the same empty state as Today (s-states).
package app.yeahbuddy.android.ui.history

import android.content.res.Configuration
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.tooling.preview.Preview
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.yeahbuddy.android.R
import app.yeahbuddy.android.ui.components.YbListDivider
import app.yeahbuddy.android.ui.components.YbTopBar
import app.yeahbuddy.android.ui.theme.LocalSpacing
import app.yeahbuddy.android.ui.theme.YbColors
import app.yeahbuddy.android.ui.theme.YeahBuddyTheme
import app.yeahbuddy.android.ui.theme.generated.YbTokens
import app.yeahbuddy.android.ui.today.EmptyHistory
import app.yeahbuddy.history.HistoryEntry
import app.yeahbuddy.history.HistoryState
import app.yeahbuddy.testing.TestIds
import org.koin.compose.viewmodel.koinViewModel

@Composable
fun HistoryListRoute(
    onBack: () -> Unit,
    onOpenWorkout: (String) -> Unit,
    onBrowsePrograms: () -> Unit,
    modifier: Modifier = Modifier,
    selectedId: String? = null,
    viewModel: HistoryViewModel = koinViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    HistoryListScreen(
        state = state,
        onBack = onBack,
        onOpenWorkout = onOpenWorkout,
        onLoadMore = viewModel::loadMore,
        onBrowsePrograms = onBrowsePrograms,
        modifier = modifier,
        selectedId = selectedId,
    )
}

/** [selectedId] marks the workout open in the side pane on a wide window. */
@Composable
fun HistoryListScreen(
    state: HistoryState,
    onBack: () -> Unit,
    onOpenWorkout: (String) -> Unit,
    onLoadMore: () -> Unit,
    onBrowsePrograms: () -> Unit,
    modifier: Modifier = Modifier,
    selectedId: String? = null,
) {
    val spacing = LocalSpacing.current
    Surface(modifier.fillMaxSize().testTag(TestIds.HISTORY_LIST), color = MaterialTheme.colorScheme.background) {
        Column(
            Modifier
                .windowInsetsPadding(
                    WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal),
                )
                .padding(horizontal = spacing.xl),
        ) {
            YbTopBar(stringResource(R.string.today_history), onBack = onBack, centred = false)
            when {
                state.loading -> Unit
                state.isEmpty -> EmptyHistory(onBrowsePrograms, showHeader = false)
                else -> MonthList(state, onOpenWorkout, onLoadMore, selectedId)
            }
        }
    }
}

@Composable
private fun MonthList(
    state: HistoryState,
    onOpenWorkout: (String) -> Unit,
    onLoadMore: () -> Unit,
    selectedId: String?,
) {
    val spacing = LocalSpacing.current
    val listState = rememberLazyListState()
    val loadMore by rememberUpdatedState(onLoadMore)
    val nearEnd by remember {
        derivedStateOf {
            val info = listState.layoutInfo
            (info.visibleItemsInfo.lastOrNull()?.index ?: 0) >= info.totalItemsCount - LOAD_MORE_MARGIN
        }
    }
    val rows = state.months.sumOf { it.entries.size }
    // Re-checked after each page arrives (rows changes), so a short page on a tall screen keeps loading.
    LaunchedEffect(nearEnd, state.canLoadMore, rows) { if (nearEnd && state.canLoadMore) loadMore() }

    LazyColumn(state = listState, contentPadding = PaddingValues(bottom = spacing.xl2)) {
        state.months.forEach { month ->
            item(key = "month-${month.year}-${month.month}", contentType = "month") {
                Text(
                    monthLabel(month.year, month.month),
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier
                        .padding(top = spacing.xl2, bottom = spacing.sm)
                        .semantics { heading() },
                )
            }
            val last = month.entries.lastIndex
            itemsIndexed(
                items = month.entries,
                key = { _, entry -> entry.workoutId },
                contentType = { _, _ -> "row" },
            ) { index, entry ->
                MonthRow(entry, index == 0, index == last, entry.workoutId == selectedId, onOpenWorkout)
            }
        }
    }
}

/** A row on its month's rounded surface: the first rounds its top, the last its bottom, hairlines between. */
@Composable
private fun MonthRow(entry: HistoryEntry, first: Boolean, last: Boolean, selected: Boolean, onOpen: (String) -> Unit) {
    val radius = YbTokens.Radius.md
    val shape = RoundedCornerShape(
        topStart = if (first) radius else YbTokens.Radius.none,
        topEnd = if (first) radius else YbTokens.Radius.none,
        bottomStart = if (last) radius else YbTokens.Radius.none,
        bottomEnd = if (last) radius else YbTokens.Radius.none,
    )
    val background = if (selected) YbColors.surfaceRaised else MaterialTheme.colorScheme.surfaceContainer
    Column(Modifier.clip(shape).background(background).semantics { this.selected = selected }) {
        if (!first) YbListDivider()
        HistoryRow(entry, TestIds.HISTORY_ROW, onOpen)
    }
}

/** Ask for the next page when the last visible row is this close to the end. */
private const val LOAD_MORE_MARGIN = 5

@Preview(name = "History", uiMode = Configuration.UI_MODE_NIGHT_YES)
@Preview(name = "History, light")
@Composable
private fun HistoryListPreview() = YeahBuddyTheme {
    HistoryListScreen(HistoryPreviewData.list, onBack = {}, onOpenWorkout = {}, onLoadMore = {}, onBrowsePrograms = {})
}

@Preview(name = "Empty", uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun HistoryEmptyPreview() = YeahBuddyTheme {
    HistoryListScreen(
        HistoryState(loading = false, isEmpty = true),
        onBack = {},
        onOpenWorkout = {},
        onLoadMore = {},
        onBrowsePrograms = {},
    )
}
