// The Today tab (s-today, s-android-today; s-ad-today on expanded windows; s-states when nothing is logged yet).
// TodayRoute gets the ViewModel (Koin) and collects its state; TodayScreen is pure UI (state in, actions out), so
// previews and tests drive it with plain values.
// Phone: the date and "Today", Last 7 days (strip + stats line), the Today card, Muscle balance, History. Expanded
// (≥ 840dp): two columns — the date, the Today card and the week on the left; balance and History on the right.
// The dev server card (M01) sits at the very bottom, in dev and staging builds only.
package app.yeahbuddy.android.ui.today

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.adaptive.currentWindowAdaptiveInfo
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.tooling.preview.PreviewLightDark
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.window.core.layout.WindowSizeClass
import app.yeahbuddy.android.R
import app.yeahbuddy.android.ui.components.YbScreenColumn
import app.yeahbuddy.android.ui.components.YbTextButton
import app.yeahbuddy.android.ui.history.longDate
import app.yeahbuddy.android.ui.theme.LocalSpacing
import app.yeahbuddy.android.ui.theme.YbColors
import app.yeahbuddy.android.ui.theme.YeahBuddyTheme
import app.yeahbuddy.android.ui.theme.generated.YbTokens
import app.yeahbuddy.config.AppEnvironment
import app.yeahbuddy.testing.TestIds
import app.yeahbuddy.today.ConnectionProblem
import app.yeahbuddy.today.ServerStatus
import app.yeahbuddy.today.TodayState
import org.koin.compose.koinInject
import org.koin.compose.viewmodel.koinViewModel

@Composable
fun TodayRoute(
    onBrowsePrograms: () -> Unit,
    onOpenHistory: () -> Unit,
    onOpenWorkout: (String) -> Unit,
    onOpenMuscleMap: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: TodayViewModel = koinViewModel(),
    environment: AppEnvironment = koinInject(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    // Back from the background (or another screen): the store rolls the 7-day window if midnight passed meanwhile.
    LifecycleResumeEffect(viewModel) {
        viewModel.onResume()
        onPauseOrDispose {}
    }
    TodayScreen(
        state = state,
        actions = TodayActions(
            onStart = viewModel::startSuggested,
            onRefresh = viewModel::refresh,
            onOpenHistory = onOpenHistory,
            onOpenWorkout = onOpenWorkout,
            onOpenMuscleMap = onOpenMuscleMap,
            onBrowsePrograms = onBrowsePrograms,
        ),
        showServerCard = environment.showsServerVersion,
        modifier = modifier,
    )
}

/** [twoColumns] defaults to the window being expanded (s-ad-today); tests set it. */
@Composable
fun TodayScreen(
    state: TodayState,
    actions: TodayActions,
    showServerCard: Boolean,
    modifier: Modifier = Modifier,
    twoColumns: Boolean = isExpandedWindow(),
) {
    val spacing = LocalSpacing.current
    YbScreenColumn(gap = spacing.xl2, modifier = modifier.testTag(TestIds.TODAY_SCREEN), scrollable = true) {
        if (twoColumns) {
            Row(horizontalArrangement = Arrangement.spacedBy(spacing.xl2)) {
                Column(
                    Modifier.width(YbTokens.Layout.Pane.list),
                    verticalArrangement = Arrangement.spacedBy(spacing.xl2),
                ) {
                    DateHeader(state)
                    PlanCard(state, actions)
                    WeekSection(state)
                }
                Column(
                    Modifier.weight(1f).padding(top = YbTokens.Space.xl6 + spacing.sm),
                    verticalArrangement = Arrangement.spacedBy(spacing.xl2),
                ) {
                    Dashboard(state, actions)
                }
            }
        } else {
            DateHeader(state)
            WeekSection(state)
            PlanCard(state, actions)
            Dashboard(state, actions)
        }
        if (showServerCard) ServerCard(state.server, actions.onRefresh)
    }
}

/** Balance + History, or the empty state when nothing is logged yet. */
@Composable
private fun Dashboard(state: TodayState, actions: TodayActions) {
    when {
        state.loading -> Unit

        state.isEmpty -> EmptyHistory(actions.onBrowsePrograms)

        else -> {
            MuscleBalanceCard(state.balance, state.figure, actions.onOpenMuscleMap)
            if (state.recent.isNotEmpty()) RecentHistory(state.recent, actions.onOpenHistory, actions.onOpenWorkout)
        }
    }
}

@Composable
private fun DateHeader(state: TodayState) {
    Column {
        state.date?.let {
            Text(longDate(it), style = MaterialTheme.typography.bodySmall, color = YbColors.textSecondary)
        }
        Text(
            stringResource(R.string.today_title),
            style = MaterialTheme.typography.headlineLarge,
            modifier = Modifier.semantics { heading() },
        )
    }
}

@Composable
private fun PlanCard(state: TodayState, actions: TodayActions) {
    state.suggestion?.let { TodayPlanCard(it, actions.onStart) }
}

/** "Last 7 days", the strip and the stats line; nothing while loading or before the first workout. */
@Composable
private fun WeekSection(state: TodayState) {
    val stats = state.stats
    if (state.loading || state.isEmpty || stats == null) return
    Column(verticalArrangement = Arrangement.spacedBy(LocalSpacing.current.sm)) {
        SectionHeader(stringResource(R.string.today_last_7_days))
        WeekStrip(state.week)
        StatsLine(stats)
    }
}

@Composable
private fun isExpandedWindow(): Boolean = currentWindowAdaptiveInfo().windowSizeClass
    .isWidthAtLeastBreakpoint(WindowSizeClass.WIDTH_DP_EXPANDED_LOWER_BOUND)

@Composable
private fun ServerCard(server: ServerStatus, onRefresh: () -> Unit, modifier: Modifier = Modifier) {
    val spacing = LocalSpacing.current
    Card(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
    ) {
        Column(Modifier.padding(spacing.lg), verticalArrangement = Arrangement.spacedBy(spacing.sm)) {
            Text(
                stringResource(R.string.today_server_title),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.semantics { heading() },
            )
            Text(
                server.label(),
                style = MaterialTheme.typography.bodyLarge,
                modifier = Modifier.testTag(TestIds.TODAY_SERVER_STATUS),
            )
            if (server is ServerStatus.Online) {
                Text(
                    stringResource(R.string.today_min_android_version, server.minAndroid),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                // Debug aid, dev and staging builds only: the store leaves it null in prod (decision 1).
                server.serverVersion?.let { version ->
                    Row(horizontalArrangement = Arrangement.spacedBy(spacing.sm)) {
                        Text(
                            stringResource(R.string.today_server_version_label),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Text(
                            version,
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.testTag(TestIds.TODAY_SERVER_VERSION),
                        )
                    }
                }
            }
            YbTextButton(onClick = onRefresh, modifier = Modifier.testTag(TestIds.TODAY_REFRESH)) {
                Text(stringResource(R.string.today_refresh))
            }
        }
    }
}

@Composable
private fun ServerStatus.label(): String = stringResource(
    when (this) {
        ServerStatus.Loading -> R.string.today_server_checking

        is ServerStatus.Online -> R.string.today_server_online

        is ServerStatus.Offline -> when (problem) {
            ConnectionProblem.NO_CONNECTION -> R.string.today_server_offline_no_connection
            ConnectionProblem.SERVER_ERROR -> R.string.today_server_offline_server_error
            ConnectionProblem.UNEXPECTED -> R.string.today_server_offline_unexpected
        }
    },
)

@PreviewLightDark
@Preview(name = "Font 2.0", fontScale = 2f)
@Composable
private fun TodayPreview() = YeahBuddyTheme {
    TodayScreen(TodayPreviewData.content, TodayActions.None, showServerCard = true, twoColumns = false)
}

@Preview(name = "Expanded", widthDp = 900, heightDp = 840)
@Composable
private fun TodayExpandedPreview() = YeahBuddyTheme(darkTheme = true) {
    TodayScreen(TodayPreviewData.content, TodayActions.None, showServerCard = false, twoColumns = true)
}

@PreviewLightDark
@Preview(name = "Empty, font 1.5", fontScale = 1.5f)
@Composable
private fun TodayEmptyPreview() = YeahBuddyTheme {
    TodayScreen(TodayPreviewData.empty, TodayActions.None, showServerCard = false, twoColumns = false)
}

@Preview(name = "Offline server")
@Composable
private fun TodayOfflinePreview() = YeahBuddyTheme(darkTheme = true) {
    TodayScreen(
        TodayPreviewData.empty.copy(server = ServerStatus.Offline(ConnectionProblem.NO_CONNECTION)),
        TodayActions.None,
        showServerCard = true,
        twoColumns = false,
    )
}
