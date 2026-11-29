// The Add / Swap sheet (s-swap, without "Rex picks", the mic and the coach — those come with M10–M12). One sheet,
// two jobs, switched by the segmented control: Swap replaces the current exercise (its logged sets stay with the
// old one — the shared store does that), Add puts a new exercise at the end of the workout. The list is the same
// offline library search as the Exercises tab (ExerciseListStore), in its own ViewModel instance (key) so typing
// here doesn't change the Exercises tab's search.
package app.yeahbuddy.android.ui.workout

import android.content.res.Configuration
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.yeahbuddy.android.R
import app.yeahbuddy.android.ui.components.YbSegment
import app.yeahbuddy.android.ui.components.YbSegmented
import app.yeahbuddy.android.ui.exercises.ExercisePhoto
import app.yeahbuddy.android.ui.exercises.ExercisesViewModel
import app.yeahbuddy.android.ui.theme.LocalSpacing
import app.yeahbuddy.android.ui.theme.Sizes
import app.yeahbuddy.android.ui.theme.YbColors
import app.yeahbuddy.android.ui.theme.YeahBuddyTheme
import app.yeahbuddy.android.ui.theme.generated.YbTokens
import app.yeahbuddy.catalog.ExerciseCard
import app.yeahbuddy.catalog.ExerciseListContent
import app.yeahbuddy.testing.TestIds
import app.yeahbuddy.workout.CurrentExercise
import org.koin.compose.viewmodel.koinViewModel

private const val SHEET_HEIGHT = 0.9f

@Composable
fun AddSwapRoute(
    mode: AddSwapMode,
    current: CurrentExercise?,
    actions: SessionActions,
    onDismiss: () -> Unit,
    viewModel: ExercisesViewModel = koinViewModel(key = "add_swap"),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val results = (state.content as? ExerciseListContent.Content)?.exercises.orEmpty()
    val close = {
        viewModel.onQueryChange("") // the next open starts fresh
        onDismiss()
    }
    AddSwapSheet(
        mode = mode,
        current = current,
        query = state.query,
        total = state.totalCount,
        results = results,
        onQueryChange = viewModel::onQueryChange,
        onSwap = { id -> current?.let { actions.onSwapExercise(it.workoutExerciseId, id) } },
        onAdd = actions.onAddExercise,
        onDismiss = close,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AddSwapSheet(
    mode: AddSwapMode,
    current: CurrentExercise?,
    query: String,
    total: Int,
    results: List<ExerciseCard>,
    onQueryChange: (String) -> Unit,
    onSwap: (exerciseId: String) -> Unit,
    onAdd: (exerciseId: String) -> Unit,
    onDismiss: () -> Unit,
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = Modifier.semantics { testTagsAsResourceId = true },
    ) {
        AddSwapContent(mode, current, query, total, results, onQueryChange, onSwap, onAdd, onDismiss)
    }
}

/** The sheet's inside, separate so tests and previews can show it without the sheet window. */
@Composable
internal fun AddSwapContent(
    mode: AddSwapMode,
    current: CurrentExercise?,
    query: String,
    total: Int,
    results: List<ExerciseCard>,
    onQueryChange: (String) -> Unit,
    onSwap: (exerciseId: String) -> Unit,
    onAdd: (exerciseId: String) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val spacing = LocalSpacing.current
    val canSwap = current != null
    var tab by rememberSaveable { mutableIntStateOf(if (mode == AddSwapMode.SWAP && canSwap) 0 else 1) }
    val swapping = canSwap && tab == 0
    Column(
        modifier.fillMaxWidth().fillMaxHeight(
            SHEET_HEIGHT,
        ).padding(horizontal = spacing.xl).testTag(TestIds.ADD_SWAP_SHEET),
        verticalArrangement = Arrangement.spacedBy(spacing.md),
    ) {
        if (canSwap) {
            YbSegmented(
                segments = listOf(
                    YbSegment(0, stringResource(R.string.add_swap_swap), TestIds.ADD_SWAP_TAB_SWAP),
                    YbSegment(1, stringResource(R.string.session_add_exercise), TestIds.ADD_SWAP_TAB_ADD),
                ),
                selected = tab,
                onSelect = { tab = it },
            )
        }
        Text(
            if (swapping) {
                stringResource(R.string.add_swap_swap_title, current!!.name)
            } else {
                stringResource(R.string.session_add_exercise)
            },
            style = MaterialTheme.typography.titleLarge,
            modifier = Modifier.semantics { heading() },
        )
        SearchField(query, total, onQueryChange)
        LazyColumn(
            Modifier.weight(1f).clip(RoundedCornerShape(YbTokens.Radius.md)),
        ) {
            val shown = if (swapping) results.filter { it.id != current!!.exerciseId } else results
            items(shown, key = { it.id }, contentType = { "exercise" }) { card ->
                ResultRow(card, swapping) {
                    if (swapping) onSwap(card.id) else onAdd(card.id)
                    onDismiss()
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            }
        }
        if (swapping) {
            Text(
                stringResource(R.string.add_swap_keeps_sets, current!!.name),
                style = MaterialTheme.typography.bodySmall,
                color = YbColors.textTertiary,
                modifier = Modifier.padding(bottom = spacing.lg),
            )
        }
    }
}

@Composable
private fun SearchField(query: String, total: Int, onQueryChange: (String) -> Unit) {
    TextField(
        value = query,
        onValueChange = onQueryChange,
        singleLine = true,
        placeholder = { Text(pluralStringResource(R.plurals.exercises_search_hint, total, total)) },
        leadingIcon = { Icon(painterResource(R.drawable.ic_search), contentDescription = null) },
        textStyle = MaterialTheme.typography.bodyLarge,
        shape = RoundedCornerShape(YbTokens.Radius.md),
        colors = TextFieldDefaults.colors(
            focusedContainerColor = MaterialTheme.colorScheme.surfaceContainer,
            unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainer,
            focusedIndicatorColor = MaterialTheme.colorScheme.surfaceContainer,
            unfocusedIndicatorColor = MaterialTheme.colorScheme.surfaceContainer,
            cursorColor = MaterialTheme.colorScheme.onSurface,
        ),
        modifier = Modifier.fillMaxWidth().heightIn(min = Sizes.touchMin).testTag(TestIds.ADD_SWAP_SEARCH),
    )
}

@Composable
private fun ResultRow(card: ExerciseCard, swapping: Boolean, onClick: () -> Unit) {
    val spacing = LocalSpacing.current
    val action = stringResource(if (swapping) R.string.add_swap_swap_to else R.string.add_swap_add_to, card.name)
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = Sizes.setRow)
            .clickable(onClickLabel = action, onClick = onClick)
            .padding(horizontal = spacing.md, vertical = spacing.sm)
            .testTag(TestIds.ADD_SWAP_RESULT),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(spacing.md),
    ) {
        ExercisePhoto(card.imageUrl, null, Modifier.size(Sizes.touchMin).clip(RoundedCornerShape(YbTokens.Radius.sm)))
        Column(Modifier.weight(1f)) {
            Text(
                card.name,
                style = MaterialTheme.typography.titleMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                card.subtitle,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Icon(
            painterResource(if (swapping) R.drawable.ic_swap_horiz else R.drawable.ic_add),
            contentDescription = null,
            tint = YbColors.textTertiary,
        )
    }
}

/** Which job the Add / Swap sheet opens with (`s-swap` switches between them). */
enum class AddSwapMode { SWAP, ADD }

@Preview(name = "Swap", uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun AddSwapPreview() = YeahBuddyTheme {
    AddSwapContent(
        mode = AddSwapMode.SWAP,
        current = WorkoutPreviewData.current,
        query = "",
        total = 873,
        results = listOf(
            ExerciseCard("csr", "Chest-supported row", "Dumbbell · Intermediate", "pull", null),
            ExerciseCard("scr", "Seated cable row", "Cable · Beginner", "pull", null),
            ExerciseCard("oadr", "One-arm dumbbell row", "Dumbbell · Beginner", "pull", null),
        ),
        onQueryChange = {},
        onSwap = {},
        onAdd = {},
        onDismiss = {},
    )
}
