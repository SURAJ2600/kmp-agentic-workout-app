// The Programs list and detail screens with plain states (no Koin): the empty state, cards opening a program, the
// variant switch and Start workout.
package app.yeahbuddy.android.ui.workout

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import app.yeahbuddy.android.ui.theme.YeahBuddyTheme
import app.yeahbuddy.program.ProgramDetailState
import app.yeahbuddy.program.ProgramListState
import app.yeahbuddy.testing.TestIds
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.Test
import kotlin.test.assertEquals

@RunWith(RobolectricTestRunner::class)
class ProgramScreensTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun given_noPrograms_when_listShown_then_emptyStateExplainsHowToStart() {
        compose.setContent {
            YeahBuddyTheme { ProgramListScreen(ProgramListState.Empty, header = {}, onOpenProgram = {}) }
        }

        compose.onNodeWithTag(TestIds.PROGRAMS_EMPTY).assertIsDisplayed()
        compose.onNodeWithText("No programs yet").assertIsDisplayed()
        compose.onNodeWithTag(TestIds.PROGRAM_CARD).assertDoesNotExist()
    }

    @Test
    fun given_programs_when_cardTapped_then_thatProgramOpens() {
        var opened: String? = null
        compose.setContent {
            YeahBuddyTheme {
                ProgramListScreen(
                    ProgramListState.Content(WorkoutPreviewData.programGroups),
                    header = {},
                    onOpenProgram = { opened = it },
                )
            }
        }

        compose.onNodeWithText("Chest, shoulders, triceps").assertIsDisplayed()
        assertEquals(4, compose.onAllNodesWithTag(TestIds.PROGRAM_CARD).fetchSemanticsNodes().size)
        compose.onNodeWithContentDescription("Push · Home, Home, 5 ex · 45 min").performClick()

        assertEquals("push-home", opened)
    }

    @Test
    fun given_program_when_variantAndStartTapped_then_siblingShownAndProgramStarted() {
        val variants = mutableListOf<String>()
        var started: String? = null
        compose.setContent {
            YeahBuddyTheme {
                ProgramDetailScreen(
                    ProgramDetailState.Content(WorkoutPreviewData.programDetail),
                    onBack = {},
                    onVariant = { variants += it },
                    onStart = { started = it },
                )
            }
        }

        compose.onNodeWithText("Barbell row").assertIsDisplayed()
        compose.onNodeWithText("4 × 8").assertIsDisplayed()
        compose.onNodeWithText("Bodyweight").performClick()
        compose.onNodeWithTag(TestIds.PROGRAM_START).performClick()

        assertEquals(listOf("pull-bw"), variants)
        assertEquals("pull-gym", started)
    }

    @Test
    fun given_oneVariantAndTwoPanes_when_shown_then_noSwitchAndNoBackArrow() {
        val single = WorkoutPreviewData.programDetail.copy(variants = WorkoutPreviewData.programDetail.variants.take(1))
        compose.setContent {
            YeahBuddyTheme {
                ProgramDetailScreen(ProgramDetailState.Content(single), onBack = null, onVariant = {}, onStart = {})
            }
        }

        compose.onNodeWithTag(TestIds.PROGRAM_VARIANT).assertDoesNotExist()
        compose.onNodeWithText("Programs").assertDoesNotExist()
    }
}
