// The session screen as a user drives it, on the JVM with Robolectric: a display-ready ActiveSession in, and each
// tap must reach the right SessionActions callback with the right set.
package app.yeahbuddy.android.ui.workout

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import app.yeahbuddy.android.ui.theme.YeahBuddyTheme
import app.yeahbuddy.testing.TestIds
import app.yeahbuddy.workout.ActiveSession
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.Test
import kotlin.test.assertEquals

@RunWith(RobolectricTestRunner::class)
class SessionScreenTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val calls = mutableListOf<String>()
    private val actions = SessionActions.None.copy(
        onCompleteSet = { calls += "complete" },
        onToggleSet = { calls += "toggle $it" },
        onWeightStep = { id, steps -> calls += "weight $id $steps" },
        onRepsStep = { id, steps -> calls += "reps $id $steps" },
        onDurationStep = { id, steps -> calls += "time $id $steps" },
        onWeightEntered = { id, text -> calls += "typed weight $id $text" },
        onAddSet = { calls += "add set $it" },
        onFinish = { calls += "finish" },
    )

    private fun show(session: ActiveSession = WorkoutPreviewData.session, onCollapse: () -> Unit = {}) =
        compose.setContent { YeahBuddyTheme { SessionScreen(session, actions, onCollapse = onCollapse) } }

    @Test
    fun given_session_when_shown_then_clockTitleExerciseAndHintFromTheStore() {
        show()

        compose.onNodeWithTag(TestIds.SESSION_CLOCK).assertIsDisplayed()
        compose.onNodeWithText("24:18").assertIsDisplayed()
        compose.onNodeWithText("Pull day").assertIsDisplayed()
        compose.onNodeWithText("Exercise 3 of 6 · set 3 of 4").assertIsDisplayed()
        compose.onNodeWithTag(TestIds.SESSION_HINT).assertIsDisplayed()
        assertEquals(4, compose.onAllNodesWithTag(TestIds.SESSION_SET_ROW).fetchSemanticsNodes().size)
    }

    @Test
    fun given_nextSet_when_completeSetTapped_then_completeIntentSent() {
        show()

        compose.onNodeWithTag(TestIds.SESSION_COMPLETE_SET).assertIsEnabled().performClick()

        assertEquals(listOf("complete"), calls)
    }

    @Test
    fun given_steppers_when_tapped_then_stepTheNextSet_withSpokenLabels() {
        show()

        compose.onNodeWithContentDescription("Increase weight").performClick()
        compose.onNodeWithContentDescription("Decrease weight").performClick()
        compose.onNodeWithContentDescription("Increase reps").performClick()
        compose.onNodeWithContentDescription("Decrease reps").performClick()

        assertEquals(listOf("weight set3 1", "weight set3 -1", "reps set3 1", "reps set3 -1"), calls)
    }

    @Test
    fun given_weight_when_numberTappedAndTyped_then_typedValueSentForThatSet() {
        show()

        compose.onNodeWithTag(TestIds.SESSION_WEIGHT_VALUE).performClick()
        compose.onNodeWithTag(TestIds.SESSION_KEYPAD_FIELD).performTextReplacement("62.5")
        compose.onNodeWithTag(TestIds.SESSION_KEYPAD_DONE).performClick()

        assertEquals(listOf("typed weight set3 62.5"), calls)
        compose.onNodeWithTag(TestIds.SESSION_KEYPAD_FIELD).assertDoesNotExist()
    }

    @Test
    fun given_doneSet_when_itsCheckTapped_then_toggled() {
        show()

        compose.onAllNodesWithTag(TestIds.SESSION_SET_CHECK)[0].performScrollTo().performClick()

        assertEquals(listOf("toggle set1"), calls)
    }

    @Test
    fun given_session_when_collapseOrFinishTapped_then_callbacksRun() {
        var collapsed = 0
        show(onCollapse = { collapsed++ })

        compose.onNodeWithContentDescription("Collapse session").performClick()
        compose.onNodeWithTag(TestIds.SESSION_FINISH).performClick()

        assertEquals(1, collapsed)
        assertEquals(listOf("finish"), calls)
    }

    @Test
    fun given_addSetTapped_when_shown_then_addsToTheCurrentExercise() {
        show()

        compose.onNodeWithTag(TestIds.SESSION_ADD_SET).performScrollTo().performClick()

        assertEquals(listOf("add set we3"), calls)
    }

    @Test
    fun given_emptyWorkout_when_shown_then_addExerciseOffered_andCompleteSetDisabled() {
        show(WorkoutPreviewData.empty)

        compose.onNodeWithText("Add your first exercise").assertIsDisplayed()
        compose.onNodeWithTag(TestIds.SESSION_ADD_EXERCISE).assertIsDisplayed()
        compose.onNodeWithTag(TestIds.SESSION_COMPLETE_SET).assertIsNotEnabled()
        compose.onNodeWithTag(TestIds.SESSION_WEIGHT_PLUS).assertDoesNotExist()
    }

    @Test
    fun given_timeBasedExercise_when_shown_then_durationStepperInsteadOfWeightAndReps() {
        show(WorkoutPreviewData.plank)

        compose.onNodeWithTag(TestIds.SESSION_DURATION_VALUE).assertIsDisplayed()
        compose.onNodeWithTag(TestIds.SESSION_WEIGHT_VALUE).assertDoesNotExist()
        compose.onNodeWithContentDescription("Increase time").performClick()

        assertEquals(listOf("time set3 1"), calls)
    }

    @Test
    fun given_allSetsDone_when_shown_then_completeSetDisabled() {
        val allDone = WorkoutPreviewData.session.copy(
            current = WorkoutPreviewData.current.copy(
                sets = WorkoutPreviewData.current.sets.map { it.copy(completed = true) },
                nextSetId = null,
            ),
        )
        show(allDone)

        compose.onNodeWithTag(TestIds.SESSION_COMPLETE_SET).assertIsNotEnabled()
        compose.onNodeWithTag(TestIds.SESSION_WEIGHT_PLUS).assertIsNotEnabled()
    }
}
