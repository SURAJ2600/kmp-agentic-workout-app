// The Workouts tab for M03: the exercise library as a list-detail layout (s-ad-exercises). Material 3's
// ListDetailPaneScaffold decides from the window size: one pane at a time on phones (tapping a card pushes the
// detail, Back returns), list + detail side by side on expanded windows (unfolded foldables, tablets).
// The navigator saves the open exercise, so folding/unfolding or rotating keeps it.
package app.yeahbuddy.android.ui.exercises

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

/** [listContent] / [detailContent] are parameters so tests can swap the real routes (Koin) for stand-ins. */
@OptIn(ExperimentalMaterial3AdaptiveApi::class)
@Composable
fun ExercisesPane(
    modifier: Modifier = Modifier,
    listContent: @Composable (selectedId: String?, onOpen: (String) -> Unit) -> Unit = { selectedId, onOpen ->
        ExerciseListRoute(onOpenExercise = onOpen, selectedId = selectedId)
    },
    detailContent: @Composable (exerciseId: String, onBack: (() -> Unit)?) -> Unit = { id, onBack ->
        ExerciseDetailRoute(exerciseId = id, onBack = onBack)
    },
) {
    val navigator = rememberListDetailPaneScaffoldNavigator<String>()
    val scope = rememberCoroutineScope()
    val value = navigator.scaffoldValue
    val twoPane = value[ListDetailPaneScaffoldRole.List] == PaneAdaptedValue.Expanded &&
        value[ListDetailPaneScaffoldRole.Detail] == PaneAdaptedValue.Expanded
    val openId = navigator.currentDestination?.contentKey

    NavigableListDetailPaneScaffold(
        navigator = navigator,
        modifier = modifier,
        listPane = {
            AnimatedPane {
                PaneFocus {
                    listContent(if (twoPane) openId else null) { id ->
                        scope.launch { navigator.navigateTo(ListDetailPaneScaffoldRole.Detail, id) }
                    }
                }
            }
        },
        detailPane = {
            AnimatedPane {
                PaneFocus {
                    if (openId == null) {
                        PickOne()
                    } else {
                        detailContent(openId, if (twoPane) null else ({ scope.launch { navigator.navigateBack() } }))
                    }
                }
            }
        },
    )
}

/**
 * Takes the focus the scaffold moves into a pane it shows, so it doesn't land on the first focusable child (the
 * search field would open the keyboard over the grid). A focus target only: no semantics, so it is not a TalkBack
 * stop. The next D-pad/Tab press moves into the pane's content.
 */
@Composable
private fun PaneFocus(content: @Composable () -> Unit) {
    Box(Modifier.fillMaxSize().focusTarget()) { content() }
}

/** The empty detail pane on a wide window before a card is picked. */
@Composable
private fun PickOne(modifier: Modifier = Modifier) {
    Surface(modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Box(Modifier.padding(LocalSpacing.current.xl), contentAlignment = Alignment.Center) {
            Text(
                stringResource(R.string.exercises_pick_one),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
    }
}
