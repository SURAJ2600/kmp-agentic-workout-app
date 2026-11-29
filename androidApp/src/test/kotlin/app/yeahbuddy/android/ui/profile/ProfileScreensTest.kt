// The Profile list and its details as a user sees them, on the JVM with Robolectric: the list answers "what's set?",
// body stats read "Off" without a current health consent, units and appearance reach the store, the Training editor
// refuses mismatched weekdays. (Privacy & data: PrivacyDetailTest.)
package app.yeahbuddy.android.ui.profile

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import app.yeahbuddy.android.ui.theme.YeahBuddyTheme
import app.yeahbuddy.model.account.Units
import app.yeahbuddy.profile.HealthConsentState
import app.yeahbuddy.profile.ProfileCoachRow
import app.yeahbuddy.profile.ProfileMemoryRow
import app.yeahbuddy.profile.ProfileUiState
import app.yeahbuddy.profile.TrainingSettings
import app.yeahbuddy.settings.Appearance
import app.yeahbuddy.testing.TestIds
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.Test
import kotlin.test.assertEquals

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h891dp")
class ProfileScreensTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val calls = mutableListOf<String>()
    private val withConsent = PreviewProfile.state
    private val withoutConsent = PreviewProfile.state.copy(
        profile = PreviewProfile.state.profile.copy(heightCm = null, weightKg = null, birthYear = null, sex = null),
        age = null,
        healthConsent = HealthConsentState.DECLINED,
    )

    private fun showHome(state: ProfileUiState) = compose.setContent {
        YeahBuddyTheme {
            ProfileHome(PreviewAccounts.google, state, onOpen = {
                calls += "open:$it"
            }, onBodyStats = { calls += "body" }, onCoach = { calls += "coach" })
        }
    }

    private fun showAccount(state: ProfileUiState) = compose.setContent {
        YeahBuddyTheme {
            AccountDetail(
                PreviewAccounts.google,
                showUid = false,
                state = state,
                appearance = Appearance.SYSTEM,
                actions = AccountActions(
                    onSaveProgress = {},
                    onSignOut = {},
                    onWeightUnitChange = { calls += "units:$it" },
                    onHeightUnitChange = { calls += "height:$it" },
                    onAppearanceChange = { calls += "appearance:$it" },
                    onBodyStats = { calls += "body" },
                ),
                onBack = {},
            )
        }
    }

    @Test
    fun given_profile_when_listShown_then_valuesAtAGlance_andRowsOpenDetails() {
        showHome(withConsent)

        compose.onNode(hasText("sam.lee@mail.com")).assertExists()
        compose.onNode(hasText("kg · cm")).assertExists()
        compose.onNode(hasText("78 kg · 180 cm")).assertExists()
        compose.onNode(hasText("M W F S")).assertExists()

        compose.onNodeWithTag(TestIds.PROFILE_TRAINING_ROW).performClick()
        compose.onNodeWithTag(TestIds.PROFILE_PRIVACY_ROW).performClick()
        compose.onNodeWithText("Body stats").performClick()
        assertEquals(listOf("open:TRAINING", "open:PRIVACY", "body"), calls)
    }

    @Test
    fun given_theMemoryRow_when_shown_then_itsCount_andItOpensTheViewer() {
        showHome(withConsent)

        compose.onNode(hasText("8 items")).assertExists()
        compose.onNodeWithTag(TestIds.PROFILE_MEMORY_ROW).performScrollTo().performClick()
        assertEquals(listOf("open:MEMORY"), calls)
    }

    @Test
    fun given_aCoach_when_listShown_then_theCoachRowReadsFaceNameAndStyle_andOpensEditCompanion() {
        showHome(withConsent)

        compose.onNode(hasText("Coach")).assertExists()
        compose.onNode(hasText("🦖 Rex · Friend")).assertExists()
        compose.onNodeWithTag(TestIds.PROFILE_COACH_ROW).performScrollTo().performClick()
        assertEquals(listOf("coach"), calls) // ProfileRoute checks consent, then opens "Edit companion"
    }

    @Test
    fun given_noCoachYet_when_listShown_then_theCoachRowIsLeftOut_andMemoryStays() {
        showHome(withConsent.copy(coachRow = ProfileCoachRow(show = false, value = "")))

        compose.onNodeWithTag(TestIds.PROFILE_COACH_ROW).assertDoesNotExist()
        compose.onNodeWithTag(TestIds.PROFILE_MEMORY_ROW).assertExists()
    }

    @Test
    fun given_noMemoryRow_when_shown_then_itIsLeftOut() {
        showHome(withConsent.copy(memoryRow = ProfileMemoryRow(show = false, value = null)))

        compose.onNodeWithTag(TestIds.PROFILE_MEMORY_ROW).assertDoesNotExist()
    }

    @Test
    fun given_noCurrentHealthConsent_when_listShown_then_bodyStatsOff() {
        showHome(withoutConsent)

        compose.onNode(hasText("Off")).assertExists()
    }

    @Test
    fun given_account_when_unitsAndAppearancePicked_then_storeGetsThem() {
        showAccount(withConsent)

        compose.onNodeWithTag("${TestIds.ACCOUNT_UNITS}_${Units.LB}").performScrollTo().performClick()
        compose.onNodeWithTag("${TestIds.ACCOUNT_APPEARANCE}_dark").performScrollTo().performClick()

        assertEquals(listOf("units:lb", "appearance:DARK"), calls)
    }

    @Test
    fun given_noConsent_when_bodyStatTapped_then_offValues_andAsksProfile() {
        showAccount(withoutConsent)

        compose.onNodeWithTag(TestIds.ACCOUNT_BODY_STATS).performScrollTo()
        compose.onNodeWithText("Turn on AI use of health details to add these.").assertExists()
        compose.onNodeWithTag(TestIds.ACCOUNT_BODY_STATS).performClick()

        assertEquals(listOf("body"), calls)
    }

    @Test
    fun given_training_when_aDayIsUnpicked_then_saveWaits_untilItMatchesAgain() {
        var saved: TrainingSettings? = null
        compose.setContent {
            YeahBuddyTheme { TrainingDetail(withConsent, invalidField = null, onSave = { saved = it }, onBack = {}) }
        }

        compose.onNodeWithTag("onboarding_day_toggle_1").performScrollTo().performClick()
        compose.onNodeWithTag(TestIds.TRAINING_SAVE).assertIsNotEnabled()
        compose.onNodeWithText("Pick 4 days, or none.").assertExists()

        compose.onNodeWithTag("onboarding_day_toggle_2").performScrollTo().performClick()
        compose.onNodeWithTag(TestIds.TRAINING_SAVE).assertIsEnabled().performClick()
        assertEquals(listOf(2, 3, 5, 6), saved?.trainingDays)
        assertEquals("build_muscle", saved?.goal)
    }
}
