// Create account (s-create-account) as a user sees it, on the JVM with Robolectric. A small stand-in keeps the
// AuthUiState in a Compose state, so typing really flows back into the screen (no Koin, no Firebase). No consent
// ticks here: they moved to "One last step" (ConsentScreenTest).
package app.yeahbuddy.android.ui.auth

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createAndroidComposeRule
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
class CreateAccountScreenTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private var state by mutableStateOf(AuthUiState(email = "sam.lee@mail.com", password = "secret-pass"))
    private val providers = mutableListOf<IdpProvider>()
    private var createTaps = 0

    private fun show() = compose.setContent {
        YeahBuddyTheme {
            CreateAccountScreen(
                state = state,
                actions = CreateAccountActions(
                    onBack = {},
                    onProvider = { providers += it },
                    onEmailChange = { state = state.copy(email = it) },
                    onPasswordChange = { state = state.copy(password = it) },
                    onCreate = { createTaps++ },
                ),
            )
        }
    }

    private fun tap(tag: String) = compose.onNodeWithTag(tag).performScrollTo().performClick()

    @Test
    fun given_bothFields_when_createTapped_then_creates_andNoConsentTicks() {
        show()

        compose.onNodeWithTag(TestIds.AUTH_CREATE_ACCOUNT).assertIsEnabled().performClick()

        assertEquals(1, createTaps)
        listOf(TestIds.CONSENT_AGE_CHECK, TestIds.CONSENT_TERMS_CHECK, TestIds.CONSENT_MARKETING_CHECK)
            .forEach { compose.onNodeWithTag(it).assertDoesNotExist() }
    }

    @Test
    fun given_emptyPassword_when_shown_then_createDisabled() {
        state = state.copy(password = "")
        show()

        compose.onNodeWithTag(TestIds.AUTH_CREATE_ACCOUNT).assertIsNotEnabled()
    }

    @Test
    fun given_busy_when_shown_then_createAndProvidersDisabled() {
        state = state.copy(busy = true)
        show()

        compose.onNodeWithTag(TestIds.AUTH_CREATE_ACCOUNT).assertIsNotEnabled()
        compose.onNodeWithTag(TestIds.AUTH_APPLE).assertIsNotEnabled()
        compose.onNodeWithTag(TestIds.AUTH_GOOGLE).assertIsNotEnabled()
    }

    @Test
    fun given_appleAndGoogle_when_tapped_then_linkThatProvider() {
        show()

        tap(TestIds.AUTH_APPLE)
        tap(TestIds.AUTH_GOOGLE)

        assertEquals(listOf(IdpProvider.APPLE, IdpProvider.GOOGLE), providers)
    }

    @Test
    fun given_invalidEmailAndShortPassword_when_shown_then_bothErrorTexts() {
        state = state.copy(emailError = FieldError.INVALID_EMAIL, passwordError = FieldError.PASSWORD_TOO_SHORT)
        show()

        compose.onNodeWithText("Enter an email like name@example.com.").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Use at least 8 characters.").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("At least 8 characters").assertDoesNotExist() // the help text gives way to the error
    }

    @Test
    fun given_emptyEmail_when_shown_then_requiredText() {
        state = state.copy(email = "", emailError = FieldError.REQUIRED)
        show()

        compose.onNodeWithText("Enter your email.").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun given_noErrors_when_shown_then_passwordHelpShown() {
        show()

        compose.onNodeWithText("At least 8 characters").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun given_weakPassword_when_shown_then_banner() {
        state = state.copy(message = AuthMessage.WEAK_PASSWORD)
        show()

        compose.onNodeWithTag(TestIds.AUTH_MESSAGE).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Choose a stronger password: at least 8 characters and hard to guess.").assertExists()
    }
}
