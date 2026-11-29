// Sign in (s-sign-in) as a user sees it, on the JVM with Robolectric: plain AuthUiState in, no Koin or Firebase.
// Covers decision 2 (one generic wrong-password hint) and decision 3 (no "Forgot password?" until M15).
package app.yeahbuddy.android.ui.auth

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import app.yeahbuddy.android.ui.theme.YeahBuddyTheme
import app.yeahbuddy.auth.AuthMessage
import app.yeahbuddy.auth.AuthUiState
import app.yeahbuddy.auth.FieldError
import app.yeahbuddy.auth.IdpProvider
import app.yeahbuddy.testing.TestIds
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.Test
import kotlin.test.assertEquals

@RunWith(RobolectricTestRunner::class)
class SignInScreenTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val providers = mutableListOf<IdpProvider>()
    private var signInTaps = 0
    private var backTaps = 0

    private fun show(state: AuthUiState = AuthUiState(email = "sam.lee@mail.com")) = compose.setContent {
        YeahBuddyTheme {
            SignInScreen(
                state = state,
                onBack = { backTaps++ },
                onProvider = { providers += it },
                onEmailChange = {},
                onPasswordChange = {},
                onSignIn = { signInTaps++ },
            )
        }
    }

    @Test
    fun given_wrongPassword_when_shown_then_genericHintNamingGoogleAndApple() {
        show(AuthUiState(email = "sam.lee@mail.com", password = "nope", message = AuthMessage.WRONG_EMAIL_OR_PASSWORD))

        compose.onNodeWithTag(TestIds.AUTH_MESSAGE).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Wrong email or password. If you signed up with Google or Apple, use that button.")
            .assertIsDisplayed()
        compose.onNodeWithText("You signed up with Google or Apple.").assertDoesNotExist()
    }

    @Test
    fun given_sdkSaysOtherMethod_when_shown_then_useOtherMethodBanner() {
        show(AuthUiState(email = "sam.lee@mail.com", message = AuthMessage.USE_OTHER_SIGN_IN_METHOD))

        compose.onNodeWithText("You signed up with Google or Apple.", substring = true).assertExists()
        compose.onNodeWithText("Continue with that button to reach the same account.", substring = true).assertExists()
    }

    @Test
    fun given_noConnection_when_shown_then_offlineMessage() {
        show(AuthUiState(message = AuthMessage.NO_CONNECTION))

        compose.onNodeWithText("Signing in needs a connection. Check your internet and try again.").assertExists()
    }

    @Test
    fun given_noMessage_when_shown_then_noBanner() {
        show()

        compose.onNodeWithTag(TestIds.AUTH_MESSAGE).assertDoesNotExist()
    }

    @Test
    fun given_emptyForm_when_errors_then_requiredTexts() {
        show(AuthUiState(emailError = FieldError.REQUIRED, passwordError = FieldError.REQUIRED))

        compose.onNodeWithText("Enter your email.").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Enter your password.").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun given_signInScreen_when_shown_then_noForgotPasswordLink() {
        show()

        compose.onNodeWithText("Forgot password?").assertDoesNotExist()
        compose.onNodeWithText("Welcome back").assertIsDisplayed()
    }

    @Test
    fun given_form_when_signInTapped_then_signsIn() {
        show()

        compose.onNodeWithTag(TestIds.AUTH_SIGN_IN).assertIsEnabled().performClick()

        assertEquals(1, signInTaps)
    }

    @Test
    fun given_busy_when_shown_then_signInAndProvidersDisabled() {
        show(AuthUiState(email = "sam.lee@mail.com", password = "secret", busy = true))

        compose.onNodeWithTag(TestIds.AUTH_SIGN_IN).assertIsNotEnabled()
        compose.onNodeWithTag(TestIds.AUTH_APPLE).assertIsNotEnabled()
        compose.onNodeWithTag(TestIds.AUTH_GOOGLE).assertIsNotEnabled()
    }

    @Test
    fun given_appleGoogleAndBack_when_tapped_then_eachCallsItsAction() {
        show()

        compose.onNodeWithTag(TestIds.AUTH_APPLE).performClick()
        compose.onNodeWithTag(TestIds.AUTH_GOOGLE).performClick()
        compose.onNodeWithContentDescription("Back").performClick()

        assertEquals(listOf(IdpProvider.APPLE, IdpProvider.GOOGLE), providers)
        assertEquals(1, backTaps)
    }
}
