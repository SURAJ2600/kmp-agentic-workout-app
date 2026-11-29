// "Finish workout?" (s-finish): says what will be lost, Finish is the orange action, Discard asks once more; an
// empty workout becomes "Discard empty workout?" with no Finish button.
package app.yeahbuddy.android.ui.workout

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import app.yeahbuddy.android.ui.theme.YeahBuddyTheme
import app.yeahbuddy.testing.TestIds
import app.yeahbuddy.workout.FinishConfirm
import app.yeahbuddy.workout.StatValue
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.Test
import kotlin.test.assertEquals

@RunWith(RobolectricTestRunner::class)
class FinishSheetTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val calls = mutableListOf<String>()

    private fun show(confirm: FinishConfirm) = compose.setContent {
        YeahBuddyTheme {
            FinishContent(
                confirm,
                onFinish = { calls += "finish" },
                onKeepGoing = { calls += "keep" },
                onDiscard = { calls += "discard" },
            )
        }
    }

    @Test
    fun given_plannedSetsLeft_when_shown_then_saysWhatIsLost_andTheStats() {
        show(WorkoutPreviewData.finishConfirm)

        compose.onNodeWithText("Finish workout?").assertIsDisplayed()
        compose.onNodeWithText(
            "5 of 6 exercises done. 2 sets of hammer curl aren’t logged and won’t be saved.",
        ).assertIsDisplayed()
        compose.onNodeWithText("47:20").assertIsDisplayed()
        compose.onNodeWithText("16").assertIsDisplayed()
        compose.onNodeWithText("8,920").assertIsDisplayed()
    }

    @Test
    fun given_sheet_when_finishOrKeepGoingTapped_then_thatCallbackRuns() {
        show(WorkoutPreviewData.finishConfirm)

        compose.onNodeWithTag(TestIds.FINISH_CONFIRM).performClick()
        compose.onNodeWithTag(TestIds.FINISH_KEEP_GOING).performClick()

        assertEquals(listOf("finish", "keep"), calls)
    }

    @Test
    fun given_loggedSets_when_discardTapped_then_asksAgainBeforeDiscarding() {
        show(WorkoutPreviewData.finishConfirm)

        compose.onNodeWithTag(TestIds.FINISH_DISCARD).performClick()
        assertEquals(emptyList(), calls) // not yet

        compose.onNodeWithText("Discard this workout?").assertIsDisplayed()
        compose.onNodeWithTag(TestIds.DISCARD_CONFIRM).performClick()

        assertEquals(listOf("discard"), calls)
    }

    @Test
    fun given_nothingLogged_when_shown_then_discardEmptyWorkout_withoutFinish() {
        show(WorkoutPreviewData.finishEmpty)

        compose.onNodeWithText("Discard empty workout?").assertIsDisplayed()
        compose.onNodeWithTag(TestIds.FINISH_CONFIRM).assertDoesNotExist()

        compose.onNodeWithTag(TestIds.FINISH_DISCARD).performClick()

        assertEquals(listOf("finish"), calls) // the store's finish throws an empty workout away; no second ask
    }

    @Test
    fun given_aVolumeWithASpaceInTheNumber_when_shown_then_theWholeNumberIsTheNumeral() {
        show(WorkoutPreviewData.finishConfirm.copy(volume = StatValue("8 920", "kg")))

        compose.onNodeWithText("8 920").assertIsDisplayed()
        compose.onNodeWithText("kg").assertIsDisplayed()
    }
}
