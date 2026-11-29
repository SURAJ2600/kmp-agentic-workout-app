// The save-progress sheet's content (s-save-progress) on the JVM with Robolectric. The ModalBottomSheet around it
// is Material's; here we check what's inside: Apple, Google and email, "Not now" (no legal line:
// the consents come after the link, on "One last step").
package app.yeahbuddy.android.ui.auth

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import app.yeahbuddy.android.ui.theme.YeahBuddyTheme
import app.yeahbuddy.auth.AuthMessage
import app.yeahbuddy.auth.AuthUiState
import app.yeahbuddy.auth.IdpProvider
import app.yeahbuddy.testing.TestIds
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.Test
import kotlin.test.assertEquals

@RunWith(RobolectricTestRunner::class)
class SaveProgressContentTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val calls = mutableListOf<String>()

    private fun show(state: AuthUiState = AuthUiState()) = compose.setContent {
        YeahBuddyTheme {
            SaveProgressContent(
                state = state,
                onProvider = { calls += it.name },
                onContinueWithEmail = { calls += "email" },
                onNotNow = { calls += "not_now" },
            )
        }
    }

    @Test
    fun given_sheet_when_shown_then_titleThreeWaysNotNow_andNoLegalLine() {
        show()

        compose.onNodeWithText("Save your progress").assertIsDisplayed()
        listOf(
            TestIds.SAVE_PROGRESS_APPLE,
            TestIds.SAVE_PROGRESS_GOOGLE,
            TestIds.SAVE_PROGRESS_EMAIL,
            TestIds.SAVE_PROGRESS_NOT_NOW,
        ).forEach { compose.onNodeWithTag(it).assertIsDisplayed() }
        compose.onNodeWithText("Continuing accepts", substring = true).assertDoesNotExist()
    }

    @Test
    fun given_sheet_when_eachButtonTapped_then_matchingAction() {
        show()

        compose.onNodeWithTag(TestIds.SAVE_PROGRESS_APPLE).performClick()
        compose.onNodeWithTag(TestIds.SAVE_PROGRESS_GOOGLE).performClick()
        compose.onNodeWithTag(TestIds.SAVE_PROGRESS_EMAIL).performClick()
        compose.onNodeWithTag(TestIds.SAVE_PROGRESS_NOT_NOW).performClick()

        assertEquals(listOf(IdpProvider.APPLE.name, IdpProvider.GOOGLE.name, "email", "not_now"), calls)
    }

    @Test
    fun given_busy_when_shown_then_providerAndEmailButtonsDisabled() {
        show(AuthUiState(busy = true))

        compose.onNodeWithTag(TestIds.SAVE_PROGRESS_APPLE).assertIsNotEnabled()
        compose.onNodeWithTag(TestIds.SAVE_PROGRESS_GOOGLE).assertIsNotEnabled()
        compose.onNodeWithTag(TestIds.SAVE_PROGRESS_EMAIL).assertIsNotEnabled()
    }

    @Test
    fun given_unavailable_when_shown_then_message() {
        show(AuthUiState(message = AuthMessage.SIGN_IN_UNAVAILABLE))

        compose.onNodeWithText("Sign-in isn’t available in this version of the app yet.").assertIsDisplayed()
    }
}
