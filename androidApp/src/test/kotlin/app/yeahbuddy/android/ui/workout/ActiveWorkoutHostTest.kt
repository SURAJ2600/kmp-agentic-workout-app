// The open-workout layer: collapsed = mini bar under the app content, expanded = the full-screen session.
// The real back gesture is checked on the emulator: under Robolectric, back handlers never receive a simulated Back
// (see AppShellTest), so here the collapse button stands in for it (both call the same onCollapse).
package app.yeahbuddy.android.ui.workout

import androidx.activity.ComponentActivity
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import app.yeahbuddy.android.ui.theme.YeahBuddyTheme
import app.yeahbuddy.testing.TestIds
import app.yeahbuddy.workout.ActiveWorkoutState
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.Test
import kotlin.test.assertEquals

@RunWith(RobolectricTestRunner::class)
class ActiveWorkoutHostTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private var skipped = 0

    private fun host(state: ActiveWorkoutState, startExpanded: Boolean = false) = compose.setContent {
        YeahBuddyTheme {
            var expanded by remember { mutableStateOf(startExpanded) }
            ActiveWorkoutHost(
                state = state,
                expanded = expanded,
                actions = SessionActions.None.copy(onSkipRest = { skipped++ }),
                onExpand = { expanded = true },
                onCollapse = { expanded = false },
            ) { miniBar ->
                Text("tabs")
                miniBar()
            }
        }
    }

    @Test
    fun given_noWorkout_when_shown_then_noMiniBarAndNoSession() {
        host(ActiveWorkoutState.None)

        compose.onNodeWithText("tabs").assertIsDisplayed()
        compose.onNodeWithTag(TestIds.MINI_BAR).assertDoesNotExist()
        compose.onNodeWithTag(TestIds.SESSION_SCREEN).assertDoesNotExist()
    }

    @Test
    fun given_collapsedWorkout_when_miniBarTapped_then_sessionOpens() {
        host(ActiveWorkoutState.Active(WorkoutPreviewData.session))

        compose.onNodeWithTag(TestIds.MINI_BAR_EXPAND).performClick()

        compose.onNodeWithTag(TestIds.SESSION_SCREEN).assertIsDisplayed()
        compose.onNodeWithTag(TestIds.MINI_BAR).assertDoesNotExist()
    }

    @Test
    fun given_openSession_when_collapsed_then_miniBarBack() {
        host(ActiveWorkoutState.Active(WorkoutPreviewData.session), startExpanded = true)

        compose.onNodeWithTag(TestIds.SESSION_COLLAPSE).performClick()

        compose.onNodeWithTag(TestIds.MINI_BAR).assertIsDisplayed()
        compose.onNodeWithTag(TestIds.SESSION_SCREEN).assertDoesNotExist()
    }

    @Test
    fun given_resting_when_miniBarShown_then_restCountdownAndSkip() {
        host(ActiveWorkoutState.Active(WorkoutPreviewData.resting))

        compose.onNodeWithText("Rest 0:48").assertIsDisplayed()
        compose.onNodeWithTag(TestIds.MINI_BAR_SKIP).performClick()

        assertEquals(1, skipped)
    }

    @Test
    fun given_notResting_when_miniBarShown_then_noSkip() {
        host(ActiveWorkoutState.Active(WorkoutPreviewData.session))

        compose.onNodeWithTag(TestIds.MINI_BAR_SKIP).assertDoesNotExist()
    }
}
