// "Finish workout?" (s-finish): shown when Finish is tapped with work left. It says exactly what will be lost
// ("2 sets of hammer curl aren't logged and won't be saved"), shows time / sets / volume, and offers Finish workout
// (orange: it completes something), Keep going, and Discard workout (red text + a second confirm). With nothing
// logged it becomes "Discard empty workout?" — no orange, since nothing would be saved. The copy comes from the
// shared FinishConfirm; this file only lays it out.
package app.yeahbuddy.android.ui.workout

import android.content.res.Configuration
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.tooling.preview.PreviewLightDark
import app.yeahbuddy.android.R
import app.yeahbuddy.android.ui.components.YbButton
import app.yeahbuddy.android.ui.components.YbButtonStyle
import app.yeahbuddy.android.ui.theme.LocalSpacing
import app.yeahbuddy.android.ui.theme.Sizes
import app.yeahbuddy.android.ui.theme.YbColors
import app.yeahbuddy.android.ui.theme.YeahBuddyTheme
import app.yeahbuddy.android.ui.theme.generated.YbTokens
import app.yeahbuddy.testing.TestIds
import app.yeahbuddy.workout.FinishConfirm

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FinishSheet(confirm: FinishConfirm, onFinish: () -> Unit, onDiscard: () -> Unit, onDismiss: () -> Unit) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = Modifier.semantics { testTagsAsResourceId = true },
    ) {
        FinishContent(
            confirm = confirm,
            onFinish = {
                onFinish()
                onDismiss()
            },
            onKeepGoing = onDismiss,
            onDiscard = {
                onDiscard()
                onDismiss()
            },
        )
    }
}

/** The sheet's inside, separate so tests and previews can show it without the sheet window. */
@Composable
internal fun FinishContent(
    confirm: FinishConfirm,
    onFinish: () -> Unit,
    onKeepGoing: () -> Unit,
    onDiscard: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val spacing = LocalSpacing.current
    var askDiscard by rememberSaveable { mutableStateOf(false) }
    Column(
        modifier
            .fillMaxWidth()
            .padding(start = spacing.xl, end = spacing.xl, bottom = spacing.xl)
            .testTag(TestIds.FINISH_SHEET),
    ) {
        Text(
            stringResource(if (confirm.discards) R.string.finish_discard_title else R.string.finish_title),
            style = MaterialTheme.typography.titleLarge,
            modifier = Modifier.semantics { heading() },
        )
        Text(
            if (confirm.discards) {
                stringResource(R.string.finish_discard_body)
            } else {
                listOfNotNull(confirm.exercisesDone, confirm.lost).joinToString(" ")
            },
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = spacing.sm, bottom = spacing.lg),
        )
        if (!confirm.discards) FinishStats(confirm)
        Column(Modifier.padding(top = spacing.xl2), verticalArrangement = Arrangement.spacedBy(spacing.sm)) {
            if (!confirm.discards) {
                YbButton(
                    text = stringResource(R.string.finish_confirm),
                    onClick = onFinish,
                    style = YbButtonStyle.ACCENT,
                    icon = R.drawable.ic_flag,
                    modifier = Modifier.testTag(TestIds.FINISH_CONFIRM),
                )
            }
            KeepGoingButton(onKeepGoing)
            // An empty workout: this sheet already is the confirm, so Discard acts at once (the store finishes =
            // discards it). Otherwise sets would be thrown away, so it asks once more.
            DiscardTextButton(onClick = { if (confirm.discards) onFinish() else askDiscard = true })
        }
    }
    if (askDiscard) {
        DiscardConfirmDialog(
            onConfirm = {
                askDiscard = false
                onDiscard()
            },
            onDismiss = { askDiscard = false },
        )
    }
}

/** time · sets · kg: three numeral cells on the surface colour. */
@Composable
private fun FinishStats(confirm: FinishConfirm) {
    Row(horizontalArrangement = Arrangement.spacedBy(LocalSpacing.current.sm)) {
        StatCell(confirm.elapsed, stringResource(R.string.finish_stat_time))
        StatCell(confirm.sets.value, confirm.sets.label)
        StatCell(confirm.volume.value, confirm.volume.label)
    }
}

@Composable
private fun RowScope.StatCell(value: String, label: String) {
    Surface(
        modifier = Modifier.weight(1f),
        color = MaterialTheme.colorScheme.surfaceContainer,
        shape = RoundedCornerShape(YbTokens.Radius.sm),
    ) {
        Column(Modifier.padding(horizontal = LocalSpacing.current.lg, vertical = LocalSpacing.current.md)) {
            Text(value, style = numeralAt(MaterialTheme.typography.headlineSmall))
            Text(label, style = MaterialTheme.typography.bodySmall, color = YbColors.textTertiary)
        }
    }
}

/** Tonal on the surface colour: the sheet itself is surfaceRaised, so the usual tonal fill would vanish. */
@Composable
private fun KeepGoingButton(onClick: () -> Unit) {
    FilledTonalButton(
        onClick = onClick,
        shape = RoundedCornerShape(YbTokens.Radius.md),
        colors = ButtonDefaults.filledTonalButtonColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
            contentColor = MaterialTheme.colorScheme.onSurface,
        ),
        modifier = Modifier.fillMaxWidth().heightIn(min = Sizes.buttonSecondary).testTag(TestIds.FINISH_KEEP_GOING),
    ) { Text(stringResource(R.string.finish_keep_going), style = MaterialTheme.typography.labelLarge) }
}

@Composable
private fun DiscardTextButton(onClick: () -> Unit) {
    TextButton(
        onClick = onClick,
        colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
        modifier = Modifier.fillMaxWidth().heightIn(min = Sizes.touchMin).testTag(TestIds.FINISH_DISCARD),
    ) {
        Icon(
            painterResource(R.drawable.ic_delete),
            contentDescription = null,
            Modifier.padding(end = LocalSpacing.current.sm),
        )
        Text(stringResource(R.string.finish_discard), style = MaterialTheme.typography.labelLarge)
    }
}

@Composable
private fun DiscardConfirmDialog(onConfirm: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.semantics { testTagsAsResourceId = true },
        title = { Text(stringResource(R.string.discard_confirm_title)) },
        text = { Text(stringResource(R.string.discard_confirm_body)) },
        confirmButton = {
            TextButton(onClick = onConfirm, modifier = Modifier.testTag(TestIds.DISCARD_CONFIRM)) {
                Text(stringResource(R.string.discard_confirm), color = MaterialTheme.colorScheme.error)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.session_cancel), color = MaterialTheme.colorScheme.onSurface)
            }
        },
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
    )
}

@PreviewLightDark
@Preview(name = "Font 2.0", fontScale = 2f, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun FinishContentPreview() = YeahBuddyTheme {
    Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh) {
        FinishContent(WorkoutPreviewData.finishConfirm, onFinish = {}, onKeepGoing = {}, onDiscard = {})
    }
}

@Preview(name = "Empty workout", uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun FinishEmptyPreview() = YeahBuddyTheme {
    Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh) {
        FinishContent(WorkoutPreviewData.finishEmpty, onFinish = {}, onKeepGoing = {}, onDiscard = {})
    }
}
