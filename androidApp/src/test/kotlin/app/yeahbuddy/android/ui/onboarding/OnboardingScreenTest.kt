// The onboarding questions as a user sees them, on the JVM with Robolectric: buttons enable once answered, the body
// map is mirrored on the front (user's left on the screen's right) with one checkbox per joint, and typed body stats
// reach the store in kg / cm. The state is a plain Compose state the test changes; the store's rules are in :shared.
package app.yeahbuddy.android.ui.onboarding

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import app.yeahbuddy.android.ui.theme.YeahBuddyTheme
import app.yeahbuddy.model.account.InjuryDto
import app.yeahbuddy.model.account.Units
import app.yeahbuddy.onboarding.OnboardingAnswers
import app.yeahbuddy.onboarding.OnboardingStep
import app.yeahbuddy.onboarding.OnboardingUiState
import app.yeahbuddy.profile.HeightUnits
import app.yeahbuddy.testing.TestIds
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h891dp")
class OnboardingScreenTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private var state by mutableStateOf(OnboardingUiState())
    private val calls = mutableListOf<String>()
    private var weightKg: Double? = null
    private var heightCm: Double? = null

    private fun show(initial: OnboardingUiState) {
        state = initial
        compose.setContent {
            YeahBuddyTheme {
                OnboardingScreen(
                    state,
                    OnboardingActions(
                        onGoal = { calls += "goal:$it" },
                        onExperience = { calls += "experience:$it" },
                        onDaysPerWeek = { calls += "days:$it" },
                        onTrainingDay = { calls += "day:$it" },
                        onSessionMinutes = { calls += "minutes:$it" },
                        onLocation = { calls += "location:$it" },
                        injuries = InjuryActions({ area, side -> calls += "injury:$area:$side" }, { _, _ -> }),
                        bodyStats = BodyStatsActions(
                            onWeightChange = { weightKg = it },
                            onHeightChange = { heightCm = it },
                            onAgeChange = {},
                            onSexSelected = { calls += "sex:$it" },
                            onWeightUnitChange = { calls += "units:$it" },
                        ),
                        onNext = { calls += "next" },
                        onSkip = { calls += "skip" },
                        onBack = { calls += "back" },
                    ),
                )
            }
        }
    }

    @Test
    fun given_firstQuestion_when_shown_then_noBack_continueWaitsForAnAnswer() {
        show(OnboardingUiState())

        compose.onNodeWithText("Question 1 of 6").assertExists()
        compose.onNodeWithTag(TestIds.ONBOARDING_BACK).assertDoesNotExist()
        compose.onNodeWithTag(TestIds.ONBOARDING_CONTINUE).assertIsNotEnabled()

        compose.onNodeWithTag("${TestIds.ONBOARDING_OPTION}_build_muscle").performClick()
        assertEquals(listOf("goal:build_muscle"), calls)

        state = state.copy(answers = OnboardingAnswers(goal = "build_muscle"))
        compose.onNodeWithTag("${TestIds.ONBOARDING_OPTION}_build_muscle").assertIsSelectedRadio()
        compose.onNodeWithTag(TestIds.ONBOARDING_CONTINUE).assertIsEnabled().performClick()
        compose.onNodeWithTag(TestIds.ONBOARDING_SKIP).performClick()
        assertEquals(listOf("goal:build_muscle", "next", "skip"), calls)
    }

    @Test
    fun given_laterQuestion_when_backTapped_then_goesBack() {
        show(OnboardingUiState(step = OnboardingStep.EXPERIENCE))

        compose.onNodeWithText("Question 2 of 6").assertExists()
        compose.onNodeWithTag(TestIds.ONBOARDING_BACK).performClick()

        assertEquals(listOf("back"), calls)
    }

    @Test
    fun given_twoDaysPicked_when_countIsTwo_then_otherDaysDisabled_andSummaryNamesRestDays() {
        show(
            OnboardingUiState(
                step = OnboardingStep.SCHEDULE,
                answers = OnboardingAnswers(daysPerWeek = 2, trainingDays = listOf(1, 3), sessionMinutes = 60),
            ),
        )

        compose.onNodeWithTag("${TestIds.ONBOARDING_DAY_TOGGLE}_1").assertIsOn().assertIsEnabled()
        compose.onNodeWithTag("${TestIds.ONBOARDING_DAY_TOGGLE}_2").assertIsOff().assertIsNotEnabled()
        compose.onNodeWithText("2 sessions of about 60 minutes.", substring = true).assertExists()
        compose.onNodeWithText("Rest days land on Tue, Thu, Fri, Sat and Sun.", substring = true).assertExists()

        compose.onNodeWithContentDescription("More days").performClick()
        compose.onNodeWithTag("${TestIds.ONBOARDING_LENGTH_CHIP}_75").performScrollTo().performClick()
        assertEquals(listOf("days:3", "minutes:75"), calls)
    }

    @Test
    fun given_noDayCount_when_plusTapped_then_startsAtOne() {
        show(OnboardingUiState(step = OnboardingStep.SCHEDULE))

        compose.onNodeWithContentDescription("More days").performClick()

        assertEquals(listOf("days:1"), calls)
    }

    @Test
    fun given_frontBodyMap_when_shown_then_mirrored_andEachJointIsACheckbox() {
        show(OnboardingUiState(step = OnboardingStep.INJURIES))

        val left = compose.onNodeWithTag("${TestIds.ONBOARDING_BODY_MAP}_front_knee_left")
        val right = compose.onNodeWithTag("${TestIds.ONBOARDING_BODY_MAP}_front_knee_right")
        left.assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Checkbox))
        left.assert(SemanticsMatcher.expectValue(SemanticsProperties.ContentDescription, listOf("Left knee")))
        // The figure faces the user: their left knee is on the right of the screen.
        assertTrue(left.getUnclippedBoundsInRoot().left > right.getUnclippedBoundsInRoot().left)

        left.performScrollTo().performClick()
        assertEquals(listOf("injury:knee:left"), calls)
    }

    @Test
    fun given_pickedInjuries_when_shown_then_namedChips_andBothSidesChipRemovesBoth() {
        show(
            OnboardingUiState(
                step = OnboardingStep.INJURIES,
                answers = OnboardingAnswers(
                    injuries = listOf(InjuryDto("knee", "left"), InjuryDto("shoulder", "both")),
                ),
            ),
        )

        compose.onNodeWithTag("${TestIds.ONBOARDING_BODY_MAP}_front_knee_left").assertIsOn()
        compose.onNodeWithTag("${TestIds.ONBOARDING_BODY_MAP}_front_shoulder_right").assertIsOn()
        compose.onNodeWithTag("${TestIds.ONBOARDING_INJURY_CHIP}_knee").assertExists()
        compose.onNodeWithText("Added to Left knee.").assertExists() // the note goes with the first pick

        compose.onNodeWithTag("${TestIds.ONBOARDING_INJURY_CHIP}_shoulder").performScrollTo().performClick()
        assertEquals(listOf("injury:shoulder:left", "injury:shoulder:right"), calls)
    }

    @Test
    fun given_backView_when_turnedAround_then_backJointsNotMirrored() {
        show(OnboardingUiState(step = OnboardingStep.INJURIES))

        compose.onNodeWithTag(TestIds.ONBOARDING_BODY_MAP_FLIP).performScrollTo().performClick()

        val left = compose.onNodeWithTag("${TestIds.ONBOARDING_BODY_MAP}_back_knee_left").getUnclippedBoundsInRoot()
        val right = compose.onNodeWithTag("${TestIds.ONBOARDING_BODY_MAP}_back_knee_right").getUnclippedBoundsInRoot()
        assertTrue(left.left < right.left)
        compose.onNodeWithTag("${TestIds.ONBOARDING_BODY_MAP}_back_lower_back").assertExists()
    }

    @Test
    fun given_bodyMap_when_turnedAround_then_captionNamesTheViewShown() {
        show(OnboardingUiState(step = OnboardingStep.INJURIES))
        compose.onNodeWithTag(TestIds.ONBOARDING_BODY_MAP_VIEW).assertTextEquals("Front of body")

        compose.onNodeWithTag(TestIds.ONBOARDING_BODY_MAP_FLIP).performScrollTo().performClick()
        compose.onNodeWithTag(TestIds.ONBOARDING_BODY_MAP_VIEW).assertTextEquals("Back of body")

        compose.onNodeWithTag(TestIds.ONBOARDING_BODY_MAP_FLIP).performScrollTo().performClick()
        compose.onNodeWithTag(TestIds.ONBOARDING_BODY_MAP_VIEW).assertTextEquals("Front of body")
        compose.onNodeWithText("Back of body").assertDoesNotExist() // no caption naming the hidden side
    }

    @Test
    fun given_poundsAndCentimetres_when_typed_then_storeGetsKgAndCm() {
        show(OnboardingUiState(step = OnboardingStep.BODY_STATS, weightUnit = Units.LB, heightUnit = HeightUnits.CM))

        compose.onNodeWithText("Question 6 of 6 · optional").assertExists()
        compose.onNodeWithTag(TestIds.ONBOARDING_WEIGHT).performTextInput("172")
        compose.onNodeWithTag(TestIds.ONBOARDING_HEIGHT).performTextInput("180")

        assertEquals(78.02, weightKg)
        assertEquals(180.0, heightCm)
        compose.onNodeWithTag(TestIds.ONBOARDING_CONTINUE).assertIsEnabled()
        compose.onNodeWithText("Finish setup").assertExists()
        compose.onNodeWithText("Skip for now").assertExists()
    }

    @Test
    fun given_feetInches_when_typed_then_storeGetsCm() {
        show(OnboardingUiState(step = OnboardingStep.BODY_STATS, heightUnit = HeightUnits.FT_IN))

        compose.onNodeWithTag(TestIds.ONBOARDING_HEIGHT).performTextInput("5")
        compose.onNodeWithTag("${TestIds.ONBOARDING_HEIGHT}_inches").performTextInput("11")

        assertEquals(180.3, heightCm)
    }

    @Test
    fun given_refusedWeight_when_shown_then_saysWhichBox() {
        show(OnboardingUiState(step = OnboardingStep.BODY_STATS, invalidField = "weightKg"))

        compose.onNodeWithText("Check this weight.").assertExists()
    }

    private fun androidx.compose.ui.test.SemanticsNodeInteraction.assertIsSelectedRadio() =
        assert(SemanticsMatcher.expectValue(SemanticsProperties.Selected, true))
}
