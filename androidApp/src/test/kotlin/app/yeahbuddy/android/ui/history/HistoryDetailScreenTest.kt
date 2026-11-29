// History detail as a user sees it (Robolectric, plain values): the set lines and PR mark, the stats, Repeat, the
// ⋯ › Delete › confirm flow, Closed → back, and Repeat while a workout is open → the app's "Discard and start new"
// dialog (ActiveWorkoutRoute with a stand-in store that answers AlreadyActive).
package app.yeahbuddy.android.ui.history

import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.SemanticsPropertiesAndroid
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import app.yeahbuddy.android.ui.theme.YeahBuddyTheme
import app.yeahbuddy.android.ui.workout.ActiveWorkoutRoute
import app.yeahbuddy.android.ui.workout.SessionViewModel
import app.yeahbuddy.android.workout.OpenSessionRequests
import app.yeahbuddy.history.HistoryDetailState
import app.yeahbuddy.history.HistoryDetailStore
import app.yeahbuddy.testing.TestIds
import app.yeahbuddy.workout.ActiveWorkoutEvent
import app.yeahbuddy.workout.ActiveWorkoutState
import app.yeahbuddy.workout.ActiveWorkoutStore
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.Test
import kotlin.test.assertEquals

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "en-w411dp-h914dp")
class HistoryDetailScreenTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val taps = mutableListOf<String>()
    private val actions = HistoryDetailActions(
        onRepeat = { taps += "repeat" },
        onDelete = { taps += "delete" },
        onCancelDelete = { taps += "cancel" },
        onConfirmDelete = { taps += "confirm" },
    )

    /**
     * The node tagged [tag] inside a `testTagsAsResourceId = true` subtree, so UI Automator (Maestro) sees the tag as
     * its resource id. Popups and dialogs are their own windows and must set it themselves (QA bug 2): no AppShell
     * wraps this test, so only the popup's own flag can match.
     */
    private fun exposedAsResourceId(tag: String) = hasTestTag(tag) and
        hasAnyAncestor(SemanticsMatcher.expectValue(SemanticsPropertiesAndroid.TestTagsAsResourceId, true))

    private fun show(confirmingDelete: Boolean = false, onBack: (() -> Unit)? = {}) = compose.setContent {
        YeahBuddyTheme { HistoryDetailScreen(HistoryPreviewData.detail, confirmingDelete, onBack, actions) }
    }

    @Test
    fun given_workout_when_shown_then_setLinesReadAsWeightTimesReps_withPrAndWarmupMarked() {
        show()

        compose.onNodeWithText("Push day").assertIsDisplayed()
        compose.onNodeWithText("Bench press").assertIsDisplayed()
        compose.onNodeWithText("4 sets").assertIsDisplayed()
        compose.onNodeWithText("70 kg × 8").assertIsDisplayed()
        compose.onNodeWithText("72.5 kg × 8").assertIsDisplayed()
        compose.onNodeWithContentDescription("personal record").assertIsDisplayed() // the one PR set
        compose.onNodeWithContentDescription("Warm-up").assertIsDisplayed()
        assertEquals(2, compose.onAllNodesWithText("42.5 kg × 8").fetchSemanticsNodes().size)
        assertEquals(1, compose.onAllNodesWithText("PR").fetchSemanticsNodes().size)
    }

    @Test
    fun given_workout_when_shown_then_headerStatsAndCalories() {
        show()

        compose.onNodeWithText("58").assertIsDisplayed()
        compose.onNodeWithText("minutes").assertIsDisplayed()
        compose.onNodeWithText("8,460").assertIsDisplayed()
        compose.onNodeWithText("kg volume").assertIsDisplayed()
        compose.onNodeWithText("record").assertIsDisplayed()
        compose.onNodeWithText("~410 kcal estimated").assertIsDisplayed()
        compose.onNodeWithContentDescription("How calories are estimated").performClick()
        compose.onNodeWithText("Estimated from the exercises and the time — not measured").assertIsDisplayed()
    }

    @Test
    fun given_detail_when_repeatTapped_then_repeatAsked() {
        show()

        compose.onNodeWithTag(TestIds.HISTORY_DETAIL_REPEAT).assertIsDisplayed().performClick()

        assertEquals(listOf("repeat"), taps)
    }

    @Test
    fun given_detail_when_menuDeleteTapped_then_deleteAsked() {
        show()

        compose.onNodeWithTag(TestIds.HISTORY_DETAIL_MENU).performClick()
        compose.onNode(exposedAsResourceId(TestIds.HISTORY_DETAIL_DELETE)).assertExists() // E2E taps it by id
        compose.onNodeWithTag(TestIds.HISTORY_DETAIL_DELETE).performClick()

        assertEquals(listOf("delete"), taps)
    }

    @Test
    fun given_confirmingDelete_when_confirmed_or_cancelled_then_storeTold() {
        show(confirmingDelete = true)

        compose.onNodeWithText("Delete this workout?").assertIsDisplayed()
        compose.onNodeWithText("It’s removed from your history and stats on all your devices. This can’t be undone.")
            .assertIsDisplayed()
        compose.onNode(exposedAsResourceId(TestIds.HISTORY_DELETE_CONFIRM)).assertExists() // E2E taps it by id
        compose.onNodeWithText("Cancel").performClick()
        compose.onNodeWithTag(TestIds.HISTORY_DELETE_CONFIRM).performClick()

        assertEquals(listOf("cancel", "confirm"), taps)
    }

    @Test
    fun given_sidePane_when_shown_then_noBackArrow() {
        show(onBack = null)

        compose.onNodeWithContentDescription("Back").assertDoesNotExist()
        compose.onNodeWithTag(TestIds.HISTORY_DETAIL_MENU).assertIsDisplayed()
    }

    @Test
    fun given_route_when_workoutGoneAfterDelete_then_showsThenCloses() {
        val state = MutableStateFlow<HistoryDetailState>(HistoryDetailState.Content(HistoryPreviewData.detail))
        val store = mockk<HistoryDetailStore>(relaxed = true) { every { this@mockk.state } returns state }
        val viewModel = HistoryDetailViewModel(store)
        var closed = 0
        compose.setContent {
            YeahBuddyTheme { HistoryDetailRoute("w1", onBack = {}, onClose = { closed++ }, viewModel = viewModel) }
        }
        compose.onNodeWithText("Push day").assertIsDisplayed()
        verify { store.show("w1") }

        state.value = HistoryDetailState.Closed
        compose.waitForIdle()

        assertEquals(1, closed)
    }

    @Test
    fun given_sharedViewModelLeftOnPreviousWorkout_when_anotherOpened_then_staleStateNeitherShownNorCloses() {
        // The previous workout was deleted (Closed) and its content is gone; show() resets to Loading like the store.
        val state = MutableStateFlow<HistoryDetailState>(HistoryDetailState.Closed)
        val store = mockk<HistoryDetailStore>(relaxed = true) {
            every { this@mockk.state } returns state
            every { show(any()) } answers { state.value = HistoryDetailState.Loading }
        }
        val viewModel = HistoryDetailViewModel(store)
        var closed = 0
        compose.setContent {
            YeahBuddyTheme { HistoryDetailRoute("w2", onBack = {}, onClose = { closed++ }, viewModel = viewModel) }
        }
        compose.waitForIdle()
        assertEquals(0, closed)

        state.value = HistoryDetailState.Content(HistoryPreviewData.detail) // still workout w1's
        compose.onNodeWithText("Push day").assertDoesNotExist()
        state.value = HistoryDetailState.Content(HistoryPreviewData.detail.copy(workoutId = "w2"))
        compose.onNodeWithText("Push day").assertIsDisplayed()
        state.value = HistoryDetailState.Closed
        compose.waitForIdle()
        assertEquals(1, closed)
    }

    @Test
    fun given_workoutAlreadyOpen_when_repeatTapped_then_discardAndStartNewOffered() {
        val events = Channel<ActiveWorkoutEvent>(Channel.UNLIMITED)
        val active = mockk<ActiveWorkoutStore>(relaxed = true) {
            every { state } returns MutableStateFlow(ActiveWorkoutState.None)
            every { this@mockk.events } returns events.receiveAsFlow()
        }
        val session = SessionViewModel(active)
        var repeats = 0
        compose.setContent {
            YeahBuddyTheme {
                ActiveWorkoutRoute(viewModel = session, openRequests = OpenSessionRequests()) {
                    HistoryDetailScreen(
                        HistoryPreviewData.detail,
                        confirmingDelete = false,
                        onBack = {},
                        actions = actions.copy(onRepeat = {
                            repeats++
                            // What the shared store answers while another workout is open.
                            events.trySend(ActiveWorkoutEvent.AlreadyActive("open-one"))
                        }),
                    )
                }
            }
        }

        compose.onNodeWithTag(TestIds.HISTORY_DETAIL_REPEAT).performClick()
        compose.onNodeWithText("A workout is already open").assertIsDisplayed()
        compose.onNodeWithTag(TestIds.ALREADY_ACTIVE_DISCARD).performClick()

        assertEquals(1, repeats)
        verify { active.onDiscardAndStartNew() }
    }
}
