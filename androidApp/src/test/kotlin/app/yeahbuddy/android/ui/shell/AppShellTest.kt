// The 4-tab shell, run on the JVM with Robolectric (no emulator). Today's real content needs Koin and the
// network, so the tests pass a stand-in for it; the open-workout layer (M05) gets a stand-in too (NoWorkout).
// Back → Today is checked on a device/emulator (and by the step 12 Maestro flow): under Robolectric, BackHandler
// (NavigationEvent-based since activity-compose 1.12) never receives the simulated Back.
package app.yeahbuddy.android.ui.shell

import androidx.activity.ComponentActivity
import androidx.compose.foundation.clickable
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import app.yeahbuddy.android.ui.theme.YeahBuddyTheme
import app.yeahbuddy.android.ui.workout.ActiveWorkoutHost
import app.yeahbuddy.android.ui.workout.SessionActions
import app.yeahbuddy.android.ui.workout.WorkoutPreviewData
import app.yeahbuddy.testing.TestIds
import app.yeahbuddy.workout.ActiveWorkoutState
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.Test
import kotlin.test.assertEquals

@RunWith(RobolectricTestRunner::class)
class AppShellTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val shell: @Composable () -> Unit = {
        YeahBuddyTheme {
            AppShell(todayContent = { Text("today", Modifier.testTag(FAKE_TODAY)) }, activeWorkout = NoWorkout)
        }
    }

    @Test
    fun given_launch_when_shown_then_fourTabsAndTodaySelected() {
        compose.setContent(shell)

        listOf(TestIds.TAB_TODAY, TestIds.TAB_WORKOUTS, TestIds.TAB_COMPANION, TestIds.TAB_PROFILE)
            .forEach { compose.onNodeWithTag(it).assertIsDisplayed() }
        compose.onNodeWithTag(TestIds.TAB_TODAY).assertIsSelected()
        compose.onNodeWithTag(FAKE_TODAY).assertIsDisplayed()
    }

    @Test
    fun given_today_when_profileTapped_then_profilePlaceholderShown() {
        compose.setContent(shell)

        compose.onNodeWithTag(TestIds.TAB_PROFILE).performClick()

        compose.onNodeWithTag(TestIds.TAB_PROFILE).assertIsSelected()
        compose.onNode(hasText("Profile") and isHeading()).assertIsDisplayed()
        compose.onNodeWithTag(FAKE_TODAY).assertDoesNotExist()
    }

    @Test
    fun given_profile_when_activityRecreated_then_profileStillSelected() {
        val restoration = StateRestorationTester(compose)
        restoration.setContent(shell)
        compose.onNodeWithTag(TestIds.TAB_PROFILE).performClick()

        restoration.emulateSavedInstanceStateRestore()

        compose.onNodeWithTag(TestIds.TAB_PROFILE).assertIsSelected()
    }

    @Test
    fun given_guest_when_companionTapped_then_saveProgressAskedAndTabUnchanged() {
        var asked = 0
        compose.setContent {
            YeahBuddyTheme {
                AppShell(companionLocked = true, onLockedCompanionClick = {
                    asked++
                }, todayContent = { Text("today", Modifier.testTag(FAKE_TODAY)) }, activeWorkout = NoWorkout)
            }
        }

        compose.onNodeWithTag(TestIds.TAB_COMPANION).performClick()

        assertEquals(1, asked)
        compose.onNodeWithTag(TestIds.TAB_TODAY).assertIsSelected()
        compose.onNodeWithTag(FAKE_TODAY).assertIsDisplayed()
    }

    @Test
    fun given_account_when_companionTapped_then_companionOpens() {
        var asked = 0
        compose.setContent {
            YeahBuddyTheme {
                AppShell(
                    companionLocked = false,
                    onLockedCompanionClick = { asked++ },
                    todayContent = {},
                    activeWorkout = NoWorkout,
                )
            }
        }

        compose.onNodeWithTag(TestIds.TAB_COMPANION).performClick()

        assertEquals(0, asked)
        compose.onNodeWithTag(TestIds.TAB_COMPANION).assertIsSelected()
    }

    @Test
    fun given_profileContent_when_profileTapped_then_itIsShown() {
        compose.setContent {
            YeahBuddyTheme {
                AppShell(
                    todayContent = {},
                    profileContent = { Text("profile", Modifier.testTag(FAKE_PROFILE)) },
                    activeWorkout = NoWorkout,
                )
            }
        }

        compose.onNodeWithTag(TestIds.TAB_PROFILE).performClick()

        compose.onNodeWithTag(FAKE_PROFILE).assertIsDisplayed()
    }

    @Test
    fun given_today_when_workoutsTapped_then_exerciseLibraryShown() {
        compose.setContent {
            YeahBuddyTheme {
                AppShell(
                    todayContent = {},
                    workoutsContent = { Text("workouts", Modifier.testTag(FAKE_WORKOUTS)) },
                    activeWorkout = NoWorkout,
                )
            }
        }

        compose.onNodeWithTag(TestIds.TAB_WORKOUTS).performClick()

        compose.onNodeWithTag(TestIds.TAB_WORKOUTS).assertIsSelected()
        compose.onNodeWithTag(FAKE_WORKOUTS).assertIsDisplayed()
    }

    @Test
    fun given_todayEmptyState_when_browseProgramsTapped_then_workoutsTabOpens() {
        compose.setContent {
            YeahBuddyTheme {
                AppShell(
                    todayContent = { onBrowsePrograms ->
                        Text("browse", Modifier.testTag(FAKE_TODAY).clickable(onClick = onBrowsePrograms))
                    },
                    workoutsContent = { Text("workouts", Modifier.testTag(FAKE_WORKOUTS)) },
                    activeWorkout = NoWorkout,
                )
            }
        }

        compose.onNodeWithTag(FAKE_TODAY).performClick()

        compose.onNodeWithTag(TestIds.TAB_WORKOUTS).assertIsSelected()
        compose.onNodeWithTag(FAKE_WORKOUTS).assertIsDisplayed()
    }

    @Test
    fun given_openWorkoutCollapsed_when_eachTabShown_then_miniBarAboveTheTabs() {
        compose.setContent {
            YeahBuddyTheme {
                AppShell(
                    todayContent = {},
                    workoutsContent = {},
                    activeWorkout = { content ->
                        ActiveWorkoutHost(
                            state = ActiveWorkoutState.Active(WorkoutPreviewData.session),
                            expanded = false,
                            actions = SessionActions.None,
                            onExpand = {},
                            onCollapse = {},
                            content = content,
                        )
                    },
                )
            }
        }

        listOf(TestIds.TAB_TODAY, TestIds.TAB_WORKOUTS, TestIds.TAB_COMPANION, TestIds.TAB_PROFILE).forEach { tab ->
            compose.onNodeWithTag(tab).performClick()
            compose.onNodeWithTag(TestIds.MINI_BAR).assertIsDisplayed()
            compose.onNodeWithText("Pull day 24:18").assertIsDisplayed()
        }
        compose.onNodeWithTag(TestIds.SESSION_SCREEN).assertDoesNotExist()
    }

    private companion object {
        /** No workout layer: the tabs only (the real one needs Koin). */
        val NoWorkout: @Composable (@Composable (@Composable () -> Unit) -> Unit) -> Unit = { content -> content {} }
        const val FAKE_WORKOUTS = "fake_workouts"
        const val FAKE_PROFILE = "fake_profile"
        const val FAKE_TODAY = "fake_today"
    }
}
