// The Exercises grid as a user sees it, on the JVM with Robolectric: plain ExerciseListState in, no Koin or network.
package app.yeahbuddy.android.ui.exercises

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performTextInput
import app.yeahbuddy.android.ui.theme.YeahBuddyTheme
import app.yeahbuddy.catalog.ExerciseFilters
import app.yeahbuddy.catalog.ExerciseListContent
import app.yeahbuddy.catalog.ExerciseListState
import app.yeahbuddy.catalog.FilterOption
import app.yeahbuddy.testing.TestIds
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.Test
import kotlin.test.assertEquals

@RunWith(RobolectricTestRunner::class)
class ExerciseListScreenTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val sent = mutableListOf<String>()

    private val actions = ExerciseListActions(
        onQueryChange = { sent += "query:$it" },
        onBodyPartSelected = { sent += "body:$it" },
        onEquipmentSelected = { sent += "equipment:$it" },
        onLevelSelected = { sent += "level:$it" },
        onCategorySelected = { sent += "category:$it" },
        onClearFilters = { sent += "clear" },
        onRefresh = { sent += "refresh" },
        onOpenExercise = { sent += "open:$it" },
    )

    private fun show(state: ExerciseListState) = compose.setContent {
        YeahBuddyTheme { ExerciseListScreen(state, actions) }
    }

    @Test
    fun given_content_when_shown_then_cardsCountAndSearchHint_andTapOpensExercise() {
        show(ExercisePreviewData.list)

        compose.onNodeWithText("Barbell row").assertIsDisplayed()
        compose.onNodeWithText("Barbell · Intermediate").assertIsDisplayed()
        compose.onNodeWithTag(TestIds.EXERCISES_COUNT).assertIsDisplayed()
        compose.onNodeWithText("4 exercises").assertIsDisplayed()
        compose.onNodeWithText("Search 873 exercises").assertIsDisplayed()

        compose.onAllNodesWithTag(TestIds.EXERCISE_CARD)[0].performClick() // a lazy grid composes visible cards only

        assertEquals(listOf("open:row"), sent)
    }

    @Test
    fun given_typing_when_searchChanges_then_queryIsSent() {
        show(ExercisePreviewData.list)

        compose.onNodeWithTag(TestIds.EXERCISES_SEARCH).performTextInput("row")

        assertEquals(listOf("query:row"), sent)
    }

    @Test
    fun given_chips_when_tapped_then_unselectedSendsValue_andSelectedSendsNull() {
        show(ExercisePreviewData.list) // "Back" is selected in the preview state

        compose.onNodeWithText("Chest").performClick()
        compose.onNodeWithText("Back").performClick()
        compose.onNodeWithText("Barbell").performClick()

        assertEquals(listOf("body:chest", "body:null", "equipment:barbell"), sent)
    }

    @Test
    fun given_filtersChip_when_tapped_then_sheetWithLevelAndCategory() {
        show(ExercisePreviewData.list)

        compose.onNodeWithTag(TestIds.EXERCISES_FILTERS).performClick()
        compose.onNodeWithText("Intermediate").performClick()

        compose.onNodeWithTag(TestIds.EXERCISES_FILTER_SHEET).assertIsDisplayed()
        assertEquals(listOf("level:intermediate"), sent)
    }

    @Test
    fun given_noResultsWithFilters_when_shown_then_messageAndClearFilters() {
        show(ExercisePreviewData.noResults)

        compose.onNodeWithTag(TestIds.EXERCISES_NO_RESULTS).assertIsDisplayed()
        compose.onNodeWithTag(TestIds.EXERCISES_CLEAR_FILTERS).performClick()

        assertEquals(listOf("clear"), sent)
    }

    @Test
    fun given_filtersSet_when_shown_then_filtersChipCountsThem_textAndContentDescription() {
        show(ExercisePreviewData.list.copy(filters = ExerciseFilters(bodyPart = "back", level = "beginner")))

        compose.onNodeWithText("Filters · 2").assertIsDisplayed()
        compose.onNodeWithTag(TestIds.EXERCISES_FILTERS).assertContentDescriptionEquals("Filters, 2 active")
    }

    @Test
    fun given_noFilters_when_shown_then_filtersChipHasNoCount() {
        show(ExercisePreviewData.list.copy(filters = ExerciseFilters()))

        compose.onNodeWithText("Filters").assertIsDisplayed()
        compose.onNodeWithTag(TestIds.EXERCISES_FILTERS).assertContentDescriptionEquals("Filters")
    }

    @Test
    fun given_noResultsWithQueryAndFilters_when_shown_then_titleNamesBoth() {
        show(
            ExercisePreviewData.noResults.copy(
                query = " Bent Over ",
                filters = ExerciseFilters(equipment = "body only", level = "beginner"),
            ),
        )

        compose.onNodeWithText("No exercises match “Bent Over” with Body only, Beginner").assertIsDisplayed()
        compose.onNodeWithTag(TestIds.EXERCISES_CLEAR_FILTERS).assertIsDisplayed()
    }

    @Test
    fun given_noResultsWithOnlyQueryOrOnlyFilters_when_shown_then_titleNamesWhatIsSet() {
        var state by mutableStateOf(ExercisePreviewData.noResults.copy(filters = ExerciseFilters()))
        compose.setContent { YeahBuddyTheme { ExerciseListScreen(state, actions) } }

        compose.onNodeWithText("No exercises match “zercher”").assertIsDisplayed()

        state = ExercisePreviewData.noResults.copy(query = "")
        compose.onNodeWithText("No exercises with Back").assertIsDisplayed()
    }

    @Test
    fun given_chipRowScrolled_when_filtersChange_then_rowBackAtTheStart_soTheChosenChipShows() {
        val many = (1..30).map { FilterOption("gear$it", "Gear $it") }
        val start = ExercisePreviewData.list.let {
            it.copy(filters = ExerciseFilters(), options = it.options.copy(equipment = many))
        }
        var state by mutableStateOf(start)
        compose.setContent { YeahBuddyTheme { ExerciseListScreen(state, actions) } }
        compose.onNodeWithTag(TestIds.EXERCISES_CHIPS).performScrollToIndex(31)
        compose.onNodeWithTag(TestIds.EXERCISES_FILTERS).assertDoesNotExist()

        state = start.copy(filters = ExerciseFilters(equipment = "gear30")) // chosen chips come right after Filters

        compose.onNodeWithTag(TestIds.EXERCISES_FILTERS).assertIsDisplayed()
        compose.onNodeWithText("Gear 30").assertIsDisplayed()
    }

    @Test
    fun given_noResultsWithoutFilters_when_shown_then_noClearButton() {
        show(ExercisePreviewData.noResults.copy(filters = ExerciseFilters()))

        compose.onNodeWithTag(TestIds.EXERCISES_NO_RESULTS).assertIsDisplayed()
        compose.onNodeWithTag(TestIds.EXERCISES_CLEAR_FILTERS).assertDoesNotExist()
    }

    @Test
    fun given_emptyLibrary_when_shown_then_emptyMessage_noCount() {
        show(ExerciseListState(content = ExerciseListContent.Empty))

        compose.onNodeWithTag(TestIds.EXERCISES_EMPTY).assertIsDisplayed()
        compose.onNodeWithTag(TestIds.EXERCISES_COUNT).assertDoesNotExist()
    }

    @Test
    fun given_offline_when_shown_then_offlineHint_andGridStillThere() {
        show(ExercisePreviewData.list.copy(offline = true))

        compose.onNodeWithTag(TestIds.EXERCISES_OFFLINE).assertIsDisplayed()
        compose.onNodeWithText("Barbell row").assertIsDisplayed()
    }
}
