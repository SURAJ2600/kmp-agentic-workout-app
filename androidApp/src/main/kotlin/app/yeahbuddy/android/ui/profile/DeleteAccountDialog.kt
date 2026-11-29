// The two confirmations on Privacy & data. "Delete your account?" (M17): Cancel is the default (the plain, first-read
// button), "Delete account" is red; a guest gets one more line under the body; the text is the shared
// PrivacyText. "Turn off AI use of health details?" (M04/M11)
// says exactly what gets deleted.
package app.yeahbuddy.android.ui.profile

import android.content.res.Configuration
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.tooling.preview.PreviewLightDark
import app.yeahbuddy.android.R
import app.yeahbuddy.android.ui.components.YbTextButton
import app.yeahbuddy.android.ui.theme.LocalSpacing
import app.yeahbuddy.android.ui.theme.YbColors
import app.yeahbuddy.android.ui.theme.YeahBuddyTheme
import app.yeahbuddy.privacy.PrivacyText
import app.yeahbuddy.privacy.PrivacyUiState
import app.yeahbuddy.testing.TestIds

@Composable
internal fun DeleteAccountDialog(state: PrivacyUiState, onConfirm: () -> Unit, onCancel: () -> Unit) {
    AlertDialog(
        onDismissRequest = onCancel,
        modifier = Modifier.semantics { testTagsAsResourceId = true },
        title = { Text(state.dialogTitle) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(LocalSpacing.current.sm)) {
                Text(state.dialogBody)
                state.deleteGuestNote?.let { Text(it) }
            }
        },
        confirmButton = {
            YbTextButton(
                onClick = onConfirm,
                enabled = !state.deleting,
                modifier = Modifier.testTag(TestIds.PRIVACY_DELETE_CONFIRM),
            ) {
                Text(state.dialogConfirm, color = MaterialTheme.colorScheme.error)
            }
        },
        dismissButton = {
            YbTextButton(onClick = onCancel, modifier = Modifier.testTag(TestIds.PRIVACY_DELETE_CANCEL)) {
                Text(state.dialogCancel)
            }
        },
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        textContentColor = YbColors.textSecondary,
    )
}

@Composable
internal fun WithdrawDialog(onConfirm: () -> Unit, onCancel: () -> Unit) {
    AlertDialog(
        onDismissRequest = onCancel,
        modifier = Modifier.semantics { testTagsAsResourceId = true },
        title = { Text(stringResource(R.string.privacy_withdraw_title)) },
        text = { Text(stringResource(R.string.privacy_withdraw_body)) },
        confirmButton = {
            YbTextButton(onClick = onConfirm, modifier = Modifier.testTag(TestIds.PRIVACY_WITHDRAW_CONFIRM)) {
                Text(stringResource(R.string.privacy_withdraw_confirm), color = MaterialTheme.colorScheme.error)
            }
        },
        dismissButton = { YbTextButton(onClick = onCancel) { Text(stringResource(R.string.privacy_withdraw_cancel)) } },
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        textContentColor = YbColors.textSecondary,
    )
}

@PreviewLightDark
@Preview(name = "Font 2.0", fontScale = 2f, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun DeleteAccountDialogPreview() = YeahBuddyTheme {
    DeleteAccountDialog(PrivacyUiState(confirmDelete = true), onConfirm = {}, onCancel = {})
}

@Preview(name = "Guest", uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun DeleteAccountDialogGuestPreview() = YeahBuddyTheme {
    DeleteAccountDialog(
        PrivacyUiState(confirmDelete = true, deleteGuestNote = PrivacyText.DELETE_GUEST_NOTE),
        onConfirm = {},
        onCancel = {},
    )
}
