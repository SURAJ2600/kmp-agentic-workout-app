// The full History list (months, paging, empty state), the muscle map (period switch, the text twin of the figures),
// the Today tab's navigation between its pages, and the history ViewModels forwarding to their stores.
package app.yeahbuddy.android.ui.history

import androidx.activity.ComponentActivity
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import app.yeahbuddy.android.ui.theme.YeahBuddyTheme
import app.yeahbuddy.android.ui.today.TodayTab
import app.yeahbuddy.history.HistoryDetailStore
import app.yeahbuddy.history.HistoryState
import app.yeahbuddy.history.HistoryStore
import app.yeahbuddy.history.MuscleMapPeriod
import app.yeahbuddy.history.MuscleMapStore
import app.yeahbuddy.testing.TestIds
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.Test
import kotlin.test.assertEquals

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "en-w411dp-h914dp")
class HistoryScreensTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val taps = mutableListOf<String>()

    private fun list(state: HistoryState) = compose.setContent {
        YeahBuddyTheme {
            HistoryListScreen(
                state,
                onBack = { taps += "back" },
                onOpenWorkout = { taps += "open:$it" },
                onLoadMore = { taps += "more" },
                onBrowsePrograms = { taps += "programs" },
            )
        }
    }

    @Test
    fun given_history_when_shown_then_rowsUnderTheirMonth_andTapOpensTheWorkout() {
        list(HistoryPreviewData.list)

        compose.onNodeWithTag(TestIds.HISTORY_LIST).assertExists()
        compose.onNodeWithText("November 2026").assertIsDisplayed()
        compose.onNodeWithText("October 2026").assertIsDisplayed()
        assertEquals(6, compose.onAllNodesWithTag(TestIds.HISTORY_ROW).fetchSemanticsNodes().size)
        compose.onAllNodesWithTag(TestIds.HISTORY_ROW)[1].performClick()

        assertEquals(listOf("open:w2"), taps) // Leg day; no more pages, so nothing else was asked
    }

    @Test
    fun given_morePages_when_endIsOnScreen_then_nextPageAsked() {
        list(HistoryPreviewData.list.copy(canLoadMore = true))

        compose.waitForIdle()

        assertEquals(listOf("more"), taps)
    }

    @Test
    fun given_nothingLogged_when_historyShown_then_emptyStateWithBrowsePrograms() {
        list(HistoryState(loading = false, isEmpty = true))

        compose.onNodeWithText("No workouts yet").assertIsDisplayed()
        compose.onNodeWithTag(TestIds.HISTORY_ROW).assertDoesNotExist()
        compose.onNodeWithText("Browse programs").performClick()
        compose.onNodeWithContentDescription("Back").performClick()

        assertEquals(listOf("programs", "back"), taps)
    }

    @Test
    fun given_muscleMap_when_thirtyDaysTapped_then_periodSelected_andGroupsReadAsText() {
        val picked = mutableListOf<MuscleMapPeriod>()
        compose.setContent {
            YeahBuddyTheme {
                MuscleMapScreen(HistoryPreviewData.muscleMap, onBack = {}, onSelectPeriod = { picked += it })
            }
        }

        compose.onNodeWithTag(TestIds.MUSCLE_MAP_PERIOD).assertIsDisplayed()
        compose.onNodeWithText("30 days").performClick()
        compose.onNodeWithContentDescription("Chest: 12 sets").assertExists()
        compose.onNodeWithContentDescription("Lower back: 0 sets").assertExists()
        compose.onNodeWithText("Fewer sets").assertIsDisplayed()
        compose.onNodeWithContentDescription("Muscle balance, back view. The list below has the same numbers.")
            .assertIsDisplayed()

        assertEquals(listOf(MuscleMapPeriod.MONTH), picked)
    }

    @Test
    fun given_todayTab_when_linksFollowed_then_eachPageOpens_andBackReturnsHome() {
        compose.setContent {
            YeahBuddyTheme {
                TodayTab(
                    onBrowsePrograms = {},
                    dashboard = { links ->
                        Column {
                            Text("all", Modifier.clickable(onClick = links.onOpenHistory))
                            Text("row", Modifier.clickable { links.onOpenWorkout("w7") })
                            Text("map", Modifier.clickable(onClick = links.onOpenMuscleMap))
                        }
                    },
                    history = { back -> Text("history page", Modifier.clickable(onClick = back)) },
                    workout = { id, back -> Text("workout $id", Modifier.clickable(onClick = back)) },
                    muscleMap = { back -> Text("map page", Modifier.clickable(onClick = back)) },
                )
            }
        }

        compose.onNodeWithText("all").performClick()
        compose.onNodeWithText("history page").performClick()
        compose.onNodeWithText("row").performClick()
        compose.onNodeWithText("workout w7").performClick()
        compose.onNodeWithText("map").performClick()
        compose.onNodeWithText("map page").performClick()

        compose.onNodeWithText("all").assertIsDisplayed()
    }

    @Test
    fun given_historyViewModels_when_intents_then_forwardedToStores() {
        val history = mockk<HistoryStore>(relaxed = true) { every { state } returns MutableStateFlow(HistoryState()) }
        val map = mockk<MuscleMapStore>(relaxed = true)
        val detail = mockk<HistoryDetailStore>(relaxed = true)

        HistoryViewModel(history).loadMore()
        MuscleMapViewModel(map).selectPeriod(MuscleMapPeriod.MONTH)
        HistoryDetailViewModel(detail).apply {
            repeat()
            delete()
            cancelDelete()
            confirmDelete()
        }

        verify { history.loadMore() }
        verify { map.selectPeriod(MuscleMapPeriod.MONTH) }
        verify { detail.repeat() }
        verify { detail.delete() }
        verify { detail.cancelDelete() }
        verify { detail.confirmDelete() }
    }
}
