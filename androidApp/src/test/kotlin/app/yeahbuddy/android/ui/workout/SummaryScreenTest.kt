// The finish summary (s-summary): title + date, the PR with its previous best, volume, and calories that always
// say "estimated" with an info tip (the 70 kg note when no body weight is known). No Rex line, no Share.
package app.yeahbuddy.android.ui.workout

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import app.yeahbuddy.android.ui.theme.YeahBuddyTheme
import app.yeahbuddy.testing.TestIds
import app.yeahbuddy.workout.StatValue
import app.yeahbuddy.workout.WorkoutSummary
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.Locale
import java.util.TimeZone
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "en-w411dp-h914dp")
class SummaryScreenTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private var done = 0
    private val zone = TimeZone.getDefault()
    private val locale = Locale.getDefault()

    @BeforeTest
    fun setUp() {
        TimeZone.setDefault(TimeZone.getTimeZone("UTC"))
        Locale.setDefault(Locale.UK)
    }

    @AfterTest
    fun tearDown() {
        TimeZone.setDefault(zone)
        Locale.setDefault(locale)
    }

    private fun show(summary: WorkoutSummary = WorkoutPreviewData.summary) = compose.setContent {
        YeahBuddyTheme { SummaryScreen(summary, "pull", onDone = { done++ }) }
    }

    @Test
    fun given_summary_when_shown_then_titleDateAndVolume() {
        show()

        compose.onNodeWithText("Pull day complete").assertIsDisplayed()
        compose.onNodeWithText("Mon 16 Nov · 52 min").assertIsDisplayed()
        compose.onNodeWithText("9,840").assertIsDisplayed()
        compose.onNodeWithText("kg volume").assertIsDisplayed()
    }

    @Test
    fun given_aVolumeWithASpaceInTheNumber_when_shown_then_theWholeNumberIsTheNumeral() {
        show(WorkoutPreviewData.summary.copy(volume = StatValue("8 920", "kg")))

        compose.onNodeWithText("8 920").assertIsDisplayed()
        compose.onNodeWithText("kg volume").assertIsDisplayed()
    }

    @Test
    fun given_pr_when_shown_then_prRowWithPreviousBestAndDate() {
        show()

        compose.onNodeWithTag(TestIds.SUMMARY_PR).assertIsDisplayed()
        compose.onNodeWithContentDescription(
            "Personal record. Barbell row · previous best 80 kg × 8 on 2 Nov, Heaviest weight: 82.5 kg × 8",
        ).assertExists()
    }

    @Test
    fun given_calories_when_infoTapped_then_estimatedWithTheTip() {
        show()

        compose.onNodeWithText("~310").assertIsDisplayed()
        compose.onNodeWithText("kcal, estimated").assertIsDisplayed()
        compose.onNodeWithText(WorkoutPreviewData.summary.caloriesTip).assertDoesNotExist()

        compose.onNodeWithContentDescription("How this is calculated").performClick()

        compose.onNodeWithText("Based on 70 kg — add your weight in Profile for a better estimate").assertIsDisplayed()
    }

    @Test
    fun given_noCaloriesNoPr_when_shown_then_neitherShows() {
        show(WorkoutPreviewData.summary.copy(prs = emptyList(), calories = null))

        compose.onNodeWithTag(TestIds.SUMMARY_PR).assertDoesNotExist()
        compose.onNodeWithTag(TestIds.SUMMARY_CALORIES).assertDoesNotExist()
        compose.onNodeWithContentDescription("How this is calculated").assertDoesNotExist()
    }

    @Test
    fun given_summary_when_doneTapped_then_closes_andNoShareOrRex() {
        show()

        compose.onNodeWithTag(TestIds.SUMMARY_DONE).performClick()

        assertEquals(1, done)
        compose.onNodeWithText("Share report").assertDoesNotExist()
        compose.onNodeWithText("Rex", substring = true).assertDoesNotExist()
    }

    @Test
    fun given_anOnDeviceLine_when_shown_then_theLineAndItsCaption() {
        show(WorkoutPreviewData.summary.copy(summaryLine = "Strong pull day, rows up 5 kg."))

        compose.onNodeWithTag(TestIds.SUMMARY_AI_LINE).assertIsDisplayed()
        compose.onNodeWithText("Strong pull day, rows up 5 kg.").assertIsDisplayed()
        compose.onNodeWithText("Written on your phone").assertIsDisplayed()
    }

    @Test
    fun given_noOnDeviceLine_when_shown_then_nothingInItsPlace() {
        show()

        compose.onNodeWithTag(TestIds.SUMMARY_AI_LINE).assertDoesNotExist()
        compose.onNodeWithText("Written on your phone").assertDoesNotExist()
    }
}
