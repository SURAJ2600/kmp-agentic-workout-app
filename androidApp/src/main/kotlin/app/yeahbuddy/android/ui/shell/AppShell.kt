// The app's top level: 4 tabs in Material 3's NavigationSuiteScaffold, which picks the navigation for the
// window size by itself (bottom bar on phones, rail on unfolded foldables and tablets).
// The selected tab survives rotation and process death (rememberSaveable); Back from any other tab goes to Today.
// Item colours are M3's defaults: ybColorScheme sets secondaryContainer = surfaceRaised (the selected pill) and
// onSecondaryContainer = text, so the selected tab is neutral and orange stays reserved for Start/Complete.
// A guest who taps Companion stays on their tab and gets the save-progress sheet instead (companionLocked).
// M05: [activeWorkout] lays the open workout over everything — the full-screen session, or the mini bar placed
// above the tab bar on every tab.
package app.yeahbuddy.android.ui.shell

import android.content.res.Configuration
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteScaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.tooling.preview.PreviewScreenSizes
import app.yeahbuddy.android.ui.placeholder.PlaceholderScreen
import app.yeahbuddy.android.ui.theme.YeahBuddyTheme
import app.yeahbuddy.android.ui.today.TodayTab
import app.yeahbuddy.android.ui.workout.ActiveWorkoutRoute
import app.yeahbuddy.android.ui.workout.WorkoutsRoute

/**
 * [todayContent], [workoutsContent] and [profileContent] are parameters so tests can swap the real tabs (Koin +
 * network) for stand-ins; [todayContent] gets a callback that switches to Workouts (Today's "Browse programs").
 * While [companionLocked], tapping Companion calls [onLockedCompanionClick] and the selected tab doesn't change.
 */
@Composable
fun AppShell(
    modifier: Modifier = Modifier,
    companionLocked: Boolean = false,
    onLockedCompanionClick: () -> Unit = {},
    todayContent: @Composable (onBrowsePrograms: () -> Unit) -> Unit = { TodayTab(onBrowsePrograms = it) },
    workoutsContent: @Composable () -> Unit = { WorkoutsRoute() },
    profileContent: @Composable () -> Unit = { PlaceholderScreen(stringResource(AppTab.PROFILE.label)) },
    // M10: the companion (gate, setup, chat); RootRoute passes the real tab, tests keep the placeholder.
    companionContent: @Composable () -> Unit = { PlaceholderScreen(stringResource(AppTab.COMPANION.label)) },
    activeWorkout: @Composable (content: @Composable (miniBar: @Composable () -> Unit) -> Unit) -> Unit = {
        ActiveWorkoutRoute(content = it)
    },
) {
    var selected by rememberSaveable { mutableStateOf(AppTab.TODAY) }
    BackHandler(enabled = selected != AppTab.TODAY) { selected = AppTab.TODAY }

    activeWorkout { miniBar ->
        NavigationSuiteScaffold(
            // testTagsAsResourceId: lets Maestro/UiAutomator see testTag(...) values as resource ids.
            modifier = modifier.semantics { testTagsAsResourceId = true },
            navigationSuiteItems = {
                AppTab.entries.forEach { tab ->
                    val isSelected = tab == selected
                    item(
                        selected = isSelected,
                        onClick = {
                            if (tab == AppTab.COMPANION && companionLocked) onLockedCompanionClick() else selected = tab
                        },
                        icon = {
                            // The label below already names the tab, so the icon is decorative for TalkBack.
                            Icon(
                                painterResource(if (isSelected) tab.selectedIcon else tab.icon),
                                contentDescription = null,
                            )
                        },
                        label = { Text(stringResource(tab.label)) },
                        modifier = Modifier.testTag(tab.testTag),
                    )
                }
            },
        ) {
            Column {
                Box(Modifier.weight(1f)) {
                    when (selected) {
                        // Today's empty state "Browse programs" → Workouts, which opens on its Programs side.
                        AppTab.TODAY -> todayContent { selected = AppTab.WORKOUTS }

                        AppTab.WORKOUTS -> workoutsContent()

                        // programs + the exercise library

                        AppTab.PROFILE -> profileContent()

                        AppTab.COMPANION -> companionContent()
                    }
                }
                miniBar()
            }
        }
    }
}

@Preview(name = "Dark", uiMode = Configuration.UI_MODE_NIGHT_YES)
@PreviewScreenSizes
@Composable
private fun AppShellPreview() = YeahBuddyTheme {
    AppShell(todayContent = { PlaceholderScreen("Today") }, workoutsContent = {}, activeWorkout = { it {} })
}
