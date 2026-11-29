// "Delete everything your coach remembers?" (s-memory, M11): the confirm step of "Delete all memory". The dialog is
// its own window, so its test ids need testTagsAsResourceId again for Maestro.
package app.yeahbuddy.android.ui.memory

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import app.yeahbuddy.android.ui.components.YbTextButton
import app.yeahbuddy.android.ui.theme.YbColors
import app.yeahbuddy.memory.MemoryText
import app.yeahbuddy.testing.TestIds

@Composable
fun ClearAllDialog(onConfirm: () -> Unit, onCancel: () -> Unit) {
    AlertDialog(
        onDismissRequest = onCancel,
        modifier = Modifier.semantics { testTagsAsResourceId = true },
        title = { Text(MemoryText.CLEAR_ALL_TITLE) },
        text = { Text(MemoryText.CLEAR_ALL_BODY) },
        confirmButton = {
            YbTextButton(onClick = onConfirm, modifier = Modifier.testTag(TestIds.MEMORY_CLEAR_CONFIRM)) {
                Text(MemoryText.CLEAR_ALL_CONFIRM, color = MaterialTheme.colorScheme.error)
            }
        },
        dismissButton = {
            YbTextButton(onClick = onCancel, modifier = Modifier.testTag(TestIds.MEMORY_CLEAR_CANCEL)) {
                Text(MemoryText.CANCEL)
            }
        },
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        textContentColor = YbColors.textSecondary,
    )
}
