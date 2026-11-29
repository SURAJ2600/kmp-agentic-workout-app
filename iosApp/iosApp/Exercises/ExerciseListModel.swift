// Bridges the shared Kotlin ExerciseListStore (search, filters, refresh; a StateFlow that SKIE turns into an
// AsyncSequence) into SwiftUI. Like the Android ExercisesViewModel: no logic here, only forwarding.
import Foundation
import Observation
import Shared

/// What ExerciseListModel needs from the Store. The Kotlin ExerciseListStore conforms below; tests use a Swift fake.
@MainActor
protocol ExerciseListSource: AnyObject {
    var currentState: ExerciseListState { get }
    /// Calls `onState` for every new state until the calling task is cancelled.
    func observeStates(_ onState: (ExerciseListState) -> Void) async
    func setQuery(_ text: String)
    func selectBodyPart(_ value: String?)
    func selectEquipment(_ value: String?)
    func selectLevel(_ value: String?)
    func selectCategory(_ value: String?)
    func clearFilters()
    func startRefresh()
    func close()
}

extension ExerciseListStore: ExerciseListSource {
    var currentState: ExerciseListState {
        state.value
    }

    func observeStates(_ onState: (ExerciseListState) -> Void) async {
        for await newState in state {
            onState(newState)
        }
    }

    func setQuery(_ text: String) {
        onQueryChange(text: text)
    }

    func selectBodyPart(_ value: String?) {
        onBodyPartSelected(value: value)
    }

    func selectEquipment(_ value: String?) {
        onEquipmentSelected(value: value)
    }

    func selectLevel(_ value: String?) {
        onLevelSelected(value: value)
    }

    func selectCategory(_ value: String?) {
        onCategorySelected(value: value)
    }

    func clearFilters() {
        onClearFilters()
    }

    func startRefresh() {
        refresh()
    }
}

@MainActor
@Observable
final class ExerciseListModel {
    private(set) var state: ExerciseListState
    @ObservationIgnored private let store: any ExerciseListSource

    init(store: any ExerciseListSource) {
        self.store = store
        state = store.currentState
    }

    /// The grid area, ready to switch over.
    var grid: ExerciseGrid {
        ExerciseGrid(state.content)
    }

    /// Runs for as long as the view is on screen (`.task` cancels it when the view goes away).
    func observe() async {
        await store.observeStates { state = $0 }
    }

    func setQuery(_ text: String) {
        store.setQuery(text)
    }

    /// Tapping the selected chip again clears it (nil).
    func selectBodyPart(_ value: String?) {
        store.selectBodyPart(value)
    }

    func selectEquipment(_ value: String?) {
        store.selectEquipment(value)
    }

    func selectLevel(_ value: String?) {
        store.selectLevel(value)
    }

    func selectCategory(_ value: String?) {
        store.selectCategory(value)
    }

    func clearFilters() {
        store.clearFilters()
    }

    /// Pull-to-refresh: `.refreshable` keeps its spinner until this returns, i.e. until the Store's refresh is done.
    func refresh() async {
        store.startRefresh()
        while store.currentState.refreshing {
            do {
                try await Task.sleep(for: Self.refreshPoll)
            } catch {
                return // the pull was cancelled (view gone); the Store's refresh carries on by itself
            }
        }
    }

    isolated deinit { store.close() } // runs on the main actor, so it may touch `store` (Swift 6.2)

    private static let refreshPoll = Duration.milliseconds(100)
}

/// The grid area as a Swift enum (SKIE's `onEnum(of:)` turns the Kotlin sealed interface into one).
enum ExerciseGrid {
    case loading
    case cards([ExerciseCard])
    /// The library itself is empty (no bundled snapshot, never synced).
    case empty
    /// The library has exercises, but none match the search and filters.
    case noResults

    init(_ content: ExerciseListContent) {
        switch onEnum(of: content) {
        case .loading: self = .loading
        case let .content(content): self = .cards(content.exercises)
        case .empty: self = .empty
        case .noResults: self = .noResults
        }
    }
}
