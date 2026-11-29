// The Workouts tab's header and switch with stand-in panes (the real ones need Koin), and the Add / Swap sheet's
// content: swap replaces the current exercise (never offering itself), add adds.
package app.yeahbuddy.android.ui.workout

import androidx.activity.ComponentActivity
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import app.yeahbuddy.android.ui.theme.YeahBuddyTheme
import app.yeahbuddy.catalog.ExerciseCard
import app.yeahbuddy.testing.TestIds
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.Test
import kotlin.test.assertEquals

@RunWith(RobolectricTestRunner::class)
class WorkoutsTabTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun given_workoutsTab_when_switched_then_eachSideShownUnderTheSameHeader() {
        var startedEmpty = 0
        compose.setContent {
            YeahBuddyTheme {
                WorkoutsTab(
                    onStartEmpty = { startedEmpty++ },
                    onStartProgram = {},
                    programsContent = { header ->
                        header()
                        Text("programs", Modifier.testTag(FAKE_PROGRAMS))
                    },
                    exercisesContent = { header ->
                        header()
                        Text("exercises", Modifier.testTag(FAKE_EXERCISES))
                    },
                )
            }
        }

        compose.onNodeWithTag(FAKE_PROGRAMS).assertIsDisplayed()
        compose.onNodeWithTag(TestIds.WORKOUTS_EXERCISES).performClick()
        compose.onNodeWithTag(FAKE_EXERCISES).assertIsDisplayed()
        compose.onNodeWithTag(FAKE_PROGRAMS).assertDoesNotExist()
        compose.onNodeWithTag(TestIds.WORKOUTS_ADD).performClick()

        assertEquals(1, startedEmpty)
    }

    @Test
    fun given_swap_when_resultTapped_then_currentExerciseSwapped_andItIsNotOffered() {
        var swapped: String? = null
        var dismissed = 0
        sheet(AddSwapMode.SWAP, onSwap = { swapped = it }, onDismiss = { dismissed++ })

        compose.onNodeWithText("Swap Barbell row").assertIsDisplayed()
        assertEquals(2, compose.onAllNodesWithTag(TestIds.ADD_SWAP_RESULT).fetchSemanticsNodes().size)
        compose.onNodeWithText("Seated cable row").performClick()

        assertEquals("scr", swapped)
        assertEquals(1, dismissed)
    }

    @Test
    fun given_swapSheet_when_addTabChosen_then_resultIsAdded() {
        var added: String? = null
        sheet(AddSwapMode.SWAP, onAdd = { added = it })

        compose.onNodeWithTag(TestIds.ADD_SWAP_TAB_ADD).performClick()
        compose.onNodeWithText("Barbell row").performClick()

        assertEquals("barbell-row", added)
    }

    private fun sheet(
        mode: AddSwapMode,
        onSwap: (String) -> Unit = {},
        onAdd: (String) -> Unit = {},
        onDismiss: () -> Unit = {},
    ) = compose.setContent {
        YeahBuddyTheme {
            AddSwapContent(
                mode = mode,
                current = WorkoutPreviewData.current,
                query = "",
                total = 3,
                results = listOf(
                    ExerciseCard("barbell-row", "Barbell row", "Barbell · Intermediate", "pull", null),
                    ExerciseCard("scr", "Seated cable row", "Cable · Beginner", "pull", null),
                    ExerciseCard("csr", "Chest-supported row", "Dumbbell · Intermediate", "pull", null),
                ),
                onQueryChange = {},
                onSwap = onSwap,
                onAdd = onAdd,
                onDismiss = onDismiss,
            )
        }
    }

    private companion object {
        const val FAKE_PROGRAMS = "fake_programs"
        const val FAKE_EXERCISES = "fake_exercises"
    }
}
