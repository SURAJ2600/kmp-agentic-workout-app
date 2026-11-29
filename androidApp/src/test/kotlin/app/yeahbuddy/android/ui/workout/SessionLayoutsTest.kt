// Which layout a window gets (tabletop > expanded > compact), and what the wide and tabletop layouts show:
// the vertical course pane (s-ad-session), the numbers-on-top tabletop (s-ad-tabletop) and the tabletop rest
// (s-ad-rest). A real fold posture can't be faked under Robolectric, so the layouts are shown directly.
package app.yeahbuddy.android.ui.workout

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import app.yeahbuddy.android.ui.theme.YeahBuddyTheme
import app.yeahbuddy.testing.TestIds
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.Test
import kotlin.test.assertEquals

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w900dp-h840dp")
class SessionLayoutsTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val calls = mutableListOf<String>()
    private val actions = SessionActions.None.copy(
        onCompleteSet = { calls += "complete" },
        onSelectExercise = { calls += "select $it" },
        onSkipRest = { calls += "skip" },
    )

    @Test
    fun given_windows_when_layoutChosen_then_tabletopThenWidth() {
        assertEquals(SessionLayout.TABLETOP, sessionLayout(expandedWidth = true, tabletop = true))
        assertEquals(SessionLayout.TABLETOP, sessionLayout(expandedWidth = false, tabletop = true))
        assertEquals(SessionLayout.EXPANDED, sessionLayout(expandedWidth = true, tabletop = false))
        assertEquals(SessionLayout.COMPACT, sessionLayout(expandedWidth = false, tabletop = false))
    }

    @Test
    fun given_expandedWindow_when_sessionShown_then_verticalCourseBesideTheLogging() {
        compose.setContent {
            YeahBuddyTheme { ExpandedSession(WorkoutPreviewData.session, actions, onCollapse = {}, fold = null) }
        }

        compose.onNodeWithText("Lat pulldown").assertIsDisplayed() // course pane lists every exercise
        compose.onNodeWithText("now").assertIsDisplayed()
        compose.onNodeWithTag(TestIds.SESSION_EXERCISE_NAME).assertTextEquals("Barbell row")
        compose.onNodeWithTag(TestIds.SESSION_FINISH).assertIsDisplayed()

        compose.onNodeWithText("Face pull").performClick()
        compose.onNodeWithTag(TestIds.SESSION_COMPLETE_SET).performClick()

        assertEquals(listOf("select we5", "complete"), calls)
    }

    @Test
    fun given_tabletop_when_notResting_then_bigSetOnTop_controlsBelow() {
        compose.setContent {
            YeahBuddyTheme { TabletopSession(WorkoutPreviewData.session, actions, fold = null) }
        }

        compose.onNodeWithText("80 kg × 8").assertIsDisplayed()
        compose.onNodeWithTag(TestIds.SESSION_WEIGHT_PLUS).assertIsDisplayed()
        compose.onNodeWithTag(TestIds.SESSION_COMPLETE_SET).assertIsDisplayed()
        compose.onNodeWithTag(TestIds.REST_PANEL).assertDoesNotExist()
    }

    @Test
    fun given_tabletop_when_resting_then_countdownOnTop_buttonsBelow() {
        compose.setContent {
            YeahBuddyTheme { TabletopSession(WorkoutPreviewData.resting, actions, fold = null) }
        }

        compose.onNodeWithTag(TestIds.REST_REMAINING).assertTextEquals("0:48")
        compose.onNodeWithText("Sound and vibration at 0:00, on the lock screen too.").assertIsDisplayed()
        compose.onNodeWithTag(TestIds.REST_SKIP).performClick()

        assertEquals(listOf("skip"), calls)
    }
}
