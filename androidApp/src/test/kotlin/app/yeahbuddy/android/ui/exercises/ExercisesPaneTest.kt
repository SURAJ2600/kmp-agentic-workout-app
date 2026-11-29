// The list-detail pane on a phone-sized window (Robolectric's default is compact): one pane at a time, tapping a
// card opens its detail with a back button. Stand-ins replace the real routes (Koin).
package app.yeahbuddy.android.ui.exercises

import androidx.activity.ComponentActivity
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import app.yeahbuddy.android.ui.theme.YeahBuddyTheme
import app.yeahbuddy.testing.TestIds
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.Test

@RunWith(RobolectricTestRunner::class)
class ExercisesPaneTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun given_compactWindow_when_cardOpened_then_detailReplacesList_withBack_andBackReturns() {
        compose.setContent {
            YeahBuddyTheme {
                ExercisesPane(
                    listContent = { _, onOpen -> Button(onClick = { onOpen("row") }) { Text("list") } },
                    detailContent = { id, onBack ->
                        Button(onClick = { onBack?.invoke() }) { Text("detail $id, back ${onBack != null}") }
                    },
                )
            }
        }
        compose.onNodeWithText("list").assertIsDisplayed()

        compose.onNodeWithText("list").performClick()
        compose.onNodeWithText("detail row, back true").assertIsDisplayed()
        compose.onNodeWithText("list").assertDoesNotExist()

        compose.onNodeWithText("detail row, back true").performClick()
        compose.onNodeWithText("list").assertIsDisplayed()
    }

    @Test
    fun given_tabOpened_when_listPaneShown_then_searchIsNotFocused_untilTapped() {
        // The scaffold moves focus into the pane it shows; the search field must not take it (keyboard over the grid).
        // Opened after a first frame without it, like switching to the Workouts tab (the bug didn't show otherwise).
        var workouts by mutableStateOf(false)
        compose.setContent {
            YeahBuddyTheme {
                if (workouts) {
                    ExercisesPane(
                        listContent = { _, _ ->
                            ExerciseListScreen(ExercisePreviewData.list, ExercisePreviewData.noActions)
                        },
                    )
                }
            }
        }
        compose.waitForIdle()
        workouts = true
        compose.waitForIdle()

        compose.onNodeWithTag(TestIds.EXERCISES_SEARCH).assertIsNotFocused()

        compose.onNodeWithTag(TestIds.EXERCISES_SEARCH).performClick()
        compose.onNodeWithTag(TestIds.EXERCISES_SEARCH).assertIsFocused()
    }

    @Test
    fun given_listPaneShown_then_plainTextHeadingIsNotAFocusStop() {
        // The pane itself takes the scaffold's focus; the heading stays plain text (no extra TalkBack/D-pad stop).
        compose.setContent {
            YeahBuddyTheme {
                ExercisesPane(
                    listContent = { _, _ ->
                        ExerciseListScreen(ExercisePreviewData.list, ExercisePreviewData.noActions)
                    },
                )
            }
        }

        compose.onNode(isHeading()).assertIsDisplayed()
        compose.onNode(isHeading()).assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.Focused))
    }
}
