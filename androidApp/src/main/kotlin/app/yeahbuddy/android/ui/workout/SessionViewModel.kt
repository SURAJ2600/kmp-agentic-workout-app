// Android ViewModel over the ONE app-wide ActiveWorkoutStore (a Koin single, like an app-scoped @Singleton). Unlike
// other screens it doesn't own its store — the store outlives every screen so the mini bar, the session, the Start
// buttons and the rest alarm all see the same workout — so this class only forwards. Its `events` must be collected
// in exactly one place: ActiveWorkoutRoute (a Channel delivers each event to one collector).
package app.yeahbuddy.android.ui.workout

import androidx.lifecycle.ViewModel
import app.yeahbuddy.workout.ActiveWorkoutEvent
import app.yeahbuddy.workout.ActiveWorkoutState
import app.yeahbuddy.workout.ActiveWorkoutStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

@Suppress("TooManyFunctions") // one forward per control on the session screen
class SessionViewModel(private val store: ActiveWorkoutStore) : ViewModel() {
    val state: StateFlow<ActiveWorkoutState> = store.state
    val events: Flow<ActiveWorkoutEvent> = store.events

    fun startEmpty() = store.startEmpty()

    fun startProgram(programId: String) = store.startProgram(programId)

    fun addExercise(exerciseId: String) = store.addExercise(exerciseId)

    fun onDiscardAndStartNew() = store.onDiscardAndStartNew()

    fun onSelectExercise(workoutExerciseId: String) = store.onSelectExercise(workoutExerciseId)

    fun onSwapExercise(workoutExerciseId: String, newExerciseId: String) =
        store.onSwapExercise(workoutExerciseId, newExerciseId)

    fun onCompleteSet() = store.onCompleteSet()

    fun onToggleSet(setId: String) = store.onToggleSet(setId)

    fun onWeightStep(setId: String, steps: Int) = store.onWeightStep(setId, steps)

    fun onRepsStep(setId: String, steps: Int) = store.onRepsStep(setId, steps)

    fun onDurationStep(setId: String, steps: Int) = store.onDurationStep(setId, steps)

    fun onWeightEntered(setId: String, text: String) = store.onWeightEntered(setId, text)

    fun onRepsEntered(setId: String, text: String) = store.onRepsEntered(setId, text)

    fun onAddSet(workoutExerciseId: String) = store.onAddSet(workoutExerciseId)

    fun onRemoveSet(setId: String) = store.onRemoveSet(setId)

    fun onSkipRest() = store.onSkipRest()

    fun onRestPlus() = store.onRestPlus()

    fun onRestMinus() = store.onRestMinus()

    fun onFinishClicked() = store.onFinishClicked()

    fun onFinishConfirmed() = store.onFinishConfirmed()

    fun onDiscard() = store.onDiscard()

    /** The session screen's callbacks, built once per ViewModel (method references are stable for Compose). */
    val actions = SessionActions(
        onCompleteSet = ::onCompleteSet,
        onToggleSet = ::onToggleSet,
        onWeightStep = ::onWeightStep,
        onRepsStep = ::onRepsStep,
        onDurationStep = ::onDurationStep,
        onWeightEntered = ::onWeightEntered,
        onRepsEntered = ::onRepsEntered,
        onAddSet = ::onAddSet,
        onRemoveSet = ::onRemoveSet,
        onSelectExercise = ::onSelectExercise,
        onSwapExercise = ::onSwapExercise,
        onAddExercise = ::addExercise,
        onSkipRest = ::onSkipRest,
        onRestPlus = ::onRestPlus,
        onRestMinus = ::onRestMinus,
        onFinish = ::onFinishClicked,
    )
}

/** Everything the session screen and the mini bar can ask for (one object instead of 16 parameters). */
data class SessionActions(
    val onCompleteSet: () -> Unit,
    val onToggleSet: (setId: String) -> Unit,
    val onWeightStep: (setId: String, steps: Int) -> Unit,
    val onRepsStep: (setId: String, steps: Int) -> Unit,
    val onDurationStep: (setId: String, steps: Int) -> Unit,
    val onWeightEntered: (setId: String, text: String) -> Unit,
    val onRepsEntered: (setId: String, text: String) -> Unit,
    val onAddSet: (workoutExerciseId: String) -> Unit,
    val onRemoveSet: (setId: String) -> Unit,
    val onSelectExercise: (workoutExerciseId: String) -> Unit,
    val onSwapExercise: (workoutExerciseId: String, newExerciseId: String) -> Unit,
    val onAddExercise: (exerciseId: String) -> Unit,
    val onSkipRest: () -> Unit,
    /** ±15 s on the rest panel (step 5c). */
    val onRestPlus: () -> Unit,
    val onRestMinus: () -> Unit,
    val onFinish: () -> Unit,
) {
    companion object {
        /** Previews and tests that don't care about a callback. */
        val None = SessionActions(
            onCompleteSet = {},
            onToggleSet = {},
            onWeightStep = { _, _ -> },
            onRepsStep = { _, _ -> },
            onDurationStep = { _, _ -> },
            onWeightEntered = { _, _ -> },
            onRepsEntered = { _, _ -> },
            onAddSet = {},
            onRemoveSet = {},
            onSelectExercise = {},
            onSwapExercise = { _, _ -> },
            onAddExercise = {},
            onSkipRest = {},
            onRestPlus = {},
            onRestMinus = {},
            onFinish = {},
        )
    }
}
