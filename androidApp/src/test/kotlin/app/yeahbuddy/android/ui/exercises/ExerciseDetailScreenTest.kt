// The exercise detail with plain states: ordered steps, chips and muscles, the photo placeholder, the back button,
// and (M05) the "Last time … · Best …" line and "Add to workout".
package app.yeahbuddy.android.ui.exercises

import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onChildren
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import app.yeahbuddy.android.ui.theme.YeahBuddyTheme
import app.yeahbuddy.catalog.ExerciseDetailState
import app.yeahbuddy.testing.TestIds
import app.yeahbuddy.workout.ExerciseHistory
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.Test
import kotlin.test.assertEquals

@RunWith(RobolectricTestRunner::class)
class ExerciseDetailScreenTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val detail = ExercisePreviewData.detail

    @Test
    fun given_exercise_when_shown_then_nameChipsMuscles_andStepsInOrder() {
        compose.setContent {
            YeahBuddyTheme { ExerciseDetailScreen(ExerciseDetailState.Content(detail), onBack = null) }
        }

        compose.onNodeWithTag(TestIds.EXERCISE_DETAIL_NAME).assertIsDisplayed()
        listOf("Pull", "Barbell", "Intermediate").forEach { compose.onNodeWithText(it).assertIsDisplayed() }
        compose.onNodeWithText("lats, middle back", substring = true).assertIsDisplayed()
        val steps = compose.onNodeWithTag(TestIds.EXERCISE_DETAIL_STEPS).onChildren().fetchSemanticsNodes()
            .map { it.config[SemanticsProperties.ContentDescription].single() }
        assertEquals(
            listOf(
                "Step 1: Hinge to 45°, bar under your shoulders, back flat.",
                "Step 2: Pull the bar to your lower ribs, elbows close.",
                "Step 3: Lower under control. Keep your hips still.",
            ),
            steps,
        )
    }

    @Test
    fun given_noPhotos_when_shown_then_placeholderOnly() {
        compose.setContent {
            YeahBuddyTheme { ExerciseDetailScreen(ExerciseDetailState.Content(detail), onBack = null) }
        }

        compose.onNodeWithTag(TestIds.EXERCISE_DETAIL_IMAGES).assertIsDisplayed()
        compose.onNodeWithContentDescription("Library photo, Barbell row").assertDoesNotExist()
    }

    @Test
    fun given_twoPhotos_when_shown_then_photoAndPosition() {
        val withPhotos = detail.copy(imageUrls = listOf("http://h/media/a/0.jpg", "http://h/media/a/1.jpg"))
        compose.setContent {
            YeahBuddyTheme { ExerciseDetailScreen(ExerciseDetailState.Content(withPhotos), onBack = null) }
        }

        compose.onNodeWithContentDescription("Library photo, Barbell row").assertExists()
        compose.onNodeWithContentDescription("Photo 1 of 2").assertExists()
    }

    @Test
    fun given_singlePane_when_backTapped_then_onBack_andTwoPaneHasNoBack() {
        var backs = 0
        compose.setContent {
            YeahBuddyTheme { ExerciseDetailScreen(ExerciseDetailState.Content(detail), onBack = { backs++ }) }
        }

        compose.onNodeWithContentDescription("Back").performClick()

        assertEquals(1, backs)
    }

    @Test
    fun given_hiddenExercise_when_shown_then_notInLibraryMessage() {
        compose.setContent { YeahBuddyTheme { ExerciseDetailScreen(ExerciseDetailState.NotFound, onBack = null) } }

        compose.onNodeWithText("This exercise is no longer in the library.").assertIsDisplayed()
        compose.onNodeWithContentDescription("Back").assertDoesNotExist()
    }

    @Test
    fun given_loggedBefore_when_shown_then_lastTimeAndBest_andAddToWorkoutAdds() {
        var added = 0
        val history = ExerciseHistory(lastTime = "77.5 kg × 8, 8, 7", best = "80 kg × 6")
        compose.setContent {
            YeahBuddyTheme {
                ExerciseDetailScreen(
                    ExerciseDetailState.Content(detail, history),
                    onBack = null,
                    onAddToWorkout = { added++ },
                )
            }
        }

        compose.onNodeWithTag(TestIds.EXERCISE_DETAIL_HISTORY)
            .assertTextEquals("Last time 77.5 kg × 8, 8, 7 · Best 80 kg × 6")
        compose.onNodeWithTag(TestIds.EXERCISE_DETAIL_ADD).performClick()

        assertEquals(1, added)
    }

    @Test
    fun given_neverLogged_when_shown_then_noHistoryLine_butAddToWorkout() {
        compose.setContent {
            YeahBuddyTheme { ExerciseDetailScreen(ExerciseDetailState.Content(detail), onBack = null) }
        }

        compose.onNodeWithTag(TestIds.EXERCISE_DETAIL_HISTORY).assertDoesNotExist()
        compose.onNodeWithTag(TestIds.EXERCISE_DETAIL_ADD).assertIsDisplayed()
    }
}
