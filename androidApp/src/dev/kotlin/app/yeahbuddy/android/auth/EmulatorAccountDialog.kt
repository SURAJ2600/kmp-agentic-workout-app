// DEV BUILDS ONLY (src/dev): the "Emulator account" dialog that replaces Google's/Apple's sign-in sheet on the
// Auth emulator. Type an email; the same email always gives the same account.
package app.yeahbuddy.android.auth

import android.content.res.Configuration
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.tooling.preview.PreviewLightDark
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.yeahbuddy.android.R
import app.yeahbuddy.android.ui.components.YbTextButton
import app.yeahbuddy.android.ui.components.YbTextField
import app.yeahbuddy.android.ui.theme.LocalSpacing
import app.yeahbuddy.android.ui.theme.YeahBuddyTheme
import app.yeahbuddy.auth.IdpProvider
import app.yeahbuddy.testing.TestIds

/** Shows the dialog whenever [source] waits for an answer. */
@Composable
fun EmulatorAccountHost(source: FakeIdpCredentialSource) {
    val request by source.pending.collectAsStateWithLifecycle()
    request?.let { pending ->
        EmulatorAccountDialog(
            provider = pending.provider,
            onContinue = { email -> source.answer(email) },
            onDismiss = { source.answer(null) },
        )
    }
}

@Composable
fun EmulatorAccountDialog(
    provider: IdpProvider,
    onContinue: (email: String) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var email by rememberSaveable { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        // A dialog is its own window: Maestro needs the test-tag switch here too.
        modifier = modifier.semantics { testTagsAsResourceId = true },
        title = { Text(stringResource(R.string.emulator_account_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(LocalSpacing.current.md)) {
                Text(
                    stringResource(R.string.emulator_account_body, provider.label()),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                YbTextField(
                    value = email,
                    onValueChange = { email = it },
                    label = stringResource(R.string.emulator_account_email),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email, imeAction = ImeAction.Done),
                    inputModifier = Modifier.testTag(TestIds.EMULATOR_ACCOUNT_EMAIL),
                )
            }
        },
        confirmButton = {
            YbTextButton(
                onClick = { onContinue(email) },
                enabled = email.isNotBlank(),
                modifier = Modifier.testTag(TestIds.EMULATOR_ACCOUNT_CONTINUE),
            ) { Text(stringResource(R.string.emulator_account_continue)) }
        },
        dismissButton = {
            YbTextButton(onClick = onDismiss) { Text(stringResource(R.string.emulator_account_cancel)) }
        },
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
    )
}

@Composable
private fun IdpProvider.label(): String = stringResource(
    when (this) {
        IdpProvider.GOOGLE -> R.string.emulator_account_google
        IdpProvider.APPLE -> R.string.emulator_account_apple
    },
)

@PreviewLightDark
@Preview(name = "Font 2.0", fontScale = 2f, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun EmulatorAccountDialogPreview() = YeahBuddyTheme {
    EmulatorAccountDialog(IdpProvider.GOOGLE, onContinue = {}, onDismiss = {})
}
