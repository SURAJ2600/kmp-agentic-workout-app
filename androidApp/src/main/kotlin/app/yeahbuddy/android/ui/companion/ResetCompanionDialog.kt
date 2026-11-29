// "Reset Rex?" (s-companion-settings, M17): the confirm step of "Reset companion", with three choices: reset (memory
// kept), reset and delete memory, or Cancel, the bold default. The dialog is its own window, so its test ids need
// testTagsAsResourceId again for Maestro.
package app.yeahbuddy.android.ui.companion

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.text.font.FontWeight
import app.yeahbuddy.android.ui.components.YbTextButton
import app.yeahbuddy.android.ui.theme.YbColors
import app.yeahbuddy.companion.CompanionText
import app.yeahbuddy.testing.TestIds

/** [onReset] gets true for "Reset and delete memory". */
@Composable
fun ResetCompanionDialog(title: String, onReset: (deleteMemory: Boolean) -> Unit, onCancel: () -> Unit) {
    AlertDialog(
        onDismissRequest = onCancel,
        modifier = Modifier.semantics { testTagsAsResourceId = true },
        title = { Text(title) },
        text = { Text(CompanionText.RESET_BODY) },
        confirmButton = {
            // Three choices don't fit one row: stacked, the destructive two first, Cancel last and bold.
            Column(horizontalAlignment = Alignment.End) {
                YbTextButton(onClick = {
                    onReset(false)
                }, modifier = Modifier.testTag(TestIds.COMPANION_RESET_KEEP_MEMORY)) {
                    Text(CompanionText.RESET_KEEP_MEMORY, color = MaterialTheme.colorScheme.error)
                }
                YbTextButton(onClick = {
                    onReset(true)
                }, modifier = Modifier.testTag(TestIds.COMPANION_RESET_DELETE_MEMORY)) {
                    Text(CompanionText.RESET_DELETE_MEMORY, color = MaterialTheme.colorScheme.error)
                }
                YbTextButton(onClick = onCancel) {
                    Text(CompanionText.RESET_CANCEL, fontWeight = FontWeight.Bold)
                }
            }
        },
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        textContentColor = YbColors.textSecondary,
    )
}
