// Bridges the shared Kotlin ExerciseDetailStore into SwiftUI. One model for the Workouts tab: the detail column
// (or pushed screen) asks it to show whichever exercise is open.
import Foundation
import Observation
import Shared

/// What ExerciseDetailModel needs from the Store. The Kotlin ExerciseDetailStore conforms below; tests use a fake.
@MainActor
protocol ExerciseDetailSource: AnyObject {
    var currentState: ExerciseDetailState { get }
    func observeStates(_ onState: (ExerciseDetailState) -> Void) async
    func showExercise(_ exerciseId: String)
    func close()
}

extension ExerciseDetailStore: ExerciseDetailSource {
    var currentState: ExerciseDetailState {
        state.value
    }

    func observeStates(_ onState: (ExerciseDetailState) -> Void) async {
        for await newState in state {
            onState(newState)
        }
    }

    func showExercise(_ exerciseId: String) {
        show(exerciseId: exerciseId)
    }
}

@MainActor
@Observable
final class ExerciseDetailModel {
    private(set) var state: ExerciseDetailState
    @ObservationIgnored private let store: any ExerciseDetailSource

    init(store: any ExerciseDetailSource) {
        self.store = store
        state = store.currentState
    }

    var display: ExerciseDetailDisplay {
        ExerciseDetailDisplay(state)
    }

    /// Shows [exerciseId] and follows it until the calling task is cancelled (`.task(id:)` restarts it per id).
    func show(_ exerciseId: String) async {
        store.showExercise(exerciseId)
        state = store.currentState
        await store.observeStates { state = $0 }
    }

    isolated deinit { store.close() }
}

enum ExerciseDetailDisplay {
    case loading
    /// [history] says "Last time … · Best …" (empty the first time).
    case exercise(ExerciseDetail, history: ExerciseHistory)
    /// Hidden by an admin (or never existed).
    case notFound

    init(_ state: ExerciseDetailState) {
        switch onEnum(of: state) {
        case .loading: self = .loading
        case let .content(content): self = .exercise(content.exercise, history: content.history)
        case .notFound: self = .notFound
        }
    }
}
