// Hand-written fakes of the Kotlin exercise Stores (fakes over mocks): tests push states and check the calls.
import Shared
@testable import YeahBuddy

@MainActor
final class FakeExerciseListSource: ExerciseListSource {
    var currentState: ExerciseListState
    private(set) var calls: [String] = []
    private(set) var closeCount = 0
    /// What startRefresh() sets `refreshing` to (a running refresh stays true until the test ends it).
    var refreshRuns = false
    private let stream: AsyncStream<Sent>
    private let continuation: AsyncStream<Sent>.Continuation

    /// Kotlin classes aren't Sendable; every use here is on the main actor, so the box is safe.
    private struct Sent: @unchecked Sendable { let state: ExerciseListState }

    init(_ state: ExerciseListState = .make()) {
        currentState = state
        (stream, continuation) = AsyncStream.makeStream(of: Sent.self)
    }

    func emit(_ state: ExerciseListState) {
        currentState = state
        continuation.yield(Sent(state: state))
    }

    func observeStates(_ onState: (ExerciseListState) -> Void) async {
        for await sent in stream {
            onState(sent.state)
        }
    }

    func setQuery(_ text: String) {
        calls.append("query:\(text)")
    }

    func selectBodyPart(_ value: String?) {
        calls.append("body:\(value ?? "nil")")
    }

    func selectEquipment(_ value: String?) {
        calls.append("equipment:\(value ?? "nil")")
    }

    func selectLevel(_ value: String?) {
        calls.append("level:\(value ?? "nil")")
    }

    func selectCategory(_ value: String?) {
        calls.append("category:\(value ?? "nil")")
    }

    func clearFilters() {
        calls.append("clear")
    }

    func startRefresh() {
        calls.append("refresh")
        if refreshRuns {
            emit(.make(refreshing: true))
        }
    }

    func close() {
        closeCount += 1
    }
}

@MainActor
final class FakeExerciseDetailSource: ExerciseDetailSource {
    private(set) var currentState: ExerciseDetailState = ExerciseDetailStateLoading.shared
    private(set) var shown: [String] = []
    private(set) var closeCount = 0
    private let stream: AsyncStream<Sent>
    private let continuation: AsyncStream<Sent>.Continuation

    private struct Sent: @unchecked Sendable { let state: ExerciseDetailState }

    init() {
        (stream, continuation) = AsyncStream.makeStream(of: Sent.self)
    }

    func emit(_ state: ExerciseDetailState) {
        currentState = state
        continuation.yield(Sent(state: state))
    }

    func observeStates(_ onState: (ExerciseDetailState) -> Void) async {
        for await sent in stream {
            onState(sent.state)
        }
    }

    func showExercise(_ exerciseId: String) {
        shown.append(exerciseId)
    }

    func close() {
        closeCount += 1
    }
}
