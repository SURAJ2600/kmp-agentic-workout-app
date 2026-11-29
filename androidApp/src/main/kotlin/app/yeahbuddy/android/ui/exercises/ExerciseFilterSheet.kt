// The Filters sheet of the Exercises grid (decision 7): level and category. Body part and equipment are the quick
// chips on the grid itself. Each choice applies at once; Done just closes the sheet.
package app.yeahbuddy.android.ui.exercises

import android.content.res.Configuration
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.tooling.preview.PreviewLightDark
import app.yeahbuddy.android.R
import app.yeahbuddy.android.ui.components.YbButton
import app.yeahbuddy.android.ui.components.YbTextButton
import app.yeahbuddy.android.ui.theme.LocalSpacing
import app.yeahbuddy.android.ui.theme.YbColors
import app.yeahbuddy.android.ui.theme.YeahBuddyTheme
import app.yeahbuddy.catalog.ExerciseListState
import app.yeahbuddy.catalog.FilterOption
import app.yeahbuddy.testing.TestIds

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun FilterSheet(
    state: ExerciseListState,
    onLevelSelect: (String?) -> Unit,
    onCategorySelect: (String?) -> Unit,
    onClearFilters: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        // The sheet is its own window: Maestro needs the test-tag switch here too.
        modifier = modifier.semantics { testTagsAsResourceId = true },
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        scrimColor = YbColors.scrim,
        dragHandle = { BottomSheetDefaults.DragHandle(color = MaterialTheme.colorScheme.outline) },
    ) {
        FilterSheetContent(state, onLevelSelect, onCategorySelect, onClearFilters, onDone = onDismiss)
    }
}

/** The sheet's content, without the sheet (previews and tests). */
@Composable
internal fun FilterSheetContent(
    state: ExerciseListState,
    onLevelSelect: (String?) -> Unit,
    onCategorySelect: (String?) -> Unit,
    onClearFilters: () -> Unit,
    onDone: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val spacing = LocalSpacing.current
    Column(
        modifier
            .fillMaxWidth()
            .padding(horizontal = spacing.xl, vertical = spacing.lg)
            .testTag(TestIds.EXERCISES_FILTER_SHEET),
        verticalArrangement = Arrangement.spacedBy(spacing.lg),
    ) {
        OptionSection(
            stringResource(R.string.exercises_filter_level),
            state.options.levels,
            state.filters.level,
            onLevelSelect,
        )
        OptionSection(
            stringResource(R.string.exercises_filter_category),
            state.options.categories,
            state.filters.category,
            onCategorySelect,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(spacing.sm)) {
            YbTextButton(onClick = onClearFilters, enabled = !state.filters.isEmpty) {
                Text(stringResource(R.string.exercises_clear_filters))
            }
            YbButton(stringResource(R.string.exercises_filter_done), onClick = onDone, modifier = Modifier.weight(1f))
        }
    }
}

@Composable
private fun OptionSection(
    title: String,
    options: List<FilterOption>,
    current: String?,
    onSelect: (String?) -> Unit,
    modifier: Modifier = Modifier,
) {
    val spacing = LocalSpacing.current
    Column(modifier, verticalArrangement = Arrangement.spacedBy(spacing.sm)) {
        Text(title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
        FlowRow(horizontalArrangement = Arrangement.spacedBy(spacing.sm)) {
            options.forEach { OptionChip(it, current, onSelect) }
        }
    }
}

@PreviewLightDark
@Preview(name = "Font 2.0", fontScale = 2f, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun FilterSheetPreview() = YeahBuddyTheme {
    FilterSheetContent(ExercisePreviewData.list, {}, {}, {}, {})
}
