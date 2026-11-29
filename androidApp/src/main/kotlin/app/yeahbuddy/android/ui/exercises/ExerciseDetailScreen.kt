// One exercise (s-exercise-detail; the detail pane of s-ad-exercises): photo pager, split / equipment / level chips,
// muscles, numbered steps, the user's own "Last time 77.5 kg × 8, 8, 7 · Best 80 kg × 6" (hidden until logged once,
// M05) and "Add to workout" pinned at the bottom. No coach or injury banner yet (M10, M11).
package app.yeahbuddy.android.ui.exercises

import android.content.res.Configuration
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.tooling.preview.PreviewLightDark
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.yeahbuddy.android.R
import app.yeahbuddy.android.ui.components.YbButton
import app.yeahbuddy.android.ui.components.YbTopBar
import app.yeahbuddy.android.ui.theme.LocalSpacing
import app.yeahbuddy.android.ui.theme.Sizes
import app.yeahbuddy.android.ui.theme.YbColors
import app.yeahbuddy.android.ui.theme.YeahBuddyTheme
import app.yeahbuddy.android.ui.theme.generated.YbTokens
import app.yeahbuddy.catalog.ExerciseDetail
import app.yeahbuddy.catalog.ExerciseDetailState
import app.yeahbuddy.testing.TestIds
import app.yeahbuddy.workout.ExerciseHistory
import org.koin.compose.viewmodel.koinViewModel

/** [onBack] null = no back button (two-pane window: the list stays beside the detail). */
@Composable
fun ExerciseDetailRoute(
    exerciseId: String,
    onBack: (() -> Unit)?,
    modifier: Modifier = Modifier,
    viewModel: ExerciseDetailViewModel = koinViewModel(),
) {
    LaunchedEffect(viewModel, exerciseId) { viewModel.show(exerciseId) }
    val state by viewModel.state.collectAsStateWithLifecycle()
    ExerciseDetailScreen(state, onBack, modifier, onAddToWorkout = viewModel::onAddToWorkout)
}

@Composable
fun ExerciseDetailScreen(
    state: ExerciseDetailState,
    onBack: (() -> Unit)?,
    modifier: Modifier = Modifier,
    onAddToWorkout: () -> Unit = {},
) {
    Surface(modifier.fillMaxSize().testTag(TestIds.EXERCISE_DETAIL), color = MaterialTheme.colorScheme.background) {
        Column(
            Modifier.windowInsetsPadding(
                WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal),
            ),
        ) {
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                onBack?.let { YbTopBar(stringResource(R.string.exercises_title), onBack = it, centred = false) }
                when (state) {
                    ExerciseDetailState.Loading -> Unit

                    ExerciseDetailState.NotFound -> Text(
                        stringResource(R.string.exercise_detail_not_found),
                        style = MaterialTheme.typography.bodyLarge,
                        modifier = Modifier.padding(LocalSpacing.current.xl),
                    )

                    is ExerciseDetailState.Content -> key(state.exercise.id) {
                        DetailContent(state.exercise, state.history)
                    }
                }
            }
            if (state is ExerciseDetailState.Content) AddToWorkoutBar(onAddToWorkout)
        }
    }
}

/** "Add to workout", pinned under the scrolling content (a neutral filled button: it adds, it doesn't complete). */
@Composable
private fun AddToWorkoutBar(onAddToWorkout: () -> Unit) {
    val spacing = LocalSpacing.current
    YbButton(
        text = stringResource(R.string.exercise_detail_add),
        onClick = onAddToWorkout,
        minHeight = Sizes.touchMin,
        modifier = Modifier
            .widthIn(max = YbTokens.Layout.MaxWidth.reading)
            .fillMaxWidth()
            .padding(horizontal = spacing.xl, vertical = spacing.md)
            .testTag(TestIds.EXERCISE_DETAIL_ADD),
    )
}

/** "Last time 77.5 kg × 8, 8, 7 · Best 80 kg × 6"; nothing the first time. */
@Composable
private fun HistoryLine(history: ExerciseHistory) {
    if (history.isEmpty) return
    val parts = listOfNotNull(
        history.lastTime?.let { stringResource(R.string.exercise_detail_last_time, it) },
        history.best?.let { stringResource(R.string.exercise_detail_best, it) },
    )
    Text(
        parts.joinToString(" · "),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.testTag(TestIds.EXERCISE_DETAIL_HISTORY),
    )
}

@Composable
private fun DetailContent(exercise: ExerciseDetail, history: ExerciseHistory, modifier: Modifier = Modifier) {
    val spacing = LocalSpacing.current
    Column(modifier.widthIn(max = YbTokens.Layout.MaxWidth.reading)) {
        PhotoPager(exercise.imageUrls, exercise.name)
        Column(
            Modifier.padding(horizontal = spacing.xl, vertical = spacing.lg),
            verticalArrangement = Arrangement.spacedBy(spacing.md),
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(spacing.sm)) {
                exercise.splitLabel?.let { InfoChip(it, split = exercise.split) }
                InfoChip(exercise.equipment)
                InfoChip(exercise.level)
            }
            Text(
                exercise.name,
                style = MaterialTheme.typography.headlineMedium,
                modifier = Modifier.semantics { heading() }.testTag(TestIds.EXERCISE_DETAIL_NAME),
            )
            Muscles(exercise.primaryMuscles, exercise.secondaryMuscles)
            Text(
                stringResource(R.string.exercise_detail_how_to),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.padding(top = spacing.xs).semantics { heading() },
            )
            Steps(exercise.instructions)
            HistoryLine(history)
        }
    }
}

/** Swipe through the photos (free-exercise-db has a 2-frame sequence); dots show where you are. */
@Composable
private fun PhotoPager(urls: List<String>, name: String, modifier: Modifier = Modifier) {
    val photoModifier = Modifier.fillMaxWidth().aspectRatio(DETAIL_IMAGE_RATIO)
    val description = stringResource(R.string.exercises_photo, name)
    Box(modifier.testTag(TestIds.EXERCISE_DETAIL_IMAGES)) {
        if (urls.size <= 1) {
            ExercisePhoto(urls.firstOrNull(), description, photoModifier)
        } else {
            val pager = rememberPagerState { urls.size }
            HorizontalPager(pager, photoModifier) { page -> ExercisePhoto(urls[page], description) }
            val position = stringResource(R.string.exercise_detail_image_position, pager.currentPage + 1, urls.size)
            Row(
                Modifier
                    .align(Alignment.BottomCenter)
                    .padding(LocalSpacing.current.sm)
                    .semantics(mergeDescendants = true) { contentDescription = position },
                horizontalArrangement = Arrangement.spacedBy(LocalSpacing.current.xs),
            ) {
                repeat(urls.size) { i ->
                    val color = if (i == pager.currentPage) {
                        MaterialTheme.colorScheme.onSurface
                    } else {
                        MaterialTheme.colorScheme.outline
                    }
                    Box(Modifier.size(LocalSpacing.current.sm).background(color, CircleShape))
                }
            }
        }
    }
}

/** A read-only chip (design `.chip`): outlined; the split chip has no outline but its pictogram and a tint. */
@Composable
private fun InfoChip(label: String, modifier: Modifier = Modifier, split: String? = null) {
    val spacing = LocalSpacing.current
    val shape = RoundedCornerShape(YbTokens.Radius.sm)
    val tint = splitColor(split)
    val look = if (tint == null) {
        Modifier.border(YbTokens.Border.hairline, YbColors.outlineStrong, shape)
    } else {
        Modifier.background(tint.copy(alpha = YbTokens.Color.Split.tintAlpha).compositeOver(YbColors.surface), shape)
    }
    Row(
        modifier
            .then(look)
            .padding(horizontal = spacing.md, vertical = spacing.xs),
        horizontalArrangement = Arrangement.spacedBy(spacing.xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SplitPictogram(split, Sizes.iconSmall)
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurface)
    }
}

@Composable
private fun Muscles(primary: String, secondary: String?, modifier: Modifier = Modifier) {
    val primaryLabel = stringResource(R.string.exercise_detail_primary)
    val secondaryLabel = stringResource(R.string.exercise_detail_secondary)
    val strong = SpanStyle(color = MaterialTheme.colorScheme.onSurface, fontWeight = FontWeight.SemiBold)
    Text(
        buildAnnotatedString {
            withStyle(strong) { append(primaryLabel) }
            append(" $primary")
            secondary?.let {
                append(" · ")
                withStyle(strong) { append(secondaryLabel) }
                append(" $it")
            }
        },
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = modifier,
    )
}

@Composable
private fun Steps(steps: List<String>, modifier: Modifier = Modifier) {
    val spacing = LocalSpacing.current
    Column(modifier.testTag(TestIds.EXERCISE_DETAIL_STEPS), verticalArrangement = Arrangement.spacedBy(spacing.sm)) {
        steps.forEachIndexed { index, step ->
            val spoken = stringResource(R.string.exercise_detail_step, index + 1, step)
            Row(
                Modifier.semantics(mergeDescendants = true) { contentDescription = spoken },
                horizontalArrangement = Arrangement.spacedBy(spacing.sm),
            ) {
                Text(
                    "${index + 1}.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.widthIn(min = spacing.lg),
                )
                Text(step, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface)
            }
        }
    }
}

private const val DETAIL_IMAGE_RATIO = 16f / 9f

@PreviewLightDark
@Preview(name = "Font 2.0", fontScale = 2f, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun ExerciseDetailPreview() = YeahBuddyTheme {
    ExerciseDetailScreen(
        ExerciseDetailState.Content(
            ExercisePreviewData.detail,
            ExerciseHistory(lastTime = "77.5 kg × 8, 8, 7", best = "80 kg × 6"),
        ),
        onBack = {},
    )
}
