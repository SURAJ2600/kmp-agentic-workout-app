// What RootRoute shows for each session state, on the JVM with Robolectric: the two M02 additions route to their
// screens (One last step for NeedsConsent, Please sign in again for NeedsSignIn), with no tabs behind them.
package app.yeahbuddy.android.ui.root

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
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
class SessionContentTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val calls = mutableListOf<String>()

    private fun show(session: SessionState, needsOnboarding: Boolean = false, showReconsent: Boolean = false) =
        compose.setContent {
            YeahBuddyTheme {
                SessionContent(
                    session = session,
                    showUid = false,
                    onStartAsGuest = { calls += "guest" },
                    onHaveAccount = { calls += "have_account" },
                    onSaveProgress = {},
                    onSignInAgain = { calls += "sign_in_again:$it" },
                    onStartOver = { calls += "start_over" },
                    consent = { Text("consent", Modifier.testTag(TestIds.CONSENT_SCREEN)) },
                    needsOnboarding = needsOnboarding,
                    onboarding = { Text("onboarding", Modifier.testTag(TestIds.ONBOARDING_SCREEN)) },
                    showReconsent = showReconsent,
                    reconsent = { Text("reconsent", Modifier.testTag(TestIds.HEALTH_CONSENT_SCREEN)) },
                    activeWorkout = { content -> content {} }, // M05's open-workout layer needs Koin
                )
            }
        }

    @Test
    fun given_needsConsent_when_shown_then_consentScreen_noTabs() {
        show(SessionState.NeedsConsent(uid = "u1", email = "sam@mail.test", provider = AuthProvider.GOOGLE))

        compose.onNodeWithTag(TestIds.CONSENT_SCREEN).assertIsDisplayed()
        compose.onNodeWithTag(TestIds.TAB_TODAY).assertDoesNotExist()
        compose.onNodeWithTag(TestIds.WELCOME_PAGER).assertDoesNotExist()
    }

    @Test
    fun given_needsSignIn_when_signInTapped_then_signInAgainWithEmail_notWelcome() {
        show(SessionState.NeedsSignIn(email = "sam@mail.test", provider = AuthProvider.PASSWORD))

        compose.onNodeWithTag(TestIds.WELCOME_PAGER).assertDoesNotExist()
        compose.onNodeWithTag(TestIds.SIGN_IN_AGAIN_SIGN_IN).performClick()
        compose.onNodeWithTag(TestIds.SIGN_IN_AGAIN_START_OVER).performClick()

        assertEquals(listOf("sign_in_again:sam@mail.test", "start_over"), calls)
    }

    @Test
    fun given_welcome_when_shown_then_welcomePager() {
        show(SessionState.Welcome)

        compose.onNodeWithTag(TestIds.WELCOME_PAGER).assertIsDisplayed()
        compose.onNodeWithTag(TestIds.SIGN_IN_AGAIN_SCREEN).assertDoesNotExist()
    }

    @Test
    fun given_readyGuest_when_onboardingNeeded_then_onboardingInsteadOfTabs() {
        show(
            SessionState.Ready(uid = "u1", isGuest = true, email = null, provider = AuthProvider.ANONYMOUS),
            needsOnboarding = true,
        )

        compose.onNodeWithTag(TestIds.ONBOARDING_SCREEN).assertIsDisplayed()
        compose.onNodeWithTag(TestIds.TAB_TODAY).assertDoesNotExist()
    }

    @Test
    fun given_reconsentPrompt_when_shown_then_theTabsBehindItAreHiddenFromTalkBack_untilItCloses() {
        var prompt by mutableStateOf(true)
        compose.setContent {
            YeahBuddyTheme {
                SessionContent(
                    session = SessionState.Ready("u1", isGuest = false, email = null, provider = AuthProvider.GOOGLE),
                    showUid = false,
                    onStartAsGuest = {},
                    onHaveAccount = {},
                    onSaveProgress = {},
                    onSignInAgain = {},
                    onStartOver = {},
                    consent = {},
                    showReconsent = prompt,
                    reconsent = { Text("reconsent", Modifier.testTag(TestIds.HEALTH_CONSENT_SCREEN)) },
                    activeWorkout = { content -> content {} }, // M05's open-workout layer needs Koin
                    todayContent = { Text("today") },
                )
            }
        }

        // The shell stays composed (the tab keeps its place) but isn't in the semantics tree TalkBack reads.
        compose.onNodeWithTag(TestIds.HEALTH_CONSENT_SCREEN).assertIsDisplayed()
        compose.onNodeWithTag(TestIds.TAB_TODAY).assertDoesNotExist()
        prompt = false
        compose.onNodeWithTag(TestIds.TAB_TODAY).assertIsDisplayed()
    }

    @Test
    fun given_openWorkout_when_reconsentPromptShows_then_theSessionIsHiddenFromTalkBackToo_untilItCloses() {
        var prompt by mutableStateOf(true)
        compose.setContent {
            YeahBuddyTheme {
                SessionContent(
                    session = SessionState.Ready("u1", isGuest = false, email = null, provider = AuthProvider.GOOGLE),
                    showUid = false,
                    onStartAsGuest = {},
                    onHaveAccount = {},
                    onSaveProgress = {},
                    onSignInAgain = {},
                    onStartOver = {},
                    consent = {},
                    showReconsent = prompt,
                    reconsent = { Text("reconsent", Modifier.testTag(TestIds.HEALTH_CONSENT_SCREEN)) },
                    // Like ActiveWorkoutHost: the full-screen session sits beside the tabs, not inside them.
                    activeWorkout = { content ->
                        Box(Modifier.fillMaxSize()) {
                            content {}
                            Text("open workout", Modifier.fillMaxSize().testTag(TestIds.SESSION_SCREEN))
                        }
                    },
                    todayContent = { Text("today") },
                )
            }
        }

        compose.onNodeWithTag(TestIds.HEALTH_CONSENT_SCREEN).assertIsDisplayed()
        compose.onNodeWithTag(TestIds.SESSION_SCREEN).assertDoesNotExist()
        prompt = false
        compose.onNodeWithTag(TestIds.SESSION_SCREEN).assertIsDisplayed()
    }
}
