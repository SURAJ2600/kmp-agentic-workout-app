// Bridges the shared WorkoutSummaryStore (s-summary) into SwiftUI: one model per summary, made by
// ActiveWorkoutModel.makeSummary when a workout is saved. The Store reads the workout from the DB, so the numbers are
// the saved ones. Closed with the model (like a ViewModel's onCleared).
import Foundation
import Observation
import Shared

/// What WorkoutSummaryModel needs from the Store. The Kotlin WorkoutSummaryStore conforms below; tests use a fake.
@MainActor
protocol WorkoutSummarySource: AnyObject {
    var currentState: WorkoutSummaryState { get }
    func observeStates(_ onState: (WorkoutSummaryState) -> Void) async
    func showWorkout(_ workoutId: String)
    func close()
}

extension WorkoutSummaryStore: WorkoutSummarySource {
    var currentState: WorkoutSummaryState {
        state.value
    }

    func observeStates(_ onState: (WorkoutSummaryState) -> Void) async {
        for await newState in state {
            onState(newState)
        }
    }

    func showWorkout(_ workoutId: String) {
        show(workoutId: workoutId)
    }
}

@MainActor
@Observable
final class WorkoutSummaryModel {
    private(set) var state: WorkoutSummaryState
    @ObservationIgnored private let store: any WorkoutSummarySource

    init(store: any WorkoutSummarySource) {
        self.store = store
        state = store.currentState
    }

    var display: WorkoutSummaryDisplay {
        switch onEnum(of: state) {
        case .loading: .loading
        case let .content(content): .summary(content.summary)
        case .notFound: .notFound
        }
    }

    /// Loads [workoutId] and follows the state until the calling `.task` is cancelled.
    func show(_ workoutId: String) async {
        store.showWorkout(workoutId)
        state = store.currentState
        await store.observeStates { state = $0 }
    }

    isolated deinit { store.close() }
}

enum WorkoutSummaryDisplay {
    case loading
    case summary(WorkoutSummary)
    /// Not on this phone (or not finished): the summary just closes.
    case notFound
}
