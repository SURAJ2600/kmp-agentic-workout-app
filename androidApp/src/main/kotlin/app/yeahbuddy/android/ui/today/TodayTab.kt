// The Today tab's content: the dashboard, or one screen opened from it — History (See all; list-detail on expanded
// windows), one workout (a History row on Today) or the muscle map (the balance block). Like the other tabs it keeps
// this in a saved value instead of a navigation library: the page survives rotation and process death, and Back from
// any page returns to the dashboard (AppShell's own Back handler only runs on the dashboard).
package app.yeahbuddy.android.ui.today

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import app.yeahbuddy.android.ui.history.HistoryDetailRoute
import app.yeahbuddy.android.ui.history.HistoryPane
import app.yeahbuddy.android.ui.history.MuscleMapRoute

/** The pages are slots so tests can check the navigation without Koin. */
@Composable
fun TodayTab(
    onBrowsePrograms: () -> Unit,
    modifier: Modifier = Modifier,
    dashboard: @Composable (TodayLinks) -> Unit = { links ->
        TodayRoute(onBrowsePrograms, links.onOpenHistory, links.onOpenWorkout, links.onOpenMuscleMap)
    },
    history: @Composable (onBack: () -> Unit) -> Unit = { HistoryPane(it, onBrowsePrograms) },
    workout: @Composable (workoutId: String, onBack: () -> Unit) -> Unit = { id, back ->
        HistoryDetailRoute(id, onBack = back, onClose = back)
    },
    muscleMap: @Composable (onBack: () -> Unit) -> Unit = { MuscleMapRoute(onBack = it) },
) {
    var page by rememberSaveable { mutableStateOf(PAGE_HOME) }
    val home = { page = PAGE_HOME }
    BackHandler(enabled = page != PAGE_HOME, onBack = home)
    Box(modifier.fillMaxSize()) {
        when {
            page == PAGE_HISTORY -> history(home)

            page == PAGE_MUSCLE_MAP -> muscleMap(home)

            page.startsWith(PAGE_WORKOUT) -> workout(page.removePrefix(PAGE_WORKOUT), home)

            else -> dashboard(
                TodayLinks(
                    onOpenHistory = { page = PAGE_HISTORY },
                    onOpenWorkout = { page = PAGE_WORKOUT + it },
                    onOpenMuscleMap = { page = PAGE_MUSCLE_MAP },
                ),
            )
        }
    }
}

// The saved page: a plain string, so rememberSaveable can put it in the Bundle as is.
private const val PAGE_HOME = "home"
private const val PAGE_HISTORY = "history"
private const val PAGE_MUSCLE_MAP = "muscle_map"
private const val PAGE_WORKOUT = "workout:"
