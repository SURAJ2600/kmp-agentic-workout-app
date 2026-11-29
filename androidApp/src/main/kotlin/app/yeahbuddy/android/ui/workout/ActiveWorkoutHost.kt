// Puts the open workout on top of the whole app. While a workout is open it is either EXPANDED (the full-screen
// session over the tabs) or COLLAPSED (the 64dp mini bar above the tab bar, on every tab). Back — with Android 14's
// predictive back preview — collapses it; nothing is lost because the workout lives in the shared store + DB.
//
// ActiveWorkoutRoute is the ONE place that collects ActiveWorkoutStore's events (a Channel: one collector):
//  - Opened → expand;  AlreadyActive → "Resume / Discard and start new";  NotFound → a short message.
//  - PrAchieved → the PR celebration at the top of the session for a few seconds (+ haptic).
//  - ConfirmFinish → the finish sheet (s-finish);  Discarded → collapse.
//  - Finished → the summary (s-summary), then — once, after the first workout, if Android still needs to ask —
//    the notification pre-prompt (s-notif-prompt). Both are full-screen layers over the app and survive rotation.
// A tap on the rest notification (OpenSessionRequests) expands the session once the workout is loaded.
package app.yeahbuddy.android.ui.workout

import androidx.activity.compose.BackHandler
import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.yeahbuddy.android.R
import app.yeahbuddy.android.ui.theme.generated.YbTokens
import app.yeahbuddy.android.workout.OpenSessionRequests
import app.yeahbuddy.testing.TestIds
import app.yeahbuddy.workout.ActiveWorkoutEvent
import app.yeahbuddy.workout.ActiveWorkoutState
import app.yeahbuddy.workout.CurrentExercise
import app.yeahbuddy.workout.FinishConfirm
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import org.koin.compose.koinInject
import org.koin.compose.viewmodel.koinViewModel

/** How far the session shrinks while the back gesture is dragged (Material's predictive back is ~10%). */
private const val BACK_SCALE = 0.1f
private const val PR_SHOWN_MS = 4_000L

/** A dialog or sheet the host is showing over the session. */
sealed interface HostDialog {
    data object AlreadyActive : HostDialog

    data object NotFound : HostDialog

    /** The s-finish sheet. */
    data class Finish(val confirm: FinishConfirm) : HostDialog
}

/**
 * [content] is the app (the tabs); it gets the mini bar to place above its tab bar (empty while no workout is open
 * or the session is expanded).
 */
@Composable
fun ActiveWorkoutRoute(
    modifier: Modifier = Modifier,
    viewModel: SessionViewModel = koinViewModel(),
    addSwapSheet: @Composable (AddSwapMode, CurrentExercise?, () -> Unit) -> Unit = { mode, current, onDismiss ->
        AddSwapRoute(mode, current, viewModel.actions, onDismiss)
    },
    openRequests: OpenSessionRequests = koinInject(),
    summary: @Composable (workoutId: String, split: String?, onDone: () -> Unit) -> Unit = { id, split, onDone ->
        SummaryRoute(id, split, onDone)
    },
    notificationPrompt: @Composable (onClose: () -> Unit) -> Unit = { NotificationPromptRoute(it) },
    content: @Composable (miniBar: @Composable () -> Unit) -> Unit,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    var expanded by rememberSaveable { mutableStateOf(false) }
    var dialog by remember { mutableStateOf<HostDialog?>(null) }
    var pr by remember { mutableStateOf<ActiveWorkoutEvent.PrAchieved?>(null) }
    val after = rememberFinishedLayers()
    val context = LocalContext.current
    // The last open workout's split: by the time Finished arrives the state may already be None.
    var split by remember { mutableStateOf<String?>(null) }
    (state as? ActiveWorkoutState.Active)?.session?.let { active -> SideEffect { split = active.split } }

    LaunchedEffect(viewModel) {
        viewModel.events.collect { event ->
            when (event) {
                is ActiveWorkoutEvent.Opened -> expanded = true

                is ActiveWorkoutEvent.AlreadyActive -> dialog = HostDialog.AlreadyActive

                ActiveWorkoutEvent.NotFound -> dialog = HostDialog.NotFound

                is ActiveWorkoutEvent.PrAchieved -> pr = event

                is ActiveWorkoutEvent.ConfirmFinish -> dialog = HostDialog.Finish(event.confirm)

                is ActiveWorkoutEvent.Finished -> {
                    expanded = false
                    after.summaryOf = event.workoutId
                    after.split = split
                    after.promptNext = event.showNotificationPrompt && notificationPermissionNeeded(context)
                }

                ActiveWorkoutEvent.Discarded -> expanded = false
            }
        }
    }
    pr?.let { shown ->
        LaunchedEffect(shown) {
            delay(PR_SHOWN_MS)
            pr = null
        }
    }
    OpenSessionOnRequest(openRequests, state) { expanded = true }

    Box(modifier.fillMaxSize()) {
        ActiveWorkoutHost(
            state = state,
            expanded = expanded,
            actions = viewModel.actions,
            onExpand = { expanded = true },
            onCollapse = { expanded = false },
            banner = { pr?.let { PrCelebration(it) } },
            addSwapSheet = addSwapSheet,
            content = content,
        )
        FinishedOverlays(after, summary, notificationPrompt)
    }
    dialog?.let {
        HostDialogs(
            dialog = it,
            onDismiss = { dialog = null },
            onResume = { expanded = true },
            onDiscardAndStartNew = viewModel::onDiscardAndStartNew,
            onFinishConfirm = viewModel::onFinishConfirmed,
            onDiscard = viewModel::onDiscard,
        )
    }
}

/** What follows a finished workout: its summary, then maybe the notification pre-prompt. Saveable (rotation). */
@Stable
internal class FinishedLayers(
    summaryOf: MutableState<String?>,
    split: MutableState<String?>,
    promptNext: MutableState<Boolean>,
    prompt: MutableState<Boolean>,
) {
    /** The workout whose summary is open. */
    var summaryOf by summaryOf

    /** Its split, remembered from the session before it closed (the summary is coloured by it). */
    var split by split

    /** Show the pre-prompt when the summary closes. */
    var promptNext by promptNext

    /** The pre-prompt is open. */
    var prompt by prompt

    fun closeSummary() {
        summaryOf = null
        prompt = promptNext
        promptNext = false
    }
}

@Composable
internal fun rememberFinishedLayers() = FinishedLayers(
    rememberSaveable { mutableStateOf(null) },
    rememberSaveable { mutableStateOf(null) },
    rememberSaveable { mutableStateOf(false) },
    rememberSaveable { mutableStateOf(false) },
)

/** The summary, then (if due) the pre-prompt, each closing with Back too. */
@Composable
internal fun FinishedOverlays(
    after: FinishedLayers,
    summary: @Composable (workoutId: String, split: String?, onDone: () -> Unit) -> Unit,
    notificationPrompt: @Composable (onClose: () -> Unit) -> Unit,
) {
    after.summaryOf?.let { id ->
        BackHandler { after.closeSummary() }
        summary(id, after.split) { after.closeSummary() }
    }
    if (after.prompt) {
        BackHandler { after.prompt = false }
        notificationPrompt { after.prompt = false }
    }
}

/** Expands the session when the rest notification was tapped — once the workout is loaded; dropped if none. */
@Composable
private fun OpenSessionOnRequest(requests: OpenSessionRequests, state: ActiveWorkoutState, onOpen: () -> Unit) {
    val pending by requests.pending.collectAsStateWithLifecycle()
    val open by rememberUpdatedState(onOpen)
    LaunchedEffect(pending, state is ActiveWorkoutState.Active, state is ActiveWorkoutState.None) {
        if (!pending) return@LaunchedEffect
        when (state) {
            is ActiveWorkoutState.Active -> {
                open()
                requests.consume()
            }

            ActiveWorkoutState.None -> requests.consume()

            ActiveWorkoutState.Loading -> Unit // wait for the DB
        }
    }
}

/** Stateless: the session layer or the mini bar for [state], over [content]. */
@Composable
fun ActiveWorkoutHost(
    state: ActiveWorkoutState,
    expanded: Boolean,
    actions: SessionActions,
    onExpand: () -> Unit,
    onCollapse: () -> Unit,
    modifier: Modifier = Modifier,
    banner: @Composable () -> Unit = {},
    addSwapSheet: @Composable (AddSwapMode, CurrentExercise?, () -> Unit) -> Unit = { _, _, _ -> },
    content: @Composable (miniBar: @Composable () -> Unit) -> Unit,
) {
    val session = (state as? ActiveWorkoutState.Active)?.session
    Box(modifier.fillMaxSize()) {
        content {
            if (session != null && !expanded) MiniBar(session, onExpand = onExpand, onSkipRest = actions.onSkipRest)
        }
        AnimatedVisibility(
            visible = session != null && expanded,
            enter = slideInVertically(tween(YbTokens.Motion.base)) { it },
            exit = slideOutVertically(tween(YbTokens.Motion.base)) { it },
        ) {
            session?.let {
                var backProgress by remember { mutableFloatStateOf(0f) }
                PredictiveBackHandler { progress ->
                    try {
                        progress.collect { backProgress = it.progress }
                        onCollapse()
                    } catch (e: CancellationException) {
                        backProgress = 0f // the user let go without going back
                        throw e
                    }
                }
                AdaptiveSession(
                    session = it,
                    actions = actions,
                    onCollapse = onCollapse,
                    banner = banner,
                    addSwapSheet = addSwapSheet,
                    modifier = Modifier.graphicsLayer {
                        val scale = 1f - BACK_SCALE * backProgress
                        scaleX = scale
                        scaleY = scale
                        transformOrigin = androidx.compose.ui.graphics.TransformOrigin(0.5f, 1f)
                    },
                )
            }
        }
    }
}

@Composable
private fun HostDialogs(
    dialog: HostDialog,
    onDismiss: () -> Unit,
    onResume: () -> Unit,
    onDiscardAndStartNew: () -> Unit,
    onFinishConfirm: () -> Unit,
    onDiscard: () -> Unit,
) {
    when (dialog) {
        HostDialog.AlreadyActive -> HostAlert(
            title = stringResource(R.string.already_active_title),
            body = stringResource(R.string.already_active_body),
            confirm = stringResource(R.string.already_active_resume) to TestIds.ALREADY_ACTIVE_RESUME,
            onConfirm = onResume,
            dismiss = stringResource(R.string.already_active_discard) to TestIds.ALREADY_ACTIVE_DISCARD,
            onDismissButton = onDiscardAndStartNew,
            onDismiss = onDismiss,
            dismissIsDanger = true,
        )

        HostDialog.NotFound -> HostAlert(
            title = stringResource(R.string.start_not_found_title),
            body = stringResource(R.string.start_not_found_body),
            confirm = stringResource(R.string.session_ok) to TestIds.HOST_NOTICE_OK,
            onConfirm = {},
            onDismiss = onDismiss,
        )

        is HostDialog.Finish -> FinishSheet(
            confirm = dialog.confirm,
            onFinish = onFinishConfirm,
            onDiscard = onDiscard,
            onDismiss = onDismiss,
        )
    }
}

@Composable
private fun HostAlert(
    title: String,
    body: String,
    confirm: Pair<String, String>,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    dismiss: Pair<String, String>? = null,
    onDismissButton: () -> Unit = {},
    dismissIsDanger: Boolean = false,
) {
    val text = MaterialTheme.colorScheme.onSurface
    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.semantics { testTagsAsResourceId = true },
        title = { Text(title) },
        text = { Text(body) },
        confirmButton = {
            TextButton(
                onClick = {
                    onConfirm()
                    onDismiss()
                },
                modifier = Modifier.testTag(confirm.second),
            ) { Text(confirm.first, color = text) }
        },
        dismissButton = dismiss?.let { (label, tag) ->
            {
                TextButton(
                    onClick = {
                        onDismissButton()
                        onDismiss()
                    },
                    modifier = Modifier.testTag(tag),
                ) { Text(label, color = if (dismissIsDanger) MaterialTheme.colorScheme.error else text) }
            }
        },
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
    )
}
