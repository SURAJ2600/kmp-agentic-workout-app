// The active session (s-active-session, s-android-session): a full-screen layer over the tabs with a top bar
// (collapse, session clock, Finish), the numbered course of exercises, the current exercise with its "last time / try"
// hint, two 56dp steppers, the set table and one orange "Complete set". Stateless: the session comes in display-ready
// from the shared ActiveWorkoutStore, every tap goes out through SessionActions. While resting, the rest sheet
// (RestPanel.kt) covers the bottom; the PR celebration comes in through [banner]; the Add / Swap sheet through
// [addSwapSheet] (it needs Koin, so the host passes the real one). This is the compact layout — SessionLayouts.kt
// picks it, the two-pane one or the tabletop one, and they share the pieces marked internal here.
package app.yeahbuddy.android.ui.workout

import android.content.res.Configuration
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.tooling.preview.PreviewLightDark
import app.yeahbuddy.android.R
import app.yeahbuddy.android.ui.components.YbButton
import app.yeahbuddy.android.ui.components.YbButtonStyle
import app.yeahbuddy.android.ui.theme.LocalSpacing
import app.yeahbuddy.android.ui.theme.Sizes
import app.yeahbuddy.android.ui.theme.YbColors
import app.yeahbuddy.android.ui.theme.YeahBuddyTheme
import app.yeahbuddy.android.ui.theme.generated.YbTokens
import app.yeahbuddy.testing.TestIds
import app.yeahbuddy.workout.ActiveSession
import app.yeahbuddy.workout.CourseStep
import app.yeahbuddy.workout.CurrentExercise

private const val COURSE_FITS = 7 // up to 7 dots stretch across the width; more scroll sideways

@Composable
fun SessionScreen(
    session: ActiveSession,
    actions: SessionActions,
    onCollapse: () -> Unit,
    modifier: Modifier = Modifier,
    banner: @Composable () -> Unit = {},
    addSwapSheet: @Composable (mode: AddSwapMode, current: CurrentExercise?, onDismiss: () -> Unit) -> Unit =
        { _, _, _ -> },
) {
    val spacing = LocalSpacing.current
    val ui = rememberSessionUi()

    Surface(modifier.fillMaxSize().testTag(TestIds.SESSION_SCREEN), color = MaterialTheme.colorScheme.background) {
        Box {
            Column(
                Modifier.windowInsetsPadding(WindowInsets.safeDrawing),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                val column = Modifier.widthIn(max = YbTokens.Layout.MaxWidth.reading).fillMaxWidth()
                SessionTopBar(session, onCollapse, actions.onFinish, column.padding(horizontal = spacing.xs))
                SessionBody(session, actions, banner.unlessRestSheet(session, ui), ui, column.weight(1f))
                session.rest?.let { rest ->
                    if (ui.restHiddenFor == rest.setId) {
                        MiniBar(session, onExpand = { ui.restHiddenFor = null }, onSkipRest = actions.onSkipRest)
                    }
                }
                CompleteSetButton(session, actions, column.padding(horizontal = spacing.xl, vertical = spacing.md))
            }
            RestOverlay(session, actions, ui)
            BannerOverRest(session, ui, banner)
        }
    }
    SessionOverlays(session, actions, ui, addSwapSheet)
}

/** The one orange action: logs the next set. Disabled when every set is done. */
@Composable
internal fun CompleteSetButton(session: ActiveSession, actions: SessionActions, modifier: Modifier = Modifier) {
    YbButton(
        text = stringResource(R.string.session_complete_set),
        onClick = actions.onCompleteSet,
        style = YbButtonStyle.ACCENT,
        enabled = session.current?.nextSetId != null,
        icon = R.drawable.ic_check,
        modifier = modifier.testTag(TestIds.SESSION_COMPLETE_SET),
    )
}

/** Everything between the top bar and Complete set, scrolling: course, current exercise (or "add one"). */
@Composable
private fun SessionBody(
    session: ActiveSession,
    actions: SessionActions,
    banner: @Composable () -> Unit,
    ui: SessionUi,
    modifier: Modifier = Modifier,
) {
    val spacing = LocalSpacing.current
    Column(
        modifier.verticalScroll(rememberScrollState()).padding(horizontal = spacing.xl),
        verticalArrangement = Arrangement.spacedBy(spacing.lg),
    ) {
        banner()
        if (session.course.isNotEmpty()) {
            CourseStrip(session.course, splitAccent(session.split), actions.onSelectExercise)
        }
        CurrentOrEmpty(session, actions, ui)
        Spacer(Modifier.height(spacing.xs))
    }
}

/** The current exercise, or "Add your first exercise" for an empty workout. */
@Composable
internal fun CurrentOrEmpty(session: ActiveSession, actions: SessionActions, ui: SessionUi) {
    val current = session.current
    if (current == null) {
        EmptySession(onAddExercise = { ui.sheet = AddSwapMode.ADD })
    } else {
        CurrentExerciseBlock(current, session.unitSymbol, actions, { ui.sheet = it }, ui.rowActions(actions))
    }
}

/** The current exercise: name and hint, the steppers, the set table, Add set / Add exercise. */
@Composable
private fun CurrentExerciseBlock(
    current: CurrentExercise,
    unit: String,
    actions: SessionActions,
    onOpenSheet: (AddSwapMode) -> Unit,
    rowActions: SetRowActions,
) {
    Column(verticalArrangement = Arrangement.spacedBy(LocalSpacing.current.lg)) {
        ExerciseHeader(current, onSwap = { onOpenSheet(AddSwapMode.SWAP) })
        CurrentSteppers(
            current,
            unit,
            actions,
            onTypeWeight = { id -> current.sets.firstOrNull { it.setId == id }?.let(rowActions.onEditWeight) },
            onTypeReps = { id -> current.sets.firstOrNull { it.setId == id }?.let(rowActions.onEditReps) },
        )
        SetTable(current, unit, rowActions)
        MoreRow(
            onAddSet = { actions.onAddSet(current.workoutExerciseId) },
            onAddExercise = { onOpenSheet(AddSwapMode.ADD) },
        )
    }
}

/** The keypad for a set's weight or reps, and "Remove set?". At most one is open. */
@Composable
internal fun SetDialogs(
    current: CurrentExercise,
    unit: String,
    actions: SessionActions,
    editWeightOf: String?,
    editRepsOf: String?,
    removeSetId: String?,
    onClose: () -> Unit,
) {
    current.sets.firstOrNull { it.setId == editWeightOf }?.let { set ->
        NumberEntryDialog(
            title = stringResource(R.string.session_weight_title, unit),
            initial = set.weight,
            decimal = true,
            onConfirm = { actions.onWeightEntered(set.setId, it) },
            onDismiss = onClose,
        )
    }
    current.sets.firstOrNull { it.setId == editRepsOf }?.let { set ->
        NumberEntryDialog(
            title = stringResource(R.string.session_reps_title),
            initial = set.repsText,
            decimal = false,
            onConfirm = { actions.onRepsEntered(set.setId, it) },
            onDismiss = onClose,
        )
    }
    current.sets.firstOrNull { it.setId == removeSetId }?.let { set ->
        RemoveSetDialog(set.number, onConfirm = { actions.onRemoveSet(set.setId) }, onDismiss = onClose)
    }
}

/** The Material top app bar of `s-android-session`: collapse · "24:18 Pull day" · Finish ([onFinish] null = none). */
@Composable
internal fun SessionTopBar(
    session: ActiveSession,
    onCollapse: () -> Unit,
    onFinish: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val spacing = LocalSpacing.current
    Row(modifier.heightIn(min = YbTokens.Space.xl6), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = onCollapse, modifier = Modifier.size(Sizes.touchMin).testTag(TestIds.SESSION_COLLAPSE)) {
            Icon(
                painterResource(R.drawable.ic_keyboard_arrow_down),
                contentDescription = stringResource(R.string.session_collapse),
            )
        }
        Row(
            Modifier.weight(1f),
            horizontalArrangement = Arrangement.spacedBy(spacing.sm), // start-aligned, as the M3 top app bar
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                session.elapsed,
                style = numeralAt(MaterialTheme.typography.titleLarge),
                modifier = Modifier.testTag(TestIds.SESSION_CLOCK),
            )
            Text(
                session.title,
                style = MaterialTheme.typography.bodyLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.semantics { heading() },
            )
        }
        onFinish?.let { FinishTextButton(it) }
    }
}

/** "Finish" in accentInk (finishing completes the workout, so it carries the accent). */
@Composable
internal fun FinishTextButton(onFinish: () -> Unit, modifier: Modifier = Modifier) {
    TextButton(
        onClick = onFinish,
        modifier = modifier.heightIn(min = Sizes.touchMin).testTag(TestIds.SESSION_FINISH),
    ) {
        Text(
            stringResource(R.string.session_finish),
            style = MaterialTheme.typography.labelLarge,
            color = YbColors.accentInk,
        )
    }
}

/**
 * The numbered course (`.course`): done dots fill with the split's hue, the current one is ringed and larger.
 * [onSelect] null = read-only (the summary).
 */
@Composable
internal fun CourseStrip(course: List<CourseStep>, hue: Color, onSelect: ((String) -> Unit)?) {
    val fits = course.size <= COURSE_FITS
    val description = stringResource(
        R.string.session_course_description,
        course.indexOfFirst { it.current } + 1,
        course.size,
        course.count { it.done },
    )
    Row(
        Modifier
            .fillMaxWidth()
            .then(if (fits) Modifier else Modifier.horizontalScroll(rememberScrollState()))
            .semantics { contentDescription = description }
            .testTag(TestIds.SESSION_COURSE),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        course.forEachIndexed { index, step ->
            if (index > 0) {
                val line = Modifier.height(YbTokens.Border.strong)
                    .background(if (course[index - 1].done) hue else MaterialTheme.colorScheme.outlineVariant)
                Box(if (fits) line.weight(1f) else line.width(LocalSpacing.current.lg))
            }
            CourseDot(step, hue, onSelect?.let { select -> { select(step.workoutExerciseId) } })
        }
    }
}

/** [onClick] null = not a target of its own (read-only, or its row is the target). */
@Composable
internal fun CourseDot(step: CourseStep, hue: Color, onClick: (() -> Unit)?) {
    val size = if (step.current) YbTokens.Space.xl4 else YbTokens.Space.xl3
    val dot = Modifier.size(size).clip(CircleShape)
    val (look, textColor) = when {
        step.current -> dot.background(hue.copy(alpha = YbTokens.Color.Split.tintAlpha))
            .border(YbTokens.Border.strong, hue, CircleShape) to MaterialTheme.colorScheme.onSurface

        step.done -> dot.background(hue) to MaterialTheme.colorScheme.background

        else -> dot.border(YbTokens.Border.strong, MaterialTheme.colorScheme.outline, CircleShape) to
            YbColors.textTertiary
    }
    Box(
        Modifier
            .size(Sizes.touchMin)
            .then(
                if (onClick == null) {
                    Modifier
                } else {
                    Modifier.selectable(selected = step.current, role = Role.Tab, onClick = onClick)
                        .semantics { contentDescription = "${step.number}. ${step.name}" }
                },
            ),
        contentAlignment = Alignment.Center,
    ) {
        Box(look, contentAlignment = Alignment.Center) {
            Text(
                "${step.number}",
                style = numeralAt(
                    if (step.current) MaterialTheme.typography.titleLarge else MaterialTheme.typography.labelLarge,
                ),
                color = textColor,
            )
        }
    }
}

@Composable
private fun ExerciseHeader(current: CurrentExercise, onSwap: () -> Unit) {
    Row(verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(LocalSpacing.current.sm)) {
        Column(Modifier.weight(1f)) {
            Text(current.position, style = MaterialTheme.typography.bodySmall, color = YbColors.textTertiary)
            Text(
                current.name,
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.semantics { heading() }.testTag(TestIds.SESSION_EXERCISE_NAME),
            )
            current.hint?.let {
                Text(
                    it,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.testTag(TestIds.SESSION_HINT),
                )
            }
        }
        FilledTonalIconButton(
            onClick = onSwap,
            colors = IconButtonDefaults.filledTonalIconButtonColors(
                containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                contentColor = MaterialTheme.colorScheme.onSurface,
            ),
            modifier = Modifier.size(Sizes.touchMin).testTag(TestIds.SESSION_SWAP),
        ) {
            Icon(painterResource(R.drawable.ic_swap_horiz), contentDescription = stringResource(R.string.session_swap))
        }
    }
}

/**
 * The steppers edit the next set to log ([CurrentExercise.next]); all done = disabled. Stacked on a phone, side by
 * side ([sideBySide]) on the tabletop's bottom half.
 */
@Composable
internal fun CurrentSteppers(
    current: CurrentExercise,
    unit: String,
    actions: SessionActions,
    onTypeWeight: (String) -> Unit,
    onTypeReps: (String) -> Unit,
    sideBySide: Boolean = false,
) {
    val next = current.next
    val enabled = next != null
    val id = next?.setId.orEmpty()
    val steppers: @Composable (Modifier) -> Unit = { each ->
        if (current.timeBased) {
            Stepper(next?.duration.orEmpty(), "", StepperSpec.Duration, {
                actions.onDurationStep(id, it)
            }, each, enabled = enabled)
        } else {
            Stepper(
                next?.weight.orEmpty(),
                unit,
                StepperSpec.Weight,
                { actions.onWeightStep(id, it) },
                each,
                enabled = enabled,
                onValueClick = { onTypeWeight(id) },
            )
            Stepper(
                next?.repsText.orEmpty(),
                stringResource(R.string.session_unit_reps),
                StepperSpec.Reps,
                { actions.onRepsStep(id, it) },
                each,
                enabled = enabled,
                onValueClick = { onTypeReps(id) },
            )
        }
    }
    if (sideBySide) {
        Row(horizontalArrangement = Arrangement.spacedBy(YbTokens.Space.xl5)) { steppers(Modifier.weight(1f)) }
    } else {
        Column(verticalArrangement = Arrangement.spacedBy(LocalSpacing.current.sm)) { steppers(Modifier) }
    }
}

@Composable
private fun MoreRow(onAddSet: () -> Unit, onAddExercise: () -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(LocalSpacing.current.sm)) {
        TonalAction(stringResource(R.string.session_add_set), TestIds.SESSION_ADD_SET, onAddSet)
        TonalAction(stringResource(R.string.session_add_exercise), TestIds.SESSION_ADD_EXERCISE, onAddExercise)
    }
}

@Composable
private fun RowScope.TonalAction(text: String, tag: String, onClick: () -> Unit) = YbButton(
    text = text,
    onClick = onClick,
    style = YbButtonStyle.TONAL,
    icon = R.drawable.ic_add,
    modifier = Modifier.weight(1f).testTag(tag),
)

/** An empty workout (the + on Workouts) before its first exercise. */
@Composable
internal fun EmptySession(onAddExercise: () -> Unit) {
    val spacing = LocalSpacing.current
    Column(
        Modifier.fillMaxWidth().padding(vertical = spacing.xl3),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(spacing.md),
    ) {
        Text(
            stringResource(R.string.session_empty_title),
            style = MaterialTheme.typography.titleLarge,
            modifier = Modifier.semantics { heading() },
        )
        Text(
            stringResource(R.string.session_empty_body),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        YbButton(
            text = stringResource(R.string.session_add_exercise),
            onClick = onAddExercise,
            style = YbButtonStyle.FILLED,
            icon = R.drawable.ic_add,
            modifier = Modifier.testTag(TestIds.SESSION_ADD_EXERCISE),
        )
    }
}

@Composable
private fun RemoveSetDialog(number: Int, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.semantics { testTagsAsResourceId = true },
        title = { Text(stringResource(R.string.session_remove_set_title, number)) },
        text = { Text(stringResource(R.string.session_remove_set_body)) },
        confirmButton = {
            TextButton(
                onClick = {
                    onConfirm()
                    onDismiss()
                },
                modifier = Modifier.testTag(TestIds.SESSION_REMOVE_SET_CONFIRM),
            ) { Text(stringResource(R.string.session_remove_set), color = MaterialTheme.colorScheme.error) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.session_cancel), color = MaterialTheme.colorScheme.onSurface)
            }
        },
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
    )
}

@PreviewLightDark
@Preview(name = "Font 2.0", fontScale = 2f, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun SessionScreenPreview() = YeahBuddyTheme {
    SessionScreen(WorkoutPreviewData.session, SessionActions.None, onCollapse = {})
}

@Preview(name = "Empty workout", uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun SessionEmptyPreview() = YeahBuddyTheme {
    SessionScreen(WorkoutPreviewData.empty, SessionActions.None, onCollapse = {})
}

@Preview(name = "Time-based", uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun SessionPlankPreview() = YeahBuddyTheme {
    SessionScreen(WorkoutPreviewData.plank, SessionActions.None, onCollapse = {})
}
