// "Edit memory" (s-memory, M11): a bottom sheet with the text, the six categories, Save (off until something changed,
// and while it saves) and Delete. The error under the text ("You're offline…") and Save's state come from MemoryEditUi.
package app.yeahbuddy.android.ui.memory

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import app.yeahbuddy.android.ui.components.YbButton
import app.yeahbuddy.android.ui.components.YbButtonStyle
import app.yeahbuddy.android.ui.components.YbChip
import app.yeahbuddy.android.ui.components.YbTextField
import app.yeahbuddy.android.ui.theme.LocalSpacing
import app.yeahbuddy.memory.MemoryEditUi
import app.yeahbuddy.memory.MemoryText
import app.yeahbuddy.testing.TestIds

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MemoryEditSheet(edit: MemoryEditUi, busy: Boolean, actions: MemoryActions) {
    // Fully open (Save and Delete are below the categories). The sheet is its own window: its test ids need
    // testTagsAsResourceId again for Maestro.
    ModalBottomSheet(
        onDismissRequest = actions.onCancelEdit,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        modifier = Modifier.semantics { testTagsAsResourceId = true },
    ) {
        MemoryEditContent(edit, busy, actions)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun MemoryEditContent(edit: MemoryEditUi, busy: Boolean, actions: MemoryActions) {
    val spacing = LocalSpacing.current
    Column(
        Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = spacing.xl)
            .padding(bottom = spacing.xl)
            .navigationBarsPadding()
            .testTag(TestIds.MEMORY_EDIT_SHEET),
        verticalArrangement = Arrangement.spacedBy(spacing.md),
    ) {
        Text(
            MemoryText.EDIT_TITLE,
            style = MaterialTheme.typography.titleLarge,
            modifier = Modifier.semantics { heading() },
        )
        YbTextField(
            value = edit.text,
            onValueChange = actions.onEditText,
            label = null,
            inputModifier = Modifier.testTag(TestIds.MEMORY_EDIT_TEXT),
            help = edit.error,
            isError = edit.error != null,
        )
        Text(
            MemoryText.CATEGORY,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.semantics { heading() },
        )
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(spacing.sm),
            verticalArrangement = Arrangement.spacedBy(spacing.sm),
        ) {
            MemoryText.GROUP_TITLES.forEach { (category, title) ->
                YbChip(
                    text = title,
                    onClick = { actions.onEditCategory(category) },
                    selected = edit.category == category,
                    modifier = Modifier.testTag(TestIds.memoryEditCategory(category)),
                )
            }
        }
        YbButton(
            MemoryText.SAVE,
            onClick = actions.onSaveEdit,
            enabled = edit.canSave,
            busy = busy,
            modifier = Modifier.testTag(TestIds.MEMORY_EDIT_SAVE),
        )
        YbButton(
            MemoryText.DELETE,
            onClick = { actions.onDelete(edit.id) },
            style = YbButtonStyle.DANGER,
            modifier = Modifier.testTag(TestIds.MEMORY_EDIT_DELETE),
        )
    }
}
