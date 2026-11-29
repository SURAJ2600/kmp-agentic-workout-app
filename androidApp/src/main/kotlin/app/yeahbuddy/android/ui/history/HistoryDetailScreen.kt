// One finished workout (s-history-detail): the split roundel, "Push day", "Tue 10 Nov · 07:12", then minutes /
// kg volume / records, the estimated calories (ⓘ = how), and each exercise with its sets as "60 kg × 12" — a record
// marked PR in accentInk (never by colour alone), warm-ups quieter with a W. "Repeat this workout" (the one orange
// button) starts a new session with the same plan; ⋯ › Delete asks first, and once the workout is gone the store
// says Closed and the screen goes back. Share and Rex's line are not in M07 (M16, M10).
package app.yeahbuddy.android.ui.history

import android.content.res.Configuration
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.tooling.preview.PreviewLightDark
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.yeahbuddy.android.R
import app.yeahbuddy.android.ui.components.YbButton
import app.yeahbuddy.android.ui.components.YbButtonStyle
import app.yeahbuddy.android.ui.theme.LocalSpacing
import app.yeahbuddy.android.ui.theme.Sizes
import app.yeahbuddy.android.ui.theme.YbColors
import app.yeahbuddy.android.ui.theme.YeahBuddyTheme
import app.yeahbuddy.android.ui.theme.generated.YbTokens
import app.yeahbuddy.android.ui.workout.SplitRoundel
import app.yeahbuddy.android.ui.workout.numeralAt
import app.yeahbuddy.history.HistoryDetail
import app.yeahbuddy.history.HistoryDetailState
import app.yeahbuddy.testing.TestIds
import kotlinx.coroutines.flow.first
import org.koin.compose.viewmodel.koinViewModel

/**
 * Shows [workoutId]; [onBack] is the top bar's back arrow (null in a side-by-side pane), [onClose] runs once the
 * workout is gone (deleted here or on another phone).
 */
@Composable
fun HistoryDetailRoute(
    workoutId: String,
    onBack: (() -> Unit)?,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: HistoryDetailViewModel = koinViewModel(key = "history-detail"),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val close by rememberUpdatedState(onClose)
    // One ViewModel for every workout: show() resets it to Loading before following [workoutId], so a Closed left
    // by the previous workout can't close this one; only a Closed after that does.
    LaunchedEffect(viewModel, workoutId) {
        viewModel.show(workoutId)
        viewModel.state.first { it == HistoryDetailState.Closed }
        close()
    }
    // Until show() runs, the state may still be the previous workout's: never draw that one.
    (state as? HistoryDetailState.Content)?.takeIf { it.detail.workoutId == workoutId }?.let { content ->
        HistoryDetailScreen(
            detail = content.detail,
            confirmingDelete = content.confirmingDelete,
            onBack = onBack,
            actions = HistoryDetailActions(
                onRepeat = viewModel::repeat,
                onDelete = viewModel::delete,
                onCancelDelete = viewModel::cancelDelete,
                onConfirmDelete = viewModel::confirmDelete,
            ),
            modifier = modifier,
        )
    }
}

@Composable
fun HistoryDetailScreen(
    detail: HistoryDetail,
    confirmingDelete: Boolean,
    onBack: (() -> Unit)?,
    actions: HistoryDetailActions,
    modifier: Modifier = Modifier,
) {
    val spacing = LocalSpacing.current
    Surface(modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(
            Modifier
                .windowInsetsPadding(
                    WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal),
                )
                .padding(horizontal = spacing.xl),
        ) {
            DetailTopBar(onBack, actions.onDelete)
            Column(
                Modifier.weight(1f).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(spacing.lg),
            ) {
                DetailHeader(detail)
                DetailStats(detail)
                detail.exercises.forEach { ExerciseLog(it) }
            }
            YbButton(
                text = stringResource(R.string.history_repeat),
                onClick = actions.onRepeat,
                style = YbButtonStyle.ACCENT,
                icon = R.drawable.ic_replay,
                modifier = Modifier.padding(vertical = spacing.md).testTag(TestIds.HISTORY_DETAIL_REPEAT),
            )
        }
    }
    if (confirmingDelete) DeleteDialog(actions.onConfirmDelete, actions.onCancelDelete)
}

/** Back (when there is somewhere to go back to) and ⋯ with Delete. */
@Composable
private fun DetailTopBar(onBack: (() -> Unit)?, onDelete: () -> Unit) {
    var menuOpen by rememberSaveable { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().heightIn(min = Sizes.touchMin), verticalAlignment = Alignment.CenterVertically) {
        onBack?.let {
            IconButton(onClick = it, modifier = Modifier.size(Sizes.touchMin)) {
                Icon(painterResource(R.drawable.ic_arrow_back), stringResource(R.string.auth_back))
            }
        }
        Spacer(Modifier.weight(1f))
        Box {
            IconButton(
                onClick = { menuOpen = true },
                modifier = Modifier.size(Sizes.touchMin).testTag(TestIds.HISTORY_DETAIL_MENU),
            ) {
                Icon(painterResource(R.drawable.ic_more_horiz), stringResource(R.string.history_more))
            }
            // A popup is its own window: AppShell's testTagsAsResourceId doesn't reach it, so it is set again here.
            DropdownMenu(
                expanded = menuOpen,
                onDismissRequest = { menuOpen = false },
                modifier = Modifier.semantics { testTagsAsResourceId = true },
            ) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.history_delete), color = MaterialTheme.colorScheme.error) },
                    leadingIcon = {
                        Icon(painterResource(R.drawable.ic_delete), null, tint = MaterialTheme.colorScheme.error)
                    },
                    onClick = {
                        menuOpen = false
                        onDelete()
                    },
                    modifier = Modifier.testTag(TestIds.HISTORY_DETAIL_DELETE),
                )
            }
        }
    }
}

@Composable
private fun DetailHeader(detail: HistoryDetail) {
    val spacing = LocalSpacing.current
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(spacing.md)) {
        SplitRoundel(detail.split, YbTokens.Space.xl6 - spacing.sm)
        Column {
            Text(
                detail.title,
                style = MaterialTheme.typography.headlineMedium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.semantics { heading() },
            )
            Text(
                dateAndTime(detail.startedAtMs),
                style = MaterialTheme.typography.bodyMedium,
                color = YbColors.textSecondary,
            )
        }
    }
}

/** 58 minutes · 8,460 kg volume · 1 record, then "18 sets · 6 exercises" and "~410 kcal estimated ⓘ". */
@Composable
private fun DetailStats(detail: HistoryDetail) {
    val spacing = LocalSpacing.current
    var showTip by rememberSaveable { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(spacing.sm)) {
        Row(horizontalArrangement = Arrangement.spacedBy(spacing.sm)) {
            StatBox(detail.duration.value, stringResource(R.string.history_minutes), Modifier.weight(1f))
            StatBox(
                detail.volume.value,
                stringResource(R.string.summary_volume, detail.volume.label),
                Modifier.weight(1f),
            )
            StatBox(
                detail.records.toString(),
                pluralStringResource(R.plurals.history_records, detail.records),
                Modifier.weight(1f),
                valueColor = if (detail.records > 0) YbColors.accentInk else YbColors.text,
            )
        }
        Text(detail.counts.text, style = MaterialTheme.typography.bodyMedium, color = YbColors.textSecondary)
        detail.calories?.let { calories ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    stringResource(R.string.history_calories, calories.value, calories.label),
                    style = MaterialTheme.typography.bodyMedium,
                    color = YbColors.textSecondary,
                )
                IconButton(onClick = { showTip = !showTip }, modifier = Modifier.size(Sizes.touchMin)) {
                    Icon(
                        painterResource(R.drawable.ic_info),
                        contentDescription = stringResource(R.string.today_calories_info),
                        tint = YbColors.textSecondary,
                        modifier = Modifier.size(spacing.lg),
                    )
                }
            }
            if (showTip) {
                Text(detail.caloriesTip, style = MaterialTheme.typography.bodySmall, color = YbColors.textSecondary)
            }
        }
    }
}

@Composable
private fun StatBox(value: String, label: String, modifier: Modifier = Modifier, valueColor: Color = YbColors.text) {
    Surface(modifier, shape = MaterialTheme.shapes.small, color = MaterialTheme.colorScheme.surfaceContainer) {
        Column(
            Modifier
                .semantics(mergeDescendants = true) {}
                .padding(
                    horizontal = LocalSpacing.current.md,
                    vertical =
                    LocalSpacing.current.sm + LocalSpacing.current.xxs,
                ),
        ) {
            Text(value, style = numeralAt(MaterialTheme.typography.headlineMedium), color = valueColor)
            Text(label, style = MaterialTheme.typography.bodySmall, color = YbColors.textTertiary)
        }
    }
}

@Composable
private fun DeleteDialog(onConfirm: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.semantics { testTagsAsResourceId = true }, // a dialog is its own window too
        title = { Text(stringResource(R.string.history_delete_title)) },
        text = { Text(stringResource(R.string.history_delete_body)) },
        confirmButton = {
            TextButton(onClick = onConfirm, modifier = Modifier.testTag(TestIds.HISTORY_DELETE_CONFIRM)) {
                Text(stringResource(R.string.history_delete), color = MaterialTheme.colorScheme.error)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.history_delete_cancel), color = MaterialTheme.colorScheme.onSurface)
            }
        },
    )
}

@PreviewLightDark
@Preview(name = "Font 2.0", fontScale = 2f, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun HistoryDetailPreview() = YeahBuddyTheme {
    HistoryDetailScreen(HistoryPreviewData.detail, confirmingDelete = false, onBack = {}, HistoryDetailActions.None)
}

@Preview(name = "Delete?", uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun HistoryDeletePreview() = YeahBuddyTheme {
    HistoryDetailScreen(HistoryPreviewData.detail, confirmingDelete = true, onBack = null, HistoryDetailActions.None)
}
