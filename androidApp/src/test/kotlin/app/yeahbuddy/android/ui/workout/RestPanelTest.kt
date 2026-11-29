// The rest sheet over the session (s-rest-timer): countdown, what's next, −15 / +15 / Skip go to the store, and
// tapping the dimmed session pushes the sheet aside into the 64dp bar (tap it to bring the sheet back).
package app.yeahbuddy.android.ui.workout

import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import app.yeahbuddy.android.ui.theme.YeahBuddyTheme
import app.yeahbuddy.testing.TestIds
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.Test
import kotlin.test.assertEquals

@RunWith(RobolectricTestRunner::class)
class RestPanelTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val calls = mutableListOf<String>()
    private val actions = SessionActions.None.copy(
        onRestMinus = { calls += "minus" },
        onRestPlus = { calls += "plus" },
        onSkipRest = { calls += "skip" },
    )

    private fun showResting() = compose.setContent {
        YeahBuddyTheme { SessionScreen(WorkoutPreviewData.resting, actions, onCollapse = {}) }
    }

    @Test
    fun given_resting_when_shown_then_countdownTitleDefaultAndNext() {
        showResting()

        compose.onNodeWithTag(TestIds.REST_PANEL).assertIsDisplayed()
        compose.onNodeWithTag(TestIds.REST_REMAINING).assertTextEquals("0:48")
        compose.onNodeWithText("Rest · set 4 of 4 next").assertIsDisplayed()
        compose.onNodeWithText("90 s default").assertIsDisplayed()
        compose.onNodeWithTag(TestIds.REST_NEXT).assertTextEquals("Next: Barbell row, 80 kg × 8")
        compose.onNodeWithContentDescription("48 of 90 seconds left").assertExists()
    }

    @Test
    fun given_resting_when_buttonsTapped_then_adjustAndSkipSentToTheStore() {
        showResting()

        compose.onNodeWithTag(TestIds.REST_MINUS).performClick()
        compose.onNodeWithTag(TestIds.REST_PLUS).performClick()
        compose.onNodeWithTag(TestIds.REST_SKIP).performClick()

        assertEquals(listOf("minus", "plus", "skip"), calls)
    }

    @Test
    fun given_resting_when_sessionBehindTapped_then_sheetMovesToTheBar_andComesBack() {
        showResting()

        compose.onNode(
            SemanticsMatcher("click label") {
                it.config.getOrElseNullable(SemanticsActions.OnClick) { null }?.label ==
                    "Hide rest timer"
            },
        ).performSemanticsAction(SemanticsActions.OnClick) // the sheet covers the scrim's centre on a small screen

        compose.onNodeWithTag(TestIds.REST_PANEL).assertDoesNotExist()
        compose.onNodeWithTag(TestIds.MINI_BAR).assertIsDisplayed()
        compose.onNodeWithTag(TestIds.SESSION_COMPLETE_SET).assertIsDisplayed()

        compose.onNodeWithTag(TestIds.MINI_BAR_EXPAND).performClick()

        compose.onNodeWithTag(TestIds.REST_PANEL).assertIsDisplayed()
    }

    @Test
    fun given_notResting_when_shown_then_noRestSheet() {
        compose.setContent { YeahBuddyTheme { SessionScreen(WorkoutPreviewData.session, actions, onCollapse = {}) } }

        compose.onNodeWithTag(TestIds.REST_PANEL).assertDoesNotExist()
    }
}
