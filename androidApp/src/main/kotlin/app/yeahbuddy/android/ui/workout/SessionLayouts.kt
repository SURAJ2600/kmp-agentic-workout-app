// Which session layout the window gets — decided by window size and fold posture, never by device or orientation:
//  - TABLETOP (s-ad-tabletop, s-ad-rest): a foldable half-open with a horizontal fold (WindowManager's
//    FoldingFeature HALF_OPENED + HORIZONTAL, read through Material 3 adaptive's windowPosture). Top half = output
//    only (the numbers, readable from 2 m), bottom half = every control; split at the fold's bounds with space.lg on
//    each side, so nothing sits on the crease. While resting the whole screen becomes the rest timer.
//  - EXPANDED (s-ad-session, ≥ 840dp): the course becomes a vertical supporting pane on the left; logging stays on
//    the right with the same steppers, rows and orange Complete set. A vertical fold sets where the panes meet.
//  - COMPACT: SessionScreen as on a phone.
// The state is all in the store, so folding or unfolding (a configuration change) never loses the active set.
package app.yeahbuddy.android.ui.workout

import android.content.res.Configuration
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.adaptive.currentWindowAdaptiveInfo
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.window.core.layout.WindowSizeClass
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
import app.yeahbuddy.workout.RestState
import app.yeahbuddy.workout.SetRow

/** The tabletop's "80 kg × 8" is numeralXL × 2 (design: 132 on 64); the rest countdown × 3.4 (220). */
private const val TABLETOP_SET_SCALE = 2f
private const val TABLETOP_REST_SCALE = 3.4f

/** The unit inside "80 kg × 8" (design 40 on 132): a little over a quarter of the numbers. */
private const val TABLETOP_UNIT_SHARE = 0.3f

internal enum class SessionLayout { COMPACT, EXPANDED, TABLETOP }

/** The layout for a window: tabletop wins (a half-open foldable can also be expanded), then width. */
internal fun sessionLayout(expandedWidth: Boolean, tabletop: Boolean): SessionLayout = when {
    tabletop -> SessionLayout.TABLETOP
    expandedWidth -> SessionLayout.EXPANDED
    else -> SessionLayout.COMPACT
}

/** The layout plus the fold's bounds in window pixels (null = no fold to avoid). */
internal data class SessionPosture(val layout: SessionLayout, val fold: Rect?)

@Composable
internal fun rememberSessionPosture(): SessionPosture {
    val info = currentWindowAdaptiveInfo()
    val expanded = info.windowSizeClass.isWidthAtLeastBreakpoint(WindowSizeClass.WIDTH_DP_EXPANDED_LOWER_BOUND)
    val layout = sessionLayout(expanded, info.windowPosture.isTabletop)
    val fold = info.windowPosture.hingeList.firstOrNull {
        if (layout == SessionLayout.TABLETOP) !it.isVertical else it.isVertical
    }?.bounds
    return SessionPosture(layout, fold)
}

/** The session in the layout this window calls for. Same parameters as [SessionScreen]. */
@Composable
fun AdaptiveSession(
    session: ActiveSession,
    actions: SessionActions,
    onCollapse: () -> Unit,
    modifier: Modifier = Modifier,
    banner: @Composable () -> Unit = {},
    addSwapSheet: @Composable (mode: AddSwapMode, current: CurrentExercise?, onDismiss: () -> Unit) -> Unit =
        { _, _, _ -> },
) {
    val posture = rememberSessionPosture()
    when (posture.layout) {
        SessionLayout.COMPACT -> SessionScreen(session, actions, onCollapse, modifier, banner, addSwapSheet)

        SessionLayout.EXPANDED ->
            ExpandedSession(session, actions, onCollapse, posture.fold, modifier, banner, addSwapSheet)

        SessionLayout.TABLETOP -> TabletopSession(session, actions, posture.fold, modifier, banner, addSwapSheet)
    }
}

// ---- Expanded: supporting pane (s-ad-session) ----

@Composable
internal fun ExpandedSession(
    session: ActiveSession,
    actions: SessionActions,
    onCollapse: () -> Unit,
    fold: Rect?,
    modifier: Modifier = Modifier,
    banner: @Composable () -> Unit = {},
    addSwapSheet: @Composable (mode: AddSwapMode, current: CurrentExercise?, onDismiss: () -> Unit) -> Unit =
        { _, _, _ -> },
) {
    val spacing = LocalSpacing.current
    val ui = rememberSessionUi()
    Surface(modifier.fillMaxSize().testTag(TestIds.SESSION_SCREEN), color = MaterialTheme.colorScheme.background) {
        Box {
            FoldRow(
                fold = fold,
                defaultStart = YbTokens.Layout.Pane.supporting,
                modifier = Modifier.windowInsetsPadding(WindowInsets.safeDrawing),
                start = {
                    CoursePane(session, actions, onCollapse, onAddExercise = { ui.sheet = AddSwapMode.ADD })
                },
                end = {
                    Column(Modifier.fillMaxSize()) {
                        Row(
                            Modifier.fillMaxWidth().heightIn(min = YbTokens.Space.xl6).padding(end = spacing.xs),
                            horizontalArrangement = Arrangement.End,
                            verticalAlignment = Alignment.CenterVertically,
                        ) { FinishTextButton(actions.onFinish) }
                        Column(
                            Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = spacing.xl),
                            verticalArrangement = Arrangement.spacedBy(spacing.lg),
                        ) {
                            banner.unlessRestSheet(session, ui)()
                            CurrentOrEmpty(session, actions, ui)
                        }
                        RestHiddenBar(session, actions, ui)
                        CompleteSetButton(
                            session,
                            actions,
                            Modifier.fillMaxWidth().padding(horizontal = spacing.xl, vertical = spacing.md),
                        )
                    }
                },
            )
            RestOverlay(session, actions, ui)
            BannerOverRest(session, ui, banner)
        }
    }
    SessionOverlays(session, actions, ui, addSwapSheet)
}

/** While this rest's sheet is pushed aside: the 64dp bar (tap it to bring the sheet back). */
@Composable
private fun RestHiddenBar(session: ActiveSession, actions: SessionActions, ui: SessionUi) {
    val rest = session.rest ?: return
    if (ui.restHiddenFor == rest.setId) {
        MiniBar(session, onExpand = { ui.restHiddenFor = null }, onSkipRest = actions.onSkipRest)
    }
}

/** The left pane: collapse · clock · title, "Exercise 3 of 6", every exercise in a vertical course, Add exercise. */
@Composable
private fun CoursePane(
    session: ActiveSession,
    actions: SessionActions,
    onCollapse: () -> Unit,
    onAddExercise: () -> Unit,
) {
    val spacing = LocalSpacing.current
    val hue = splitAccent(session.split)
    Column(
        Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .verticalScroll(rememberScrollState())
            .padding(bottom = spacing.lg),
    ) {
        SessionTopBar(session, onCollapse, onFinish = null, Modifier.padding(horizontal = spacing.xs))
        session.current?.let {
            Text(
                it.position,
                style = MaterialTheme.typography.bodySmall,
                color = YbColors.textTertiary,
                modifier = Modifier.padding(horizontal = spacing.lg, vertical = spacing.xs),
            )
        }
        Column(
            Modifier.padding(horizontal = spacing.sm).testTag(TestIds.SESSION_COURSE),
            verticalArrangement = Arrangement.spacedBy(spacing.xs),
        ) {
            session.course.forEach { step ->
                CourseItem(step, hue) { actions.onSelectExercise(step.workoutExerciseId) }
            }
        }
        YbButton(
            text = stringResource(R.string.session_add_exercise),
            onClick = onAddExercise,
            style = YbButtonStyle.TONAL,
            icon = R.drawable.ic_add,
            modifier = Modifier.padding(spacing.lg).testTag(TestIds.SESSION_ADD_EXERCISE),
        )
    }
}

/** One row of the vertical course: dot, name, and "done" (check in the split hue) or "now". */
@Composable
private fun CourseItem(step: CourseStep, hue: Color, onClick: () -> Unit) {
    val spacing = LocalSpacing.current
    val shape = RoundedCornerShape(YbTokens.Radius.sm)
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = Sizes.setRow)
            .background(if (step.current) MaterialTheme.colorScheme.surfaceContainerHigh else Color.Transparent, shape)
            .selectable(selected = step.current, role = Role.Tab, onClick = onClick)
            .semantics(mergeDescendants = true) {}
            .padding(horizontal = spacing.sm),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(spacing.sm),
    ) {
        CourseDot(step, hue, onClick = null) // the whole row is the target
        Text(
            step.name,
            style = MaterialTheme.typography.titleMedium,
            color = if (step.done || step.current) MaterialTheme.colorScheme.onSurface else YbColors.textSecondary,
            modifier = Modifier.weight(1f),
        )
        when {
            step.done -> Icon(
                painterResource(R.drawable.ic_check),
                contentDescription = stringResource(R.string.session_course_done),
                tint = hue,
            )

            step.current -> Text(
                stringResource(R.string.session_course_now),
                style = MaterialTheme.typography.bodySmall,
                color = YbColors.textTertiary,
            )
        }
    }
}

// ---- Tabletop (s-ad-tabletop, s-ad-rest) ----

@Composable
internal fun TabletopSession(
    session: ActiveSession,
    actions: SessionActions,
    fold: Rect?,
    modifier: Modifier = Modifier,
    banner: @Composable () -> Unit = {},
    addSwapSheet: @Composable (mode: AddSwapMode, current: CurrentExercise?, onDismiss: () -> Unit) -> Unit =
        { _, _, _ -> },
) {
    val ui = rememberSessionUi()
    Surface(modifier.fillMaxSize().testTag(TestIds.SESSION_SCREEN), color = MaterialTheme.colorScheme.background) {
        val rest = session.rest
        val inset = Modifier.windowInsetsPadding(WindowInsets.safeDrawing)
        if (rest != null) {
            FoldColumn(
                fold,
                top = { TabletopRestTop(rest, session) },
                bottom = { TabletopRestBottom(rest, actions) },
                modifier = inset,
            )
        } else {
            FoldColumn(
                fold,
                top = { TabletopSetTop(session, actions, banner) },
                bottom = { TabletopSetBottom(session, actions, ui) },
                modifier = inset,
            )
        }
    }
    SessionOverlays(session, actions, ui, addSwapSheet)
}

/** Output only: clock · title · Finish, the course, then "Barbell row" + 80 kg × 8 at twice numeralXL. */
@Composable
private fun ColumnScope.TabletopSetTop(
    session: ActiveSession,
    actions: SessionActions,
    banner: @Composable () -> Unit,
) {
    val spacing = LocalSpacing.current
    Row(Modifier.fillMaxWidth().heightIn(min = Sizes.touchMin), verticalAlignment = Alignment.CenterVertically) {
        Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(spacing.sm)) {
            Text(session.elapsed, style = numeralAt(MaterialTheme.typography.titleLarge))
            Text(session.title, style = MaterialTheme.typography.bodyLarge)
        }
        FinishTextButton(actions.onFinish)
    }
    if (session.course.isNotEmpty()) CourseStrip(session.course, splitAccent(session.split), actions.onSelectExercise)
    banner()
    val current = session.current ?: return
    Column(
        Modifier.fillMaxWidth().weight(1f),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(current.name, style = MaterialTheme.typography.titleLarge, modifier = Modifier.semantics { heading() })
        current.next?.let { BigSet(it, current.timeBased, session.unitSymbol) }
        current.hint?.let {
            Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** "80 kg × 8" (or "1:00" for a hold): the numbers, the unit smaller and quieter. */
@Composable
private fun BigSet(set: SetRow, timeBased: Boolean, unit: String) {
    val style = countdownStyle(TABLETOP_SET_SCALE)
    val unitStyle = SpanStyle(fontSize = style.fontSize * TABLETOP_UNIT_SHARE, color = YbColors.textSecondary)
    Text(
        buildAnnotatedString {
            if (timeBased) {
                append(set.duration)
            } else {
                if (set.weight.isNotEmpty()) {
                    append(set.weight)
                    withStyle(unitStyle) { append(" $unit ") }
                }
                append("× ${set.repsText}")
            }
        },
        style = style,
        textAlign = TextAlign.Center,
    )
}

/** Every control: steppers side by side, the set rows, Complete set. */
@Composable
private fun ColumnScope.TabletopSetBottom(session: ActiveSession, actions: SessionActions, ui: SessionUi) {
    val spacing = LocalSpacing.current
    Column(
        Modifier.weight(1f).verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(spacing.lg),
    ) {
        val current = session.current
        if (current == null) {
            EmptySession(onAddExercise = { ui.sheet = AddSwapMode.ADD })
        } else {
            val rows = ui.rowActions(actions)
            CurrentSteppers(
                current,
                session.unitSymbol,
                actions,
                onTypeWeight = { id -> current.sets.firstOrNull { it.setId == id }?.let(rows.onEditWeight) },
                onTypeReps = { id -> current.sets.firstOrNull { it.setId == id }?.let(rows.onEditReps) },
                sideBySide = true,
            )
            SetTable(current, session.unitSymbol, rows)
        }
    }
    CompleteSetButton(session, actions, Modifier.fillMaxWidth().padding(top = spacing.md))
}

/** The rest's top half: "Rest · set 4 of 4 next", the countdown across the half, the segments. */
@Composable
private fun ColumnScope.TabletopRestTop(rest: RestState, session: ActiveSession) {
    Column(
        Modifier.fillMaxWidth().weight(1f).testTag(TestIds.REST_PANEL),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(rest.title, style = MaterialTheme.typography.labelMedium)
        RestCountdown(rest, countdownStyle(TABLETOP_REST_SCALE))
        RestSegments(
            rest,
            splitAccent(session.split),
            Modifier.widthIn(max = YbTokens.Layout.MaxWidth.form).padding(top = LocalSpacing.current.md),
        )
    }
}

/** The rest's bottom half: what's next, the lock-screen promise, −15 / +15 / Skip. */
@Composable
private fun ColumnScope.TabletopRestBottom(rest: RestState, actions: SessionActions) {
    val spacing = LocalSpacing.current
    rest.next?.let {
        Text(it, style = MaterialTheme.typography.titleLarge, modifier = Modifier.testTag(TestIds.REST_NEXT))
    }
    Text(
        stringResource(R.string.rest_alert_note),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(top = spacing.sm),
    )
    Box(Modifier.weight(1f))
    RestButtons(actions)
}

// ---- Splitting at the fold ----

/**
 * Top and bottom halves meeting at a horizontal fold ([fold] in window pixels), with space.lg on each side so
 * nothing sits on the crease. No fold reported (or not across this box) = two equal halves.
 */
@Composable
internal fun FoldColumn(
    fold: Rect?,
    top: @Composable ColumnScope.() -> Unit,
    bottom: @Composable ColumnScope.() -> Unit,
    modifier: Modifier = Modifier,
) {
    val spacing = LocalSpacing.current
    val gap = with(LocalDensity.current) { spacing.lg.roundToPx() }
    var originY by remember { mutableFloatStateOf(0f) }
    val pad = Modifier.padding(horizontal = spacing.xl2)
    Layout(
        contents = listOf(
            { Column(pad.padding(top = spacing.sm), content = top) },
            { Column(pad.padding(bottom = spacing.xl3), content = bottom) },
        ),
        modifier = modifier.fillMaxSize().onGloballyPositioned { originY = it.positionInWindow().y },
    ) { (topM, bottomM), constraints ->
        val height = constraints.maxHeight
        val (foldTop, foldBottom) = fold
            ?.let { (it.top - originY).toInt() to (it.bottom - originY).toInt() }
            ?.takeIf { (t, b) -> t in 1 until height && b in t..height }
            ?: (height / 2 to height / 2)
        val topHeight = (foldTop - gap).coerceAtLeast(0)
        val bottomStart = (foldBottom + gap).coerceAtMost(height)
        val width = constraints.maxWidth
        val topPlaceable = topM.single().measure(Constraints.fixed(width, topHeight))
        val bottomPlaceable = bottomM.single().measure(Constraints.fixed(width, height - bottomStart))
        layout(width, height) {
            topPlaceable.place(0, 0)
            bottomPlaceable.place(0, bottomStart)
        }
    }
}

/**
 * A start pane and an end pane side by side. A vertical [fold] sets where they meet (nothing across the hinge);
 * otherwise the start pane is [defaultStart] wide.
 */
@Composable
internal fun FoldRow(
    fold: Rect?,
    defaultStart: Dp,
    start: @Composable () -> Unit,
    end: @Composable () -> Unit,
    modifier: Modifier = Modifier,
) {
    var originX by remember { mutableFloatStateOf(0f) }
    Layout(
        contents = listOf({ Box { start() } }, { Box { end() } }),
        modifier = modifier.fillMaxSize().onGloballyPositioned { originX = it.positionInWindow().x },
    ) { (startM, endM), constraints ->
        val width = constraints.maxWidth
        val height = constraints.maxHeight
        val (left, right) = fold
            ?.let { (it.left - originX).toInt() to (it.right - originX).toInt() }
            ?.takeIf { (l, r) -> l in 1 until width && r in l..width }
            ?: defaultStart.roundToPx().coerceAtMost(width / 2).let { it to it }
        val startPlaceable = startM.single().measure(Constraints.fixed(left, height))
        val endPlaceable = endM.single().measure(Constraints.fixed(width - right, height))
        layout(width, height) {
            startPlaceable.place(0, 0)
            endPlaceable.place(right, 0)
        }
    }
}

@Preview(name = "Expanded", widthDp = 900, heightDp = 840, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun ExpandedSessionPreview() = YeahBuddyTheme {
    ExpandedSession(WorkoutPreviewData.session, SessionActions.None, onCollapse = {}, fold = null)
}

@Preview(name = "Tabletop", widthDp = 840, heightDp = 900, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun TabletopSessionPreview() = YeahBuddyTheme {
    TabletopSession(WorkoutPreviewData.session, SessionActions.None, fold = null)
}

@Preview(name = "Tabletop rest", widthDp = 840, heightDp = 900, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun TabletopRestPreview() = YeahBuddyTheme {
    TabletopSession(WorkoutPreviewData.resting, SessionActions.None, fold = null)
}
