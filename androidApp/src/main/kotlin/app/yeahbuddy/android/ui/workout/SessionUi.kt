// UI-only state shared by every session layout (compact, two-pane, tabletop): which sheet, keypad or confirm is
// open and whether the rest sheet was pushed aside — plus the dialogs and sheet that state opens. Kept apart from
// the store's state on purpose: it is about this screen only, and it survives rotation and folding (saveable).
package app.yeahbuddy.android.ui.workout

import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import app.yeahbuddy.workout.ActiveSession
import app.yeahbuddy.workout.CurrentExercise

/**
 * UI-only state of an open session (which sheet, keypad or confirm is open; whether the rest sheet was pushed
 * aside). Saveable, so rotating or folding the phone keeps it; the workout itself lives in the store.
 */
@Stable
internal class SessionUi(
    sheet: MutableState<AddSwapMode?>,
    editWeightOf: MutableState<String?>,
    editRepsOf: MutableState<String?>,
    removeSetId: MutableState<String?>,
    restHiddenFor: MutableState<String?>,
) {
    var sheet by sheet
    var editWeightOf by editWeightOf
    var editRepsOf by editRepsOf
    var removeSetId by removeSetId

    /** The set whose rest sheet was tapped away; a new rest (another set) shows the sheet again. */
    var restHiddenFor by restHiddenFor

    fun rowActions(actions: SessionActions) = SetRowActions(
        onToggle = { actions.onToggleSet(it.setId) },
        onEditWeight = { editWeightOf = it.setId },
        onEditReps = { editRepsOf = it.setId },
        onRemove = { removeSetId = it.setId },
    )
}

@Composable
internal fun rememberSessionUi() = SessionUi(
    rememberSaveable { mutableStateOf(null) },
    rememberSaveable { mutableStateOf(null) },
    rememberSaveable { mutableStateOf(null) },
    rememberSaveable { mutableStateOf(null) },
    rememberSaveable { mutableStateOf(null) },
)

/** The keypads, "Remove set?" and the Add / Swap sheet — the same for every layout. */
@Composable
internal fun SessionOverlays(
    session: ActiveSession,
    actions: SessionActions,
    ui: SessionUi,
    addSwapSheet: @Composable (mode: AddSwapMode, current: CurrentExercise?, onDismiss: () -> Unit) -> Unit,
) {
    val current = session.current
    current?.let {
        SetDialogs(
            current = it,
            unit = session.unitSymbol,
            actions = actions,
            editWeightOf = ui.editWeightOf,
            editRepsOf = ui.editRepsOf,
            removeSetId = ui.removeSetId,
            onClose = {
                ui.editWeightOf = null
                ui.editRepsOf = null
                ui.removeSetId = null
            },
        )
    }
    ui.sheet?.let { mode -> addSwapSheet(mode, current) { ui.sheet = null } }
}
