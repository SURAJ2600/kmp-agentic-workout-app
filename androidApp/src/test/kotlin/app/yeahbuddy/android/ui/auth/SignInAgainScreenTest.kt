// "Please sign in again" on the JVM with Robolectric: an account gets Sign in (its email) and Start over, a guest
// only Start over; neither has a back button.
package app.yeahbuddy.android.ui.auth

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import app.yeahbuddy.android.ui.theme.YeahBuddyTheme
import app.yeahbuddy.model.account.AuthProvider
import app.yeahbuddy.session.SessionState
import app.yeahbuddy.testing.TestIds
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.Test
import kotlin.test.assertEquals

@RunWith(RobolectricTestRunner::class)
class SignInAgainScreenTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val calls = mutableListOf<String>()

    private fun show(session: SessionState.NeedsSignIn) = compose.setContent {
        YeahBuddyTheme {
            SignInAgainScreen(session, onSignIn = { calls += "sign_in:$it" }, onStartOver = { calls += "start_over" })
        }
    }

    @Test
    fun given_account_when_buttonsTapped_then_signInWithItsEmail_andStartOver() {
        show(SessionState.NeedsSignIn("sam@mail.test", AuthProvider.PASSWORD))

        compose.onNodeWithText("You’ve been signed out of sam@mail.test. Please sign in again.").assertIsDisplayed()
        compose.onNodeWithTag(TestIds.SIGN_IN_AGAIN_SIGN_IN).performClick()
        compose.onNodeWithTag(TestIds.SIGN_IN_AGAIN_START_OVER).performClick()

        assertEquals(listOf("sign_in:sam@mail.test", "start_over"), calls)
    }

    @Test
    fun given_openedBySignInAsOnTheOwnershipSheet_when_shown_then_titleSaysWhy() {
        compose.setContent {
            YeahBuddyTheme {
                SignInAgainScreen(
                    SessionState.NeedsSignIn("a@x.com", AuthProvider.PASSWORD),
                    onSignIn = { calls += "sign_in:$it" },
                    onStartOver = {},
                    toBackUp = true,
                )
            }
        }

        compose.onNodeWithText("Sign in as a@x.com to back up your workouts").assertIsDisplayed()
        compose.onNodeWithText("Signed out").assertDoesNotExist()
        compose.onNodeWithTag(TestIds.SIGN_IN_AGAIN_SIGN_IN).performClick()
        assertEquals(listOf("sign_in:a@x.com"), calls) // email filled in on Sign in
    }

    @Test
    fun given_accountWithoutEmail_when_shown_then_plainMessage() {
        show(SessionState.NeedsSignIn(email = null, provider = AuthProvider.APPLE))

        compose.onNodeWithText("You’ve been signed out. Please sign in again.").assertIsDisplayed()
        compose.onNodeWithTag(TestIds.SIGN_IN_AGAIN_SIGN_IN).assertIsDisplayed()
    }

    @Test
    fun given_guest_when_shown_then_onlyStartOver_andNoBack() {
        show(SessionState.NeedsSignIn(email = null, provider = AuthProvider.ANONYMOUS))

        compose.onNodeWithTag(TestIds.SIGN_IN_AGAIN_SIGN_IN).assertDoesNotExist()
        compose.onNodeWithContentDescription("Back").assertDoesNotExist()
        compose.onNodeWithTag(TestIds.SIGN_IN_AGAIN_START_OVER).performClick()
        assertEquals(listOf("start_over"), calls)
    }
}
