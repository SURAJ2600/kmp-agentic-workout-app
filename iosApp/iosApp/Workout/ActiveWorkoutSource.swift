// The seam between ActiveWorkoutModel and the shared Kotlin ActiveWorkoutStore: the protocol the model talks to, and
// the Store's conformance (Swift names → the Store's on… intents). Tests swap in FakeActiveWorkoutSource, like
// passing a fake repository to an Android ViewModel.
import Shared

/// What ActiveWorkoutModel needs from the Store. The Kotlin ActiveWorkoutStore conforms below; tests use a fake.
@MainActor
protocol ActiveWorkoutSource: AnyObject {
    var currentState: ActiveWorkoutState { get }
    func observeStates(_ onState: (ActiveWorkoutState) -> Void) async
    func observeEvents(_ onEvent: (ActiveWorkoutEvent) -> Void) async

    func startEmpty()
    func startProgram(_ programId: String)
    func addExercise(_ exerciseId: String)
    func discardAndStartNew()
    func selectExercise(_ workoutExerciseId: String)
    func swapExercise(_ workoutExerciseId: String, to exerciseId: String)
    func completeSet()
    func toggleSet(_ setId: String)
    func stepWeight(_ setId: String, by steps: Int)
    func stepReps(_ setId: String, by steps: Int)
    func stepDuration(_ setId: String, by steps: Int)
    func enterWeight(_ setId: String, text: String)
    func enterReps(_ setId: String, text: String)
    func addSet(_ workoutExerciseId: String)
    func removeSet(_ setId: String)
    func restPlus()
    func restMinus()
    func skipRest()
    func finishClicked()
    func finishConfirmed()
    func discard()
}

extension ActiveWorkoutStore: ActiveWorkoutSource {
    var currentState: ActiveWorkoutState {
        state.value
    }

    func observeStates(_ onState: (ActiveWorkoutState) -> Void) async {
        for await newState in state {
            onState(newState)
        }
    }

    func observeEvents(_ onEvent: (ActiveWorkoutEvent) -> Void) async {
        for await event in events {
            onEvent(event)
        }
    }

    func startProgram(_ programId: String) {
        startProgram(programId: programId)
    }

    func addExercise(_ exerciseId: String) {
        addExercise(exerciseId: exerciseId)
    }

    func discardAndStartNew() {
        onDiscardAndStartNew()
    }

    func selectExercise(_ workoutExerciseId: String) {
        onSelectExercise(workoutExerciseId: workoutExerciseId)
    }

    func swapExercise(_ workoutExerciseId: String, to exerciseId: String) {
        onSwapExercise(workoutExerciseId: workoutExerciseId, newExerciseId: exerciseId)
    }

    func completeSet() {
        onCompleteSet()
    }

    func toggleSet(_ setId: String) {
        onToggleSet(setId: setId)
    }

    func stepWeight(_ setId: String, by steps: Int) {
        onWeightStep(setId: setId, steps: Int32(steps))
    }

    func stepReps(_ setId: String, by steps: Int) {
        onRepsStep(setId: setId, steps: Int32(steps))
    }

    func stepDuration(_ setId: String, by steps: Int) {
        onDurationStep(setId: setId, steps: Int32(steps))
    }

    func enterWeight(_ setId: String, text: String) {
        onWeightEntered(setId: setId, text: text)
    }

    func enterReps(_ setId: String, text: String) {
        onRepsEntered(setId: setId, text: text)
    }

    func addSet(_ workoutExerciseId: String) {
        onAddSet(workoutExerciseId: workoutExerciseId)
    }

    func removeSet(_ setId: String) {
        onRemoveSet(setId: setId)
    }

    func restPlus() {
        onRestPlus()
    }

    func restMinus() {
        onRestMinus()
    }

    func skipRest() {
        onSkipRest()
    }

    func finishClicked() {
        onFinishClicked()
    }

    func finishConfirmed() {
        onFinishConfirmed()
    }

    func discard() {
        onDiscard()
    }
}
