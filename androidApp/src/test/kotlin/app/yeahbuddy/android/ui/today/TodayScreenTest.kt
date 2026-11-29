// The Today screen as a user sees it, on the JVM with Robolectric: plain TodayState in, no Koin or DB. Covers the
// stats line (each part its own node; parts hidden per the contract), the strip's TalkBack sentences, the Today card,
// the empty state (s-states) and where each tap goes.
package app.yeahbuddy.android.ui.today

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import app.yeahbuddy.android.ui.theme.YeahBuddyTheme
import app.yeahbuddy.rules.BalanceRow
import app.yeahbuddy.testing.TestIds
import app.yeahbuddy.today.TodayState
import app.yeahbuddy.today.WeekLine
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.Test
import kotlin.test.assertEquals

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "en-w411dp-h914dp")
class TodayScreenTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val taps = mutableListOf<String>()
    private val actions = TodayActions(
        onStart = { taps += "start" },
        onRefresh = { taps += "refresh" },
        onOpenHistory = { taps += "history" },
        onOpenWorkout = { taps += "workout:$it" },
        onOpenMuscleMap = { taps += "map" },
        onBrowsePrograms = { taps += "programs" },
    )

    private fun show(state: TodayState, showServerCard: Boolean = false, twoColumns: Boolean = false) {
        compose.setContent {
            YeahBuddyTheme { TodayScreen(state, actions, showServerCard, twoColumns = twoColumns) }
        }
    }

    private fun withStats(stats: WeekLine) = TodayPreviewData.content.copy(stats = stats)

    @Test
    fun given_fullWeek_when_shown_then_eachStatsPartIsItsOwnText() {
        show(TodayPreviewData.content)

        compose.onNodeWithTag(TestIds.TODAY_SCREEN).assertExists()
        compose.onNodeWithTag(TestIds.TODAY_WEEK_SESSIONS).assertTextEquals("3 of 4 sessions")
        compose.onNodeWithTag(TestIds.TODAY_WEEK_VOLUME).assertTextEquals("12,480 kg")
        compose.onNodeWithTag(TestIds.TODAY_WEEK_CALORIES).assertTextEquals("~920 kcal estimated")
        compose.onNodeWithTag(TestIds.TODAY_WEEK_STREAK).assertTextEquals("3-week streak")
    }

    @Test
    fun given_noTarget_noCalories_noStreak_when_shown_then_onlySessionsAndVolume() {
        show(withStats(TodayPreviewData.stats.copy(sessions = 1, target = null, caloriesKcal = null, streakWeeks = 0)))

        compose.onNodeWithTag(TestIds.TODAY_WEEK_SESSIONS).assertTextEquals("1 session")
        compose.onNodeWithTag(TestIds.TODAY_WEEK_VOLUME).assertTextEquals("12,480 kg")
        compose.onNodeWithTag(TestIds.TODAY_WEEK_CALORIES).assertDoesNotExist()
        compose.onNodeWithTag(TestIds.TODAY_WEEK_STREAK).assertDoesNotExist()
        compose.onNodeWithContentDescription("How calories are estimated").assertDoesNotExist()
    }

    @Test
    fun given_noTarget_when_severalSessions_then_pluralWithoutOf() {
        show(withStats(TodayPreviewData.stats.copy(sessions = 3, target = null)))

        compose.onNodeWithTag(TestIds.TODAY_WEEK_SESSIONS).assertTextEquals("3 sessions")
    }

    @Test
    fun given_calories_when_infoTapped_then_tipShown() {
        show(TodayPreviewData.content)
        compose.onNodeWithText("Estimated from the exercises and the time — not measured").assertDoesNotExist()

        compose.onNodeWithContentDescription("How calories are estimated").performClick()

        compose.onNodeWithText("Estimated from the exercises and the time — not measured").assertIsDisplayed()
    }

    @Test
    fun given_week_when_shown_then_eachStripCellIsOneSentenceForTalkBack() {
        show(TodayPreviewData.content)

        compose.onNodeWithContentDescription("Tuesday 10, push workout").assertIsDisplayed()
        compose.onNodeWithContentDescription("Wednesday 11, rest day").assertIsDisplayed()
        compose.onNodeWithContentDescription("Saturday 14, cardio workout").assertIsDisplayed()
        compose.onNodeWithText("Tue").assertDoesNotExist() // the parts are not read one by one
    }

    @Test
    fun given_twoWorkoutsOnADay_or_untagged_when_shown_then_sentenceSaysSo() {
        val week = TodayPreviewData.week.toMutableList().apply {
            this[0] = this[0].copy(sessions = 2)
            this[2] = this[2].copy(split = null)
        }
        show(TodayPreviewData.content.copy(week = week))

        compose.onNodeWithContentDescription("Tuesday 10, 2 workouts").assertExists()
        compose.onNodeWithContentDescription("Thursday 12, workout").assertExists()
    }

    @Test
    fun given_suggestion_when_startTapped_then_startSuggestedCalled() {
        show(TodayPreviewData.content)

        compose.onNodeWithText("Pull day").assertIsDisplayed()
        compose.onNodeWithText("Last trained 8 days ago").assertIsDisplayed()
        compose.onNodeWithTag(TestIds.TODAY_CARD_START).performScrollTo().performClick()

        assertEquals(listOf("start"), taps)
    }

    @Test
    fun given_daysSinceTrained_when_shown_then_subtitleMatchesContract() {
        val cases = mapOf(
            0 to "Trained today",
            1 to "Last trained yesterday",
            null to "Not trained in the last 4 weeks",
        )
        var state by mutableStateOf(TodayPreviewData.content)
        compose.setContent {
            YeahBuddyTheme { TodayScreen(state, actions, false, twoColumns = false) }
        }
        cases.forEach { (value, text) ->
            state =
                TodayPreviewData.content.copy(
                    suggestion = TodayPreviewData.content.suggestion?.copy(daysSinceTrained = value),
                )
            compose.onNodeWithText(text).assertExists()
        }
    }

    @Test
    fun given_balance_when_shown_then_rowsCarryTheirIds_andTapOpensMap() {
        show(TodayPreviewData.content)

        compose.onNodeWithTag(TestIds.todayMuscleRow(BalanceRow.PUSH))
            .assertExists()
            .assert(hasContentDescription("Chest, shoulders: 12 sets"))
        compose.onNodeWithTag(TestIds.todayMuscleRow(BalanceRow.PULL))
            .assert(hasContentDescription("Back, biceps: 0 sets"))
        compose.onNodeWithTag(TestIds.MUSCLE_MAP_OPEN).performScrollTo().performClick()

        assertEquals(listOf("map"), taps)
    }

    @Test
    fun given_recent_when_rowAndSeeAllTapped_then_historyOpens() {
        show(TodayPreviewData.content)

        assertEquals(3, compose.onAllNodesWithTag(TestIds.TODAY_HISTORY_ROW).fetchSemanticsNodes().size)
        compose.onAllNodesWithTag(TestIds.TODAY_HISTORY_ROW)[0].performScrollTo().performClick()
        compose.onNodeWithTag(TestIds.TODAY_SEE_ALL).performScrollTo().performClick()

        assertEquals(listOf("workout:w3", "history"), taps)
        compose.onNodeWithText("Sat 14 Nov · 32 min").assertExists()
    }

    @Test
    fun given_nothingLogged_when_shown_then_emptyStateWithBrowsePrograms() {
        show(TodayPreviewData.empty)

        compose.onNodeWithText("No workouts yet").assertIsDisplayed()
        compose.onNodeWithText("Your sessions show up here. Start today’s plan or pick a program.").assertIsDisplayed()
        compose.onNodeWithTag(TestIds.TODAY_WEEK_SESSIONS).assertDoesNotExist()
        compose.onNodeWithTag(TestIds.MUSCLE_MAP_OPEN).assertDoesNotExist()
        compose.onNodeWithTag(TestIds.TODAY_CARD_START).assertExists() // today's plan can still be started
        compose.onNodeWithText("Browse programs").performScrollTo().performClick()

        assertEquals(listOf("programs"), taps)
    }

    @Test
    fun given_devBuild_when_refreshTapped_then_serverCardAsksAgain() {
        show(TodayPreviewData.content, showServerCard = true)
        compose.onNodeWithTag(TestIds.TODAY_REFRESH).performScrollTo().performClick()
        compose.onNodeWithTag(TestIds.TODAY_SERVER_VERSION).assertTextEquals("0.1.0+abc1234")
        assertEquals(listOf("refresh"), taps)
    }

    @Test
    fun given_prodBuild_when_shown_then_noServerCard() {
        show(TodayPreviewData.content, showServerCard = false)

        compose.onNodeWithTag(TestIds.TODAY_REFRESH).assertDoesNotExist()
        compose.onNodeWithTag(TestIds.TODAY_SERVER_STATUS).assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = "en-w900dp-h840dp")
    fun given_expandedWindow_when_shown_then_sameContentInTwoColumns() {
        show(TodayPreviewData.content, twoColumns = true)

        compose.onNodeWithTag(TestIds.TODAY_CARD_START).assertIsDisplayed()
        compose.onNodeWithTag(TestIds.TODAY_WEEK_SESSIONS).assertIsDisplayed()
        compose.onNodeWithTag(TestIds.MUSCLE_MAP_OPEN).assertIsDisplayed()
    }
}
