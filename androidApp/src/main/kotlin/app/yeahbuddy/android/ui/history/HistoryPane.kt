// History as a list-detail layout, like Workouts › Programs: one pane at a time on phones (a row pushes the workout,
// Back returns to the list), the list and the open workout side by side on expanded windows. The navigator saves the
// open workout, so folding/unfolding or rotating keeps it. A workout deleted here (or on another phone) closes its
// pane: the navigator goes back to the list.
package app.yeahbuddy.android.ui.history

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.adaptive.ExperimentalMaterial3AdaptiveApi
import androidx.compose.material3.adaptive.layout.AnimatedPane
import androidx.compose.material3.adaptive.layout.ListDetailPaneScaffoldRole
import androidx.compose.material3.adaptive.layout.PaneAdaptedValue
import androidx.compose.material3.adaptive.navigation.NavigableListDetailPaneScaffold
import androidx.compose.material3.adaptive.navigation.rememberListDetailPaneScaffoldNavigator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusTarget
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import app.yeahbuddy.android.R
import app.yeahbuddy.android.ui.theme.LocalSpacing
import kotlinx.coroutines.launch

/** [listContent] / [detailContent] are parameters so tests can swap the real screens (Koin) for stand-ins. */
@OptIn(ExperimentalMaterial3AdaptiveApi::class)
@Composable
fun HistoryPane(
    onBack: () -> Unit,
    onBrowsePrograms: () -> Unit,
    modifier: Modifier = Modifier,
    listContent: @Composable (selectedId: String?, onOpen: (String) -> Unit) -> Unit = { selectedId, onOpen ->
        HistoryListRoute(onBack, onOpen, onBrowsePrograms, selectedId = selectedId)
    },
    detailContent: @Composable (workoutId: String, onBack: (() -> Unit)?, onClose: () -> Unit) -> Unit =
        { id, back, closed -> HistoryDetailRoute(id, onBack = back, onClose = closed) },
) {
    val navigator = rememberListDetailPaneScaffoldNavigator<String>()
    val scope = rememberCoroutineScope()
    val value = navigator.scaffoldValue
    val twoPane = value[ListDetailPaneScaffoldRole.List] == PaneAdaptedValue.Expanded &&
        value[ListDetailPaneScaffoldRole.Detail] == PaneAdaptedValue.Expanded
    val openId = navigator.currentDestination?.contentKey
    val back: () -> Unit = { scope.launch { navigator.navigateBack() } }

    NavigableListDetailPaneScaffold(
        navigator = navigator,
        modifier = modifier,
        listPane = {
            AnimatedPane {
                Box(Modifier.fillMaxSize().focusTarget()) {
                    listContent(if (twoPane) openId else null) { id ->
                        scope.launch { navigator.navigateTo(ListDetailPaneScaffoldRole.Detail, id) }
                    }
                }
            }
        },
        detailPane = {
            AnimatedPane {
                Box(Modifier.fillMaxSize().focusTarget()) {
                    if (openId == null) PickAWorkout() else detailContent(openId, if (twoPane) null else back, back)
                }
            }
        },
    )
}

/** The empty detail pane on a wide window before a workout is picked. */
@Composable
private fun PickAWorkout() {
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Box(Modifier.padding(LocalSpacing.current.xl), contentAlignment = Alignment.Center) {
            Text(
                stringResource(R.string.history_pick_one),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
    }
}
