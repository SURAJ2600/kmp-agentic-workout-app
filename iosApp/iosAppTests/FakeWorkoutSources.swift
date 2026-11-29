// Hand-written fakes of the Kotlin workout and program Stores (fakes over mocks): tests push states and events and
// check the intents that reach the Store.
import Shared
@testable import YeahBuddy

/// Kotlin classes aren't Sendable; every use here is on the main actor, so the box is safe.
private struct Sent<Value>: @unchecked Sendable { let value: Value }

@MainActor
final class FakeActiveWorkoutSource: ActiveWorkoutSource {
    private(set) var currentState: ActiveWorkoutState
    private(set) var calls: [String] = []
    private let states: AsyncStream<Sent<ActiveWorkoutState>>
    private let stateContinuation: AsyncStream<Sent<ActiveWorkoutState>>.Continuation
    private let events: AsyncStream<Sent<ActiveWorkoutEvent>>
    private let eventContinuation: AsyncStream<Sent<ActiveWorkoutEvent>>.Continuation

    init(_ state: ActiveWorkoutState = ActiveWorkoutStateNone.shared) {
        currentState = state
        (states, stateContinuation) = AsyncStream.makeStream(of: Sent<ActiveWorkoutState>.self)
        (events, eventContinuation) = AsyncStream.makeStream(of: Sent<ActiveWorkoutEvent>.self)
    }

    func emit(_ state: ActiveWorkoutState) {
        currentState = state
        stateContinuation.yield(Sent(value: state))
    }

    func send(_ event: ActiveWorkoutEvent) {
        eventContinuation.yield(Sent(value: event))
    }

    func observeStates(_ onState: (ActiveWorkoutState) -> Void) async {
        for await sent in states {
            onState(sent.value)
        }
    }

    func observeEvents(_ onEvent: (ActiveWorkoutEvent) -> Void) async {
        for await sent in events {
            onEvent(sent.value)
        }
    }

    func startEmpty() {
        calls.append("startEmpty")
    }

    func startProgram(_ programId: String) {
        calls.append("startProgram:\(programId)")
    }

    func addExercise(_ exerciseId: String) {
        calls.append("addExercise:\(exerciseId)")
    }

    func discardAndStartNew() {
        calls.append("discardAndStartNew")
    }

    func selectExercise(_ workoutExerciseId: String) {
        calls.append("select:\(workoutExerciseId)")
    }

    func swapExercise(_ workoutExerciseId: String, to exerciseId: String) {
        calls.append("swap:\(workoutExerciseId)->\(exerciseId)")
    }

    func completeSet() {
        calls.append("completeSet")
    }

    func toggleSet(_ setId: String) {
        calls.append("toggle:\(setId)")
    }

    func stepWeight(_ setId: String, by steps: Int) {
        calls.append("weight:\(setId):\(steps)")
    }

    func stepReps(_ setId: String, by steps: Int) {
        calls.append("reps:\(setId):\(steps)")
    }

    func stepDuration(_ setId: String, by steps: Int) {
        calls.append("duration:\(setId):\(steps)")
    }

    func enterWeight(_ setId: String, text: String) {
        calls.append("enterWeight:\(setId):\(text)")
    }

    func enterReps(_ setId: String, text: String) {
        calls.append("enterReps:\(setId):\(text)")
    }

    func addSet(_ workoutExerciseId: String) {
        calls.append("addSet:\(workoutExerciseId)")
    }

    func removeSet(_ setId: String) {
        calls.append("removeSet:\(setId)")
    }

    func restPlus() {
        calls.append("restPlus")
    }

    func restMinus() {
        calls.append("restMinus")
    }

    func skipRest() {
        calls.append("skipRest")
    }

    func finishClicked() {
        calls.append("finishClicked")
    }

    func finishConfirmed() {
        calls.append("finishConfirmed")
    }

    func discard() {
        calls.append("discard")
    }
}

@MainActor
final class FakeProgramListSource: ProgramListSource {
    private(set) var currentState: ProgramListState
    private(set) var closeCount = 0
    private let stream: AsyncStream<Sent<ProgramListState>>
    private let continuation: AsyncStream<Sent<ProgramListState>>.Continuation

    init(_ state: ProgramListState = ProgramListStateLoading.shared) {
        currentState = state
        (stream, continuation) = AsyncStream.makeStream(of: Sent<ProgramListState>.self)
    }

    func emit(_ state: ProgramListState) {
        currentState = state
        continuation.yield(Sent(value: state))
    }

    func observeStates(_ onState: (ProgramListState) -> Void) async {
        for await sent in stream {
            onState(sent.value)
        }
    }

    func close() {
        closeCount += 1
    }
}

@MainActor
final class FakeProgramDetailSource: ProgramDetailSource {
    private(set) var currentState: ProgramDetailState = ProgramDetailStateLoading.shared
    private(set) var shown: [String] = []
    private(set) var closeCount = 0
    private let stream: AsyncStream<Sent<ProgramDetailState>>
    private let continuation: AsyncStream<Sent<ProgramDetailState>>.Continuation

    init() {
        (stream, continuation) = AsyncStream.makeStream(of: Sent<ProgramDetailState>.self)
    }

    func emit(_ state: ProgramDetailState) {
        currentState = state
        continuation.yield(Sent(value: state))
    }

    func observeStates(_ onState: (ProgramDetailState) -> Void) async {
        for await sent in stream {
            onState(sent.value)
        }
    }

    func showProgram(_ programId: String) {
        shown.append(programId)
    }

    func close() {
        closeCount += 1
    }
}

@MainActor
final class FakeWorkoutSummarySource: WorkoutSummarySource {
    private(set) var currentState: WorkoutSummaryState = WorkoutSummaryStateLoading.shared
    private(set) var shown: [String] = []
    private(set) var closeCount = 0
    private let stream: AsyncStream<Sent<WorkoutSummaryState>>
    private let continuation: AsyncStream<Sent<WorkoutSummaryState>>.Continuation

    init() {
        (stream, continuation) = AsyncStream.makeStream(of: Sent<WorkoutSummaryState>.self)
    }

    func emit(_ state: WorkoutSummaryState) {
        currentState = state
        continuation.yield(Sent(value: state))
    }

    func observeStates(_ onState: (WorkoutSummaryState) -> Void) async {
        for await sent in stream {
            onState(sent.value)
        }
    }

    func showWorkout(_ workoutId: String) {
        shown.append(workoutId)
    }

    func close() {
        closeCount += 1
    }
}
