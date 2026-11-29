// The Workouts tab (s-programs, and the Exercises frame of s-rest-timer): "Workouts" with a + (start an empty
// workout), the Programs | Exercises switch, then that side's list-detail pane. Each side keeps its own state
// (scroll, open program/exercise) while the other is shown, through a SaveableStateHolder (like keeping two
// fragments in a FragmentManager instead of recreating them).
package app.yeahbuddy.android.ui.workout

import android.content.res.Configuration
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusTarget
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import app.yeahbuddy.android.R
import app.yeahbuddy.android.ui.components.YbSegment
import app.yeahbuddy.android.ui.components.YbSegmented
import app.yeahbuddy.android.ui.exercises.ExerciseListRoute
import app.yeahbuddy.android.ui.exercises.ExercisesPane
import app.yeahbuddy.android.ui.theme.LocalSpacing
import app.yeahbuddy.android.ui.theme.Sizes
import app.yeahbuddy.android.ui.theme.YeahBuddyTheme
import app.yeahbuddy.testing.TestIds
import kotlinx.coroutines.launch
import org.koin.compose.viewmodel.koinViewModel

@Composable
fun WorkoutsRoute(modifier: Modifier = Modifier, session: SessionViewModel = koinViewModel()) {
    WorkoutsTab(onStartEmpty = session::startEmpty, onStartProgram = session::startProgram, modifier = modifier)
}

/** [programsContent] / [exercisesContent] are parameters so tests can swap the real panes (Koin) for stand-ins. */
@Composable
fun WorkoutsTab(
    onStartEmpty: () -> Unit,
    onStartProgram: (String) -> Unit,
    modifier: Modifier = Modifier,
    programsContent: @Composable (header: @Composable () -> Unit) -> Unit = { header ->
        ProgramsPane(header = header, onStartProgram = onStartProgram)
    },
    exercisesContent: @Composable (header: @Composable () -> Unit) -> Unit = { header ->
        ExercisesPane(listContent = { selectedId, onOpen ->
            ExerciseListRoute(onOpenExercise = onOpen, selectedId = selectedId, header = header)
        })
    },
) {
    var side by rememberSaveable { mutableStateOf(WorkoutsSide.PROGRAMS) }
    val sides = rememberSaveableStateHolder()
    val header: @Composable () -> Unit = { WorkoutsHeader(side, onSide = { side = it }, onStartEmpty = onStartEmpty) }
    Box(modifier.fillMaxSize()) {
        sides.SaveableStateProvider(side.name) {
            when (side) {
                WorkoutsSide.PROGRAMS -> programsContent(header)
                WorkoutsSide.EXERCISES -> exercisesContent(header)
            }
        }
    }
}

@Composable
internal fun WorkoutsHeader(side: WorkoutsSide, onSide: (WorkoutsSide) -> Unit, onStartEmpty: () -> Unit) {
    val spacing = LocalSpacing.current
    Column(verticalArrangement = Arrangement.spacedBy(spacing.md)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                stringResource(R.string.workouts_title),
                style = MaterialTheme.typography.headlineLarge,
                modifier = Modifier.weight(1f).semantics { heading() },
            )
            IconButton(onClick = onStartEmpty, modifier = Modifier.size(Sizes.touchMin).testTag(TestIds.WORKOUTS_ADD)) {
                Icon(
                    painterResource(R.drawable.ic_add),
                    contentDescription = stringResource(R.string.workouts_start_empty),
                )
            }
        }
        YbSegmented(
            segments = listOf(
                YbSegment(WorkoutsSide.PROGRAMS, stringResource(R.string.workouts_programs), TestIds.WORKOUTS_PROGRAMS),
                YbSegment(
                    WorkoutsSide.EXERCISES,
                    stringResource(R.string.workouts_exercises),
                    TestIds.WORKOUTS_EXERCISES,
                ),
            ),
            selected = side,
            onSelect = onSide,
        )
    }
}

/**
 * Programs as a list-detail layout, like the Exercises side: one pane at a time on phones (a card pushes the detail,
 * Back returns), list + detail side by side on expanded windows.
 */
@OptIn(ExperimentalMaterial3AdaptiveApi::class)
@Composable
fun ProgramsPane(
    header: @Composable () -> Unit,
    onStartProgram: (String) -> Unit,
    modifier: Modifier = Modifier,
    listContent: @Composable (selectedId: String?, onOpen: (String) -> Unit) -> Unit = { selectedId, onOpen ->
        ProgramListRoute(header = header, onOpenProgram = onOpen, selectedId = selectedId)
    },
    detailContent: @Composable (programId: String, onBack: (() -> Unit)?) -> Unit = { id, onBack ->
        ProgramDetailRoute(programId = id, onBack = onBack, onStart = onStartProgram)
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
                    if (openId == null) {
                        PickAProgram()
                    } else {
                        detailContent(openId, if (twoPane) null else ({ scope.launch { navigator.navigateBack() } }))
                    }
                }
            }
        },
    )
}

/** The empty detail pane on a wide window before a program is picked. */
@Composable
private fun PickAProgram() {
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Box(Modifier.padding(LocalSpacing.current.xl), contentAlignment = Alignment.Center) {
            Text(
                stringResource(R.string.programs_pick_one),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
    }
}

/** The two sides of the tab (its switch). */
enum class WorkoutsSide { PROGRAMS, EXERCISES }

@Preview(name = "Header", uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun WorkoutsHeaderPreview() = YeahBuddyTheme {
    Surface { Box(Modifier.padding(LocalSpacing.current.xl)) { WorkoutsHeader(WorkoutsSide.PROGRAMS, {}, {}) } }
}
