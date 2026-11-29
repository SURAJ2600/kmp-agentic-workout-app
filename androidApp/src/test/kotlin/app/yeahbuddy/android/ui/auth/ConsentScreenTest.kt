// "One last step" as a user sees it, on the JVM with Robolectric. A small stand-in keeps the ConsentUiState in a
// Compose state, so ticking a box really flows back into the screen (no Koin, no server).
package app.yeahbuddy.android.ui.auth

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import app.yeahbuddy.android.R
import app.yeahbuddy.android.ui.theme.YeahBuddyTheme
import app.yeahbuddy.auth.ConsentUiState
import app.yeahbuddy.auth.PolicyLinks
import app.yeahbuddy.testing.TestIds
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
class ConsentScreenTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private var state by mutableStateOf(ConsentUiState())
    private var continueTaps = 0

    private fun show() = compose.setContent {
        YeahBuddyTheme {
            ConsentScreen(
                state = state,
                actions = ConsentActions(
                    onAgeChange = { state = state.copy(ageConfirmed = it) },
                    onTermsChange = { state = state.copy(termsAccepted = it) },
                    onMarketingChange = { state = state.copy(marketingOptIn = it) },
                    onContinue = { continueTaps++ },
                ),
            )
        }
    }

    private fun tap(tag: String) = compose.onNodeWithTag(tag).performScrollTo().performClick()

    @Test
    fun given_noTicks_when_shown_then_titleContinueDisabled_andAllUnticked() {
        show()

        compose.onNodeWithText("One last step").assertExists()
        compose.onNodeWithTag(TestIds.CONSENT_CONTINUE).assertIsNotEnabled()
        compose.onNodeWithTag(TestIds.CONSENT_AGE_CHECK).assertIsOff()
        compose.onNodeWithTag(TestIds.CONSENT_TERMS_CHECK).assertIsOff()
        compose.onNodeWithTag(TestIds.CONSENT_MARKETING_CHECK).assertIsOff()
    }

    @Test
    fun given_onlyAge_or_onlyTerms_when_ticked_then_continueStillDisabled() {
        show()

        tap(TestIds.CONSENT_AGE_CHECK)
        compose.onNodeWithTag(TestIds.CONSENT_AGE_CHECK).assertIsOn()
        compose.onNodeWithTag(TestIds.CONSENT_CONTINUE).assertIsNotEnabled()

        tap(TestIds.CONSENT_AGE_CHECK)
        tap(TestIds.CONSENT_TERMS_CHECK)
        compose.onNodeWithTag(TestIds.CONSENT_CONTINUE).assertIsNotEnabled()
    }

    @Test
    fun given_bothRequiredTicks_when_continueTapped_then_continues_andUntickDisablesAgain() {
        show()

        tap(TestIds.CONSENT_AGE_CHECK)
        tap(TestIds.CONSENT_TERMS_CHECK)
        compose.onNodeWithTag(TestIds.CONSENT_CONTINUE).assertIsEnabled().performClick()
        assertEquals(1, continueTaps)

        tap(TestIds.CONSENT_TERMS_CHECK)
        compose.onNodeWithTag(TestIds.CONSENT_CONTINUE).assertIsNotEnabled()
    }

    @Test
    fun given_onlyMarketing_when_ticked_then_continueStillNeedsRequiredTicks() {
        show()

        tap(TestIds.CONSENT_MARKETING_CHECK)

        compose.onNodeWithTag(TestIds.CONSENT_MARKETING_CHECK).assertIsOn()
        compose.onNodeWithTag(TestIds.CONSENT_CONTINUE).assertIsNotEnabled()
    }

    @Test
    fun given_requiredTicksWithoutMarketing_when_shown_then_continueEnabled() {
        state = ConsentUiState(ageConfirmed = true, termsAccepted = true)
        show()

        compose.onNodeWithTag(TestIds.CONSENT_CONTINUE).assertIsEnabled() // marketing is optional
    }

    @Test
    fun given_busy_when_bothTicked_then_continueDisabled() {
        state = ConsentUiState(ageConfirmed = true, termsAccepted = true, busy = true)
        show()

        compose.onNodeWithTag(TestIds.CONSENT_CONTINUE).assertIsNotEnabled()
    }

    @Test
    fun given_screen_when_shown_then_noBackButton() {
        show()

        compose.onNodeWithContentDescription("Back").assertDoesNotExist()
    }

    @Test
    fun given_configLinks_when_legalTextBuilt_then_termsAndPrivacyLinkToThem() {
        lateinit var text: AnnotatedString
        compose.setContent { text = legalText(R.string.consent_terms, PolicyLinks("https://t.test", "https://p.test")) }

        assertEquals("I agree to the Terms and Privacy Policy", text.text)
        val links = text.getLinkAnnotations(0, text.length)
        assertEquals(listOf("https://t.test", "https://p.test"), links.map { (it.item as LinkAnnotation.Url).url })
        assertEquals(listOf("Terms", "Privacy Policy"), links.map { text.text.substring(it.start, it.end) })
    }

    @Test
    fun given_noConfigYet_when_legalTextBuilt_then_plainWordsWithoutLinks() {
        lateinit var text: AnnotatedString
        compose.setContent { text = legalText(R.string.consent_terms, links = null) }

        assertEquals("I agree to the Terms and Privacy Policy", text.text)
        assertTrue(text.getLinkAnnotations(0, text.length).isEmpty())
    }
}
