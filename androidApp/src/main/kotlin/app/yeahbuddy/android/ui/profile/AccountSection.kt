// Profile › Account, the sign-in parts of s-account: who is signed in and how, "Save your progress" for guests, and
// Sign out. Signing out as a guest warns that the phone's workouts will be lost. Dev builds also show the Firebase
// user id, which the E2E flows read to prove linking kept the same UID.
// M06: "Last backed up …" under the account, and Sign out backs up first (spinner, then a dialog if something would
// be lost: SignOutBackup.kt).
package app.yeahbuddy.android.ui.profile

import android.content.res.Configuration
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.tooling.preview.PreviewLightDark
import app.yeahbuddy.android.R
import app.yeahbuddy.android.ui.components.YbButton
import app.yeahbuddy.android.ui.components.YbButtonStyle
import app.yeahbuddy.android.ui.components.YbTextButton
import app.yeahbuddy.android.ui.theme.LocalSpacing
import app.yeahbuddy.android.ui.theme.Sizes
import app.yeahbuddy.android.ui.theme.YeahBuddyTheme
import app.yeahbuddy.android.ui.theme.generated.YbTokens
import app.yeahbuddy.model.account.AuthProvider
import app.yeahbuddy.session.SessionState
import app.yeahbuddy.testing.TestIds

/** The "Signed in" group of s-account, and "Save your progress" for a guest. [showUid]: dev builds only. */
@Composable
fun AccountSection(
    account: SessionState.Ready,
    showUid: Boolean,
    onSaveProgress: () -> Unit,
    modifier: Modifier = Modifier,
    backupLine: BackupLine = BackupLine.Hidden,
) {
    val spacing = LocalSpacing.current
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(spacing.sm)) {
        Text(
            stringResource(R.string.account_section),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(start = spacing.lg).semantics { heading() },
        )
        Card(
            shape = RoundedCornerShape(YbTokens.Radius.md),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        ) {
            AccountRow(
                stringResource(R.string.account_signed_in_as),
                account.email ?: stringResource(R.string.account_guest),
                TestIds.ACCOUNT_SIGNED_IN_AS,
            )
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            AccountRow(
                stringResource(R.string.account_signed_in_with),
                providerLabel(account),
                TestIds.ACCOUNT_PROVIDER,
            )
            if (showUid) {
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                AccountRow(
                    stringResource(R.string.account_uid),
                    account.uid ?: stringResource(R.string.account_uid_pending),
                    TestIds.ACCOUNT_UID,
                )
            }
        }
        BackupLineText(backupLine, Modifier.padding(horizontal = spacing.lg))
        if (account.isGuest) {
            YbButton(
                text = stringResource(R.string.account_save_progress),
                onClick = onSaveProgress,
                modifier = Modifier.padding(top = spacing.sm).testTag(TestIds.ACCOUNT_SAVE_PROGRESS),
            )
        }
    }
}

/**
 * Sign out (s-account's last button), asking first; a guest is warned the phone's workouts will be lost. M06: after
 * [onSignOut] the button shows [backup]: "Backing up…", then the dialog when something isn't backed up, or when a
 * workout is in progress.
 */
@Composable
fun SignOutButton(
    isGuest: Boolean,
    onSignOut: () -> Unit,
    modifier: Modifier = Modifier,
    backup: SignOutUi = SignOutUi.Idle,
    backupActions: SignOutBackupActions = SignOutBackupActions.None,
) {
    var confirmSignOut by rememberSaveable { mutableStateOf(false) }
    if (backup == SignOutUi.BackingUp) {
        SignOutProgress(modifier)
    } else {
        YbButton(
            text = stringResource(R.string.account_sign_out),
            onClick = { confirmSignOut = true },
            style = YbButtonStyle.TONAL,
            modifier = modifier.testTag(TestIds.ACCOUNT_SIGN_OUT),
        )
    }
    if (confirmSignOut) {
        SignOutDialog(
            isGuest = isGuest,
            onConfirm = {
                confirmSignOut = false
                onSignOut()
            },
            onCancel = { confirmSignOut = false },
        )
    }
    if (backup is SignOutUi.NotBackedUp) {
        SignOutUnsyncedDialog(backup.workouts, backupActions, finishesWorkout = backup.finishesWorkout)
    }
    if (backup == SignOutUi.WorkoutInProgress) SignOutWorkoutDialog(backupActions)
}

/** Label on the left, value on the right (the value carries the test tag, so E2E reads just the value). */
@Composable
private fun AccountRow(label: String, value: String, valueTag: String, modifier: Modifier = Modifier) {
    val spacing = LocalSpacing.current
    Row(
        modifier.fillMaxWidth().heightIn(min = Sizes.touchMin).padding(horizontal = spacing.lg, vertical = spacing.md),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(spacing.md),
    ) {
        Text(label, style = MaterialTheme.typography.bodyLarge)
        Text(
            value,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.End,
            modifier = Modifier.weight(1f).testTag(valueTag),
        )
    }
}

@Composable
private fun providerLabel(account: SessionState.Ready): String = stringResource(
    when (account.provider) {
        AuthProvider.ANONYMOUS -> R.string.account_provider_none
        AuthProvider.GOOGLE -> R.string.auth_provider_google
        AuthProvider.APPLE -> R.string.auth_provider_apple
        AuthProvider.PASSWORD -> R.string.account_provider_password
        else -> R.string.account_provider_unknown // a newer server value: never crash
    },
)

@Composable
private fun SignOutDialog(isGuest: Boolean, onConfirm: () -> Unit, onCancel: () -> Unit) {
    AlertDialog(
        onDismissRequest = onCancel,
        modifier = Modifier.semantics { testTagsAsResourceId = true },
        title = { Text(stringResource(R.string.sign_out_title)) },
        text = {
            Text(stringResource(if (isGuest) R.string.sign_out_guest_warning else R.string.sign_out_account_body))
        },
        confirmButton = {
            YbTextButton(onClick = onConfirm, modifier = Modifier.testTag(TestIds.SIGN_OUT_CONFIRM)) {
                Text(stringResource(R.string.sign_out_confirm), color = MaterialTheme.colorScheme.error)
            }
        },
        dismissButton = { YbTextButton(onClick = onCancel) { Text(stringResource(R.string.sign_out_cancel)) } },
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
    )
}

internal object PreviewAccounts {
    val guest = SessionState.Ready(uid = "u1Gu3st", isGuest = true, email = null, provider = AuthProvider.ANONYMOUS)
    val google = SessionState.Ready(
        uid = "u1Gu3st",
        isGuest = false,
        email = "sam.lee@mail.com",
        provider = AuthProvider.GOOGLE,
    )
}

@PreviewLightDark
@Preview(name = "Font 2.0", fontScale = 2f, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun AccountSectionGuestPreview() = YeahBuddyTheme {
    AccountSection(PreviewAccounts.guest, showUid = true, onSaveProgress = {})
}
