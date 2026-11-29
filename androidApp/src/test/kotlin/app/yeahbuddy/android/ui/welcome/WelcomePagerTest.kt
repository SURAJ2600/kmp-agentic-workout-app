// The 3 welcome pages (s-welcome-1…3) on the JVM with Robolectric: the main button ("Get started", then "Continue")
// walks the pages, the last one's "Get started" and Skip open the app as a guest; "I already have an account" opens
// Sign in.
package app.yeahbuddy.android.ui.welcome

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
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

// A real phone size: Robolectric's default screen is too short to show a whole welcome page.
@Config(qualifiers = "w411dp-h891dp")
@RunWith(RobolectricTestRunner::class)
class WelcomePagerTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private var getStarted = 0
    private var haveAccount = 0

    private fun show() = compose.setContent {
        YeahBuddyTheme { WelcomePager(onStartAsGuest = { getStarted++ }, onHaveAccount = { haveAccount++ }) }
    }

    @Test
    fun given_firstPage_when_shown_then_titleGetStartedSkipAndHaveAccount() {
        show()

        compose.onNodeWithText("Log a set in three seconds.").assertIsDisplayed()
        compose.onNodeWithContentDescription("Page 1 of 3").assertIsDisplayed()
        // Design s-welcome-1: page 1 says "Get started" but only moves to page 2.
        compose.onNodeWithTag(TestIds.WELCOME_NEXT).assertIsDisplayed().assertTextEquals("Get started")
        compose.onNodeWithTag(TestIds.WELCOME_GET_STARTED).assertDoesNotExist()
        compose.onNodeWithTag(TestIds.WELCOME_SKIP).assertIsDisplayed()
        compose.onNodeWithTag(TestIds.WELCOME_HAVE_ACCOUNT).assertIsDisplayed()
    }

    @Test
    fun given_noNotice_when_shown_then_noBanner() {
        show()

        compose.onNodeWithTag(TestIds.WELCOME_NOTICE).assertDoesNotExist()
    }

    // M17: after deleting the account, the welcome pages say when it will be gone.
    @Test
    fun given_theDeletingNotice_when_shown_then_itIsOnTop_withTheButtonsStillThere() {
        val notice = "This account is being deleted. It'll be gone by 18 Dec 2026."
        compose.setContent {
            YeahBuddyTheme { WelcomePager(onStartAsGuest = { getStarted++ }, onHaveAccount = {}, notice = notice) }
        }

        compose.onNodeWithTag(TestIds.WELCOME_NOTICE).assertIsDisplayed()
        compose.onNodeWithText(notice).assertIsDisplayed()
        compose.onNodeWithTag(TestIds.WELCOME_SKIP).performClick()
        assertEquals(1, getStarted)
    }

    @Test
    fun given_firstPage_when_skipTapped_then_getStarted() {
        show()

        compose.onNodeWithTag(TestIds.WELCOME_SKIP).performClick()

        assertEquals(1, getStarted)
        assertEquals(0, haveAccount)
    }

    @Test
    fun given_firstPage_when_haveAccountTapped_then_opensSignIn() {
        show()

        compose.onNodeWithTag(TestIds.WELCOME_HAVE_ACCOUNT).performClick()

        assertEquals(1, haveAccount)
        assertEquals(0, getStarted)
    }

    @Test
    fun given_pages_when_continueTwice_then_lastPageGetStartedOpensApp() {
        show()

        compose.onNodeWithTag(TestIds.WELCOME_NEXT).performClick()
        compose.waitForIdle()
        compose.onNodeWithContentDescription("Page 2 of 3").assertIsDisplayed()
        compose.onNodeWithText("A coach that remembers you.").assertIsDisplayed()
        compose.onNodeWithTag(TestIds.WELCOME_NEXT).assertTextEquals("Continue")
        assertEquals(0, getStarted) // page 1's "Get started" only moves on

        compose.onNodeWithTag(TestIds.WELCOME_NEXT).performClick()
        compose.waitForIdle()
        compose.onNodeWithContentDescription("Page 3 of 3").assertIsDisplayed()
        compose.onNodeWithText("Train around what hurts.").assertIsDisplayed()
        compose.onNodeWithTag(TestIds.WELCOME_NEXT).assertDoesNotExist()

        compose.onNodeWithTag(TestIds.WELCOME_GET_STARTED).assertTextEquals("Get started").performClick()
        assertEquals(1, getStarted)
    }
}
