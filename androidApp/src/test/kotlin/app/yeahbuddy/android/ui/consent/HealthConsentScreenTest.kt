// s-consent as a user sees it, on the JVM with Robolectric: nothing pre-ticked, "I agree" waits for the 16+ tick when
// it is shown, "Not now" is always there, and both lock while the answer is being saved.
package app.yeahbuddy.android.ui.consent

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import app.yeahbuddy.android.ui.theme.YeahBuddyTheme
import app.yeahbuddy.profile.HealthConsentUiState
import app.yeahbuddy.testing.TestIds
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.Test
import kotlin.test.assertEquals

@RunWith(RobolectricTestRunner::class)
class HealthConsentScreenTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private var state by mutableStateOf(HealthConsentUiState())
    private val calls = mutableListOf<String>()

    private fun show(initial: HealthConsentUiState, policy: Boolean = false) {
        state = initial
        compose.setContent {
            YeahBuddyTheme {
                HealthConsentScreen(
                    state,
                    HealthConsentActions(
                        onBack = { calls += "back" },
                        onAgeChange = { state = state.copy(ageConfirmed = it) },
                        onAgree = { calls += "agree" },
                        onNotNow = { calls += "not_now" },
                        onReadPolicy = if (policy) ({ calls += "policy" }) else null,
                    ),
                )
            }
        }
    }

    @Test
    fun given_ageUnconfirmed_when_shown_then_unticked_andAgreeWaitsForTheTick() {
        show(HealthConsentUiState(showAgeCheck = true))

        compose.onNodeWithText("Can your coach use your health details?").assertExists()
        compose.onNodeWithTag(TestIds.HEALTH_CONSENT_AGE_CHECK).assertIsOff()
        compose.onNodeWithTag(TestIds.HEALTH_CONSENT_AGREE).assertIsNotEnabled()
        compose.onNodeWithTag(TestIds.HEALTH_CONSENT_NOT_NOW).assertIsEnabled()

        compose.onNodeWithTag(TestIds.HEALTH_CONSENT_AGE_CHECK).performClick()
        compose.onNodeWithTag(TestIds.HEALTH_CONSENT_AGREE).assertIsEnabled().performClick()
        assertEquals(listOf("agree"), calls)
    }

    @Test
    fun given_ageAlreadyConfirmed_when_shown_then_noTick_andBothChoicesReady() {
        show(HealthConsentUiState(showAgeCheck = false))

        compose.onNodeWithTag(TestIds.HEALTH_CONSENT_AGE_CHECK).assertDoesNotExist()
        compose.onNodeWithTag(TestIds.HEALTH_CONSENT_AGREE).assertIsEnabled()
        compose.onNodeWithTag(TestIds.HEALTH_CONSENT_NOT_NOW).performClick()
        assertEquals(listOf("not_now"), calls)
    }

    @Test
    fun given_busy_when_shown_then_bothChoicesLocked() {
        show(HealthConsentUiState(busy = true))

        compose.onNodeWithTag(TestIds.HEALTH_CONSENT_AGREE).assertIsNotEnabled()
        compose.onNodeWithTag(TestIds.HEALTH_CONSENT_NOT_NOW).assertIsNotEnabled()
    }

    @Test
    fun given_policyLink_when_known_then_shown_andOpens_otherwiseHidden() {
        show(HealthConsentUiState(), policy = true)
        compose.onNodeWithText("Read the privacy policy").performClick()
        assertEquals(listOf("policy"), calls)
    }

    @Test
    fun given_noPolicyLinkYet_when_shown_then_linkHidden() {
        show(HealthConsentUiState())

        compose.onNodeWithText("Read the privacy policy").assertDoesNotExist()
    }
}
