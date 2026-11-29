// Bridges the shared ProgramListStore and ProgramDetailStore (s-programs, s-program-detail) into SwiftUI. Like the
// Android ProgramsViewModel: no logic here, only forwarding; the strings arrive display-ready ("6 ex · 55 min").
import Foundation
import Observation
import Shared

// MARK: - Programs list

/// What ProgramListModel needs from the Store. The Kotlin ProgramListStore conforms below; tests use a Swift fake.
@MainActor
protocol ProgramListSource: AnyObject {
    var currentState: ProgramListState { get }
    /// Calls `onState` for every new state until the calling task is cancelled.
    func observeStates(_ onState: (ProgramListState) -> Void) async
    func close()
}

extension ProgramListStore: ProgramListSource {
    var currentState: ProgramListState {
        state.value
    }

    func observeStates(_ onState: (ProgramListState) -> Void) async {
        for await newState in state {
            onState(newState)
        }
    }
}

@MainActor
@Observable
final class ProgramListModel {
    private(set) var state: ProgramListState
    @ObservationIgnored private let store: any ProgramListSource

    init(store: any ProgramListSource) {
        self.store = store
        state = store.currentState
    }

    var content: ProgramListContent {
        ProgramListContent(state)
    }

    /// Runs for as long as the view is on screen (`.task` cancels it when the view goes away).
    func observe() async {
        await store.observeStates { state = $0 }
    }

    isolated deinit { store.close() } // runs on the main actor, so it may touch `store` (Swift 6.2)
}

/// The list as a Swift enum (SKIE's `onEnum(of:)` turns the Kotlin sealed interface into one).
enum ProgramListContent {
    case loading
    /// No programs on this phone yet (none are bundled until the owner writes them in admin).
    case empty
    case groups([ProgramGroup])

    init(_ state: ProgramListState) {
        switch onEnum(of: state) {
        case .loading: self = .loading
        case .empty: self = .empty
        case let .content(content): self = .groups(content.groups)
        }
    }
}

// MARK: - Program detail

@MainActor
protocol ProgramDetailSource: AnyObject {
    var currentState: ProgramDetailState { get }
    func observeStates(_ onState: (ProgramDetailState) -> Void) async
    /// Shows a program; also how the Gym / Home / Bodyweight switch flips to a sibling.
    func showProgram(_ programId: String)
    func close()
}

extension ProgramDetailStore: ProgramDetailSource {
    var currentState: ProgramDetailState {
        state.value
    }

    func observeStates(_ onState: (ProgramDetailState) -> Void) async {
        for await newState in state {
            onState(newState)
        }
    }

    func showProgram(_ programId: String) {
        show(programId: programId)
    }
}

@MainActor
@Observable
final class ProgramDetailModel {
    private(set) var state: ProgramDetailState
    @ObservationIgnored private let store: any ProgramDetailSource

    init(store: any ProgramDetailSource) {
        self.store = store
        state = store.currentState
    }

    var content: ProgramDetailContent {
        ProgramDetailContent(state)
    }

    /// Shows the opened program and follows it while the view is on screen (`.task(id:)` restarts it for another).
    func show(_ programId: String) async {
        store.showProgram(programId)
        state = store.currentState
        await store.observeStates { state = $0 }
    }

    /// The Gym / Home / Bodyweight switch: the Store flips to the sibling; the running observation follows it.
    func selectVariant(_ programId: String) {
        store.showProgram(programId)
    }

    isolated deinit { store.close() }
}

enum ProgramDetailContent {
    case loading
    /// Hidden by an admin or gone: the screen goes back to the list.
    case notFound
    case program(ProgramDetail)

    init(_ state: ProgramDetailState) {
        switch onEnum(of: state) {
        case .loading: self = .loading
        case .notFound: self = .notFound
        case let .content(content): self = .program(content.program)
        }
    }
}
