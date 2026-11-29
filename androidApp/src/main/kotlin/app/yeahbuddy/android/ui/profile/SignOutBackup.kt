// M06, Profile › Account: what sync adds to the screen. The "Last backed up 5 minutes ago" line under the account
// (or "Backing up…", or "Not backed up yet — you're offline"), the "Backing up…" spinner that replaces Sign out while
// the one backup before signing out runs, the dialog when something would be lost (D1), and the one for a workout in
// progress ("You have a workout in progress." [Finish and sign out] [Cancel]).
package app.yeahbuddy.android.ui.profile

import android.content.res.Configuration
import android.icu.text.DisplayContext
import android.icu.text.RelativeDateTimeFormatter
import android.icu.text.RelativeDateTimeFormatter.RelativeUnit
import android.icu.util.ULocale
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.AlertDialogDefaults
import androidx.compose.material3.BasicAlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.tooling.preview.PreviewLightDark
import app.yeahbuddy.android.R
import app.yeahbuddy.android.ui.components.YbTextButton
import app.yeahbuddy.android.ui.theme.LocalSpacing
import app.yeahbuddy.android.ui.theme.Sizes
import app.yeahbuddy.android.ui.theme.YeahBuddyTheme
import app.yeahbuddy.android.ui.theme.generated.YbTokens
import app.yeahbuddy.testing.TestIds
import kotlinx.coroutines.delay
import java.util.Locale
import kotlin.time.Clock
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

/** The backup line under the account; nothing for [BackupLine.Hidden]. The time ago is refreshed every minute. */
@Composable
fun BackupLineText(line: BackupLine, modifier: Modifier = Modifier, clock: Clock = Clock.System) {
    if (line == BackupLine.Hidden) return
    var now by remember(line) { mutableStateOf(clock.now()) }
    if (line is BackupLine.LastBackedUp) {
        LaunchedEffect(line) {
            while (true) {
                delay(1.minutes)
                now = clock.now()
            }
        }
    }
    val text = when (line) {
        BackupLine.Hidden, BackupLine.BackingUp -> stringResource(R.string.sync_backing_up)

        BackupLine.Offline -> stringResource(R.string.account_backup_offline)

        is BackupLine.LastBackedUp -> timeAgo(line.at, now, LocalConfiguration.current.locales[0])
            ?.let { stringResource(R.string.account_last_backup, it) }
            ?: stringResource(R.string.account_last_backup_just_now)
    }
    Text(
        text,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = modifier.testTag(TestIds.ACCOUNT_LAST_BACKUP),
    )
}

/**
 * "5 minutes ago", "3 hours ago", "2 days ago", in the phone's language (ICU, like the system's own text); null under
 * a minute, where the line says "just now" instead of the system's "now".
 */
internal fun timeAgo(at: Instant, now: Instant, locale: Locale): String? {
    val ago = now - at // negative when the phone clock moved back
    if (ago < 1.minutes) return null
    val formatter = RelativeDateTimeFormatter.getInstance(
        ULocale.forLocale(locale),
        null,
        RelativeDateTimeFormatter.Style.LONG,
        DisplayContext.CAPITALIZATION_FOR_MIDDLE_OF_SENTENCE,
    )
    val last = RelativeDateTimeFormatter.Direction.LAST
    return when {
        ago < 1.hours -> formatter.format(ago.inWholeMinutes.toDouble(), last, RelativeUnit.MINUTES)
        ago < 1.days -> formatter.format(ago.inWholeHours.toDouble(), last, RelativeUnit.HOURS)
        else -> formatter.format(ago.inWholeDays.toDouble(), last, RelativeUnit.DAYS)
    }
}

/** Replaces Sign out while the backup before signing out runs; TalkBack reads it when it appears. */
@Composable
fun SignOutProgress(modifier: Modifier = Modifier) {
    Row(
        modifier.fillMaxWidth().heightIn(min = Sizes.buttonSecondary).testTag(TestIds.SIGN_OUT_PROGRESS)
            .semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
        horizontalArrangement = Arrangement.spacedBy(LocalSpacing.current.sm, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CircularProgressIndicator(
            modifier = Modifier.size(Sizes.iconSmall),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            strokeWidth = YbTokens.Border.strong,
        )
        Text(stringResource(R.string.sync_backing_up), style = MaterialTheme.typography.labelLarge)
    }
}

/**
 * D1: "2 workouts aren't backed up yet." (or "Some changes…" when [workouts] is 0) with its three buttons.
 * [finishesWorkout]: a workout is in progress, so the body adds "Your workout in progress will be finished first."
 */
@Composable
fun SignOutUnsyncedDialog(
    workouts: Int,
    actions: SignOutBackupActions,
    modifier: Modifier = Modifier,
    finishesWorkout: Boolean = false,
) = SignOutDialogFrame(TestIds.SIGN_OUT_UNSYNCED_DIALOG, actions.onCancel, modifier) {
    SignOutUnsyncedContent(workouts, actions, finishesWorkout)
}

/** Everything is backed up but a workout is being logged: "You have a workout in progress." */
@Composable
fun SignOutWorkoutDialog(actions: SignOutBackupActions, modifier: Modifier = Modifier) =
    SignOutDialogFrame(TestIds.SIGN_OUT_WORKOUT_DIALOG, actions.onCancel, modifier) { SignOutWorkoutContent(actions) }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SignOutDialogFrame(
    tag: String,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    BasicAlertDialog(
        onDismissRequest = onCancel,
        // The dialog is its own window: Maestro needs the test-tag switch here too.
        modifier = modifier.semantics { testTagsAsResourceId = true },
    ) {
        Surface(
            shape = AlertDialogDefaults.shape,
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            tonalElevation = AlertDialogDefaults.TonalElevation,
            modifier = Modifier.testTag(tag),
            content = content,
        )
    }
}

@Composable
private fun SignOutWorkoutContent(actions: SignOutBackupActions) {
    val spacing = LocalSpacing.current
    Column(Modifier.padding(spacing.xl2), verticalArrangement = Arrangement.spacedBy(spacing.lg)) {
        DialogTitle(stringResource(R.string.sign_out_workout_title))
        DialogBody(stringResource(R.string.sign_out_workout_body))
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.End) {
            YbTextButton(
                onClick = actions.onFinishWorkout,
                modifier = Modifier.testTag(TestIds.SIGN_OUT_FINISH_WORKOUT),
            ) {
                Text(stringResource(R.string.sign_out_finish_workout))
            }
            YbTextButton(onClick = actions.onCancel, modifier = Modifier.testTag(TestIds.SIGN_OUT_CANCEL)) {
                Text(stringResource(R.string.sign_out_cancel))
            }
        }
    }
}

@Composable
private fun DialogTitle(text: String) = Text(
    text,
    style = MaterialTheme.typography.headlineSmall,
    modifier = Modifier.semantics { heading() },
)

@Composable
private fun DialogBody(text: String) =
    Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)

@Composable
private fun SignOutUnsyncedContent(workouts: Int, actions: SignOutBackupActions, finishesWorkout: Boolean) {
    val spacing = LocalSpacing.current
    Column(Modifier.padding(spacing.xl2), verticalArrangement = Arrangement.spacedBy(spacing.lg)) {
        DialogTitle(
            if (workouts > 0) {
                pluralStringResource(R.plurals.sign_out_unsynced_title, workouts, workouts)
            } else {
                stringResource(R.string.sign_out_unsynced_changes_title)
            },
        )
        DialogBody(stringResource(R.string.sign_out_unsynced_body))
        if (finishesWorkout) DialogBody(stringResource(R.string.sign_out_unsynced_finishes_workout))
        // Three actions don't fit side by side: stacked, end-aligned, the safe one last (nearest the thumb).
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.End) {
            YbTextButton(onClick = actions.onRetry, modifier = Modifier.testTag(TestIds.SIGN_OUT_RETRY_BACKUP)) {
                Text(stringResource(R.string.sign_out_retry_backup))
            }
            YbTextButton(onClick = actions.onDelete, modifier = Modifier.testTag(TestIds.SIGN_OUT_DELETE)) {
                Text(stringResource(R.string.sign_out_delete), color = MaterialTheme.colorScheme.error)
            }
            YbTextButton(onClick = actions.onCancel, modifier = Modifier.testTag(TestIds.SIGN_OUT_CANCEL)) {
                Text(stringResource(R.string.sign_out_cancel))
            }
        }
    }
}

@PreviewLightDark
@Preview(name = "Font 2.0", fontScale = 2f, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun SignOutUnsyncedPreview() = YeahBuddyTheme {
    Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh) {
        SignOutUnsyncedContent(workouts = 2, actions = SignOutBackupActions.None, finishesWorkout = true)
    }
}

@PreviewLightDark
@Preview(name = "Font 2.0", fontScale = 2f, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun SignOutWorkoutPreview() = YeahBuddyTheme {
    Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh) {
        SignOutWorkoutContent(actions = SignOutBackupActions.None)
    }
}

@PreviewLightDark
@Preview(name = "Font 2.0", fontScale = 2f, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun SignOutProgressPreview() = YeahBuddyTheme {
    Surface { SignOutProgress() }
}
