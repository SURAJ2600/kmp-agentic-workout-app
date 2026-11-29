// Bridges the shared M07 history Stores into SwiftUI: the History list (HistoryStore), one finished workout
// (HistoryDetailStore: Repeat, ⋯ › Delete with a confirm) and the muscle map (MuscleMapStore: 7 / 30 days). One model
// per screen, each owning a new Store that it closes when released (like a ViewModel's onCleared). The protocols are
// the seams tests fill with Swift fakes. Repeat's result (open the session / "A workout is already open") arrives
// through ActiveWorkoutStore's events, which the shell already handles.
import Foundation
import Observation
import Shared

// MARK: History list

@MainActor
protocol HistoryListSource: AnyObject {
    var currentState: HistoryState { get }
    func observeStates(_ onState: (HistoryState) -> Void) async
    func loadMore()
    func close()
}

extension HistoryStore: HistoryListSource {
    var currentState: HistoryState {
        state.value
    }

    func observeStates(_ onState: (HistoryState) -> Void) async {
        for await newState in state {
            onState(newState)
        }
    }
}

@MainActor
@Observable
final class HistoryListModel {
    private(set) var state: HistoryState
    @ObservationIgnored private let store: any HistoryListSource

    init(store: any HistoryListSource) {
        self.store = store
        state = store.currentState
    }

    func observe() async {
        await store.observeStates { state = $0 }
    }

    /// The list reached its last row: read the next page (the Store ignores it when everything is shown).
    func loadMore() {
        store.loadMore()
    }

    isolated deinit { store.close() }
}

// MARK: History detail

@MainActor
protocol HistoryDetailSource: AnyObject {
    var currentState: HistoryDetailState { get }
    func observeStates(_ onState: (HistoryDetailState) -> Void) async
    func showWorkout(_ workoutId: String)
    func repeatWorkout()
    func askDelete()
    func cancelDelete()
    func confirmDelete()
    func close()
}

extension HistoryDetailStore: HistoryDetailSource {
    var currentState: HistoryDetailState {
        state.value
    }

    func observeStates(_ onState: (HistoryDetailState) -> Void) async {
        for await newState in state {
            onState(newState)
        }
    }

    func showWorkout(_ workoutId: String) {
        show(workoutId: workoutId)
    }

    func repeatWorkout() {
        `repeat`()
    }

    func askDelete() {
        delete()
    }
}

@MainActor
@Observable
final class HistoryDetailModel {
    private(set) var state: HistoryDetailState
    @ObservationIgnored private let store: any HistoryDetailSource

    init(store: any HistoryDetailSource) {
        self.store = store
        state = store.currentState
    }

    var display: HistoryDetailDisplay {
        switch onEnum(of: state) {
        case .loading: .loading
        case .closed: .closed
        case let .content(content): .content(content.detail)
        }
    }

    /// "Delete this workout?" is showing. Setting false (the alert went away) cancels it.
    var isConfirmingDelete: Bool {
        get {
            if case let .content(content) = onEnum(of: state) {
                return content.confirmingDelete
            }
            return false
        }
        set {
            if !newValue, isConfirmingDelete {
                store.cancelDelete()
            }
        }
    }

    /// Loads [workoutId] and follows it until the calling `.task` is cancelled.
    func show(_ workoutId: String) async {
        store.showWorkout(workoutId)
        state = store.currentState
        await store.observeStates { state = $0 }
    }

    /// "Repeat this workout".
    func repeatWorkout() {
        store.repeatWorkout()
    }

    /// ⋯ › Delete: the Store asks first.
    func askDelete() {
        store.askDelete()
    }

    func cancelDelete() {
        store.cancelDelete()
    }

    /// The confirm's Delete. The Store then reports Closed and the screen goes back.
    func confirmDelete() {
        store.confirmDelete()
    }

    isolated deinit { store.close() }
}

enum HistoryDetailDisplay {
    case loading
    case content(HistoryDetail)
    /// Deleted (here or on another phone) or never finished: the screen goes back.
    case closed
}

// MARK: Muscle map

@MainActor
protocol MuscleMapSource: AnyObject {
    var currentState: MuscleMapState { get }
    func observeStates(_ onState: (MuscleMapState) -> Void) async
    func select(_ period: MuscleMapPeriod)
    func close()
}

extension MuscleMapStore: MuscleMapSource {
    var currentState: MuscleMapState {
        state.value
    }

    func observeStates(_ onState: (MuscleMapState) -> Void) async {
        for await newState in state {
            onState(newState)
        }
    }

    func select(_ period: MuscleMapPeriod) {
        selectPeriod(period: period)
    }
}

@MainActor
@Observable
final class MuscleMapModel {
    private(set) var state: MuscleMapState
    @ObservationIgnored private let store: any MuscleMapSource

    init(store: any MuscleMapSource) {
        self.store = store
        state = store.currentState
    }

    /// The segmented control: 7 or 30 days.
    var period: MuscleMapPeriod {
        get { state.period }
        set { store.select(newValue) }
    }

    func observe() async {
        await store.observeStates { state = $0 }
    }

    isolated deinit { store.close() }
}

/// Makes the history screens' models (a new Store each), the way ActiveWorkoutModel.makeSummary does. Nil in
/// previews and tests: Today's history taps then lead nowhere.
struct HistoryModels {
    let list: @MainActor () -> HistoryListModel
    let detail: @MainActor () -> HistoryDetailModel
    let muscleMap: @MainActor () -> MuscleMapModel
}
