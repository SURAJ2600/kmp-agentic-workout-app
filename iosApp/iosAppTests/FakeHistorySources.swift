// Hand-written fakes of the Kotlin HistoryStore, HistoryDetailStore and MuscleMapStore (fakes over mocks): tests push
// states and check which intents the models sent.
import Shared
@testable import YeahBuddy

/// Kotlin classes aren't Sendable; every use here is on the main actor, so the box is safe.
private struct Boxed<Value>: @unchecked Sendable { let value: Value }

@MainActor
private final class StateStream<State> {
    private(set) var current: State
    private let stream: AsyncStream<Boxed<State>>
    private let continuation: AsyncStream<Boxed<State>>.Continuation

    init(_ initial: State) {
        current = initial
        (stream, continuation) = AsyncStream.makeStream(of: Boxed<State>.self)
    }

    func emit(_ state: State) {
        current = state
        continuation.yield(Boxed(value: state))
    }

    func observe(_ onState: (State) -> Void) async {
        for await boxed in stream {
            onState(boxed.value)
        }
    }
}

@MainActor
final class FakeHistoryListSource: HistoryListSource {
    private let states: StateStream<HistoryState>
    private(set) var loadMoreCount = 0
    private(set) var closeCount = 0

    init(_ state: HistoryState = HistoryState(loading: true, months: [], canLoadMore: false, isEmpty: false)) {
        states = StateStream(state)
    }

    var currentState: HistoryState {
        states.current
    }

    func emit(_ state: HistoryState) {
        states.emit(state)
    }

    func observeStates(_ onState: (HistoryState) -> Void) async {
        await states.observe(onState)
    }

    func loadMore() {
        loadMoreCount += 1
    }

    func close() {
        closeCount += 1
    }
}

@MainActor
final class FakeHistoryDetailSource: HistoryDetailSource {
    private let states = StateStream<HistoryDetailState>(HistoryDetailStateLoading.shared)
    private(set) var shown: [String] = []
    private(set) var repeatCount = 0
    private(set) var askDeleteCount = 0
    private(set) var cancelDeleteCount = 0
    private(set) var confirmDeleteCount = 0
    private(set) var closeCount = 0

    var currentState: HistoryDetailState {
        states.current
    }

    func emit(_ state: HistoryDetailState) {
        states.emit(state)
    }

    func observeStates(_ onState: (HistoryDetailState) -> Void) async {
        await states.observe(onState)
    }

    func showWorkout(_ workoutId: String) {
        shown.append(workoutId)
    }

    func repeatWorkout() {
        repeatCount += 1
    }

    func askDelete() {
        askDeleteCount += 1
    }

    func cancelDelete() {
        cancelDeleteCount += 1
    }

    func confirmDelete() {
        confirmDeleteCount += 1
    }

    func close() {
        closeCount += 1
    }
}

@MainActor
final class FakeMuscleMapSource: MuscleMapSource {
    private let states = StateStream<MuscleMapState>(HistoryPreviewData.muscleMap())
    private(set) var selected: [MuscleMapPeriod] = []
    private(set) var closeCount = 0

    var currentState: MuscleMapState {
        states.current
    }

    func emit(_ state: MuscleMapState) {
        states.emit(state)
    }

    func observeStates(_ onState: (MuscleMapState) -> Void) async {
        await states.observe(onState)
    }

    func select(_ period: MuscleMapPeriod) {
        selected.append(period)
    }

    func close() {
        closeCount += 1
    }
}
