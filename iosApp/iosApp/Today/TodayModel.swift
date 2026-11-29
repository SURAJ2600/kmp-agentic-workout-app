// Bridges the shared Kotlin TodayStore (a StateFlow, an AsyncSequence thanks to SKIE) into SwiftUI.
// Like an Android ViewModel wrapping the Store: SwiftUI re-renders whatever reads `state` when it changes.
// M07: the dashboard (s-today). Every number comes from the Store; this file only turns them into the screen's words
// ("3 of 4 sessions", "Last trained yesterday") in the phone's language.
import Foundation
import Observation
import Shared

/// What TodayModel needs from the Store. The Kotlin TodayStore conforms below; tests use a Swift fake.
@MainActor
protocol TodayStateSource: AnyObject {
    var currentState: TodayState { get }
    /// Calls `onState` for every new state until the calling task is cancelled.
    func observeStates(_ onState: (TodayState) -> Void) async
    func refresh()
    /// The app came back to the foreground: the Store re-reads "now" (midnight may have passed).
    func onResume()
    /// The Today card's Start. The result arrives as an ActiveWorkoutStore event (Opened / AlreadyActive).
    func startSuggested()
    func close()
}

extension TodayStore: TodayStateSource {
    var currentState: TodayState {
        state.value
    }

    func observeStates(_ onState: (TodayState) -> Void) async {
        for await newState in state {
            onState(newState)
        }
    }
}

@MainActor
@Observable
final class TodayModel {
    private(set) var state: TodayState
    /// The M01 server card shows only in dev builds (at the bottom of Today).
    let showsServerCard: Bool
    /// Makes the History, history detail and muscle map models (a new Store each); nil in previews and tests.
    @ObservationIgnored let history: HistoryModels?
    @ObservationIgnored private let store: any TodayStateSource

    init(store: any TodayStateSource, showsServerCard: Bool = false, history: HistoryModels? = nil) {
        self.store = store
        self.showsServerCard = showsServerCard
        self.history = history
        state = store.currentState
    }

    /// The server card, ready to show.
    var server: ServerDisplay {
        ServerDisplay(state.server)
    }

    /// The stats line under the strip; nil until the first read.
    var stats: TodayStats? {
        state.stats.map(TodayStats.init)
    }

    /// The Today card's line under "Pull day".
    var subtitle: String? {
        state.suggestion.map { TodayStats.subtitle($0) }
    }

    /// Runs for as long as the view is on screen (`.task` cancels it when the view goes away).
    func observe() async {
        await store.observeStates { state = $0 }
    }

    func refresh() {
        store.refresh()
    }

    func onResume() {
        store.onResume()
    }

    func startSuggested() {
        store.startSuggested()
    }

    isolated deinit { store.close() } // runs on the main actor, so it may touch `store` (Swift 6.2)
}

/// The stats line's parts, each its own text on screen (and its own E2E id), joined with " · ".
/// "3 of 4 sessions · 12,480 kg · ~920 kcal estimated ⓘ · 3-week streak".
struct TodayStats: Equatable {
    /// "3 of 4 sessions", or "3 sessions" without a weekly target.
    let sessions: String
    /// "12,480 kg" (number and unit from the Store, live unit).
    let volume: String
    /// "~920 kcal estimated"; nil when nothing could be estimated (the part is hidden).
    let calories: String?
    /// The ⓘ tip next to the calories.
    let caloriesTip: String
    /// "3-week streak"; nil for no streak (the part is hidden).
    let streak: String?

    init(_ line: WeekLine) {
        let done = Int(line.sessions)
        sessions = if let target = line.target?.intValue {
            String(localized: "\(done) of \(target) sessions")
        } else {
            String(localized: "\(done) sessions")
        }
        volume = line.volume.text
        calories = line.caloriesKcal.map { kcal in
            String(localized: "~\(kcal.intValue.formatted()) kcal estimated")
        }
        caloriesTip = line.caloriesTip
        streak = line.streakWeeks > 0 ? String(localized: "\(Int(line.streakWeeks))-week streak") : nil
    }

    /// "Trained today" / "Last trained yesterday" / "Last trained 8 days ago" / "Not trained in the last 4 weeks".
    static func subtitle(_ plan: TodayPlan) -> String {
        switch plan.daysSinceTrained?.intValue {
        case nil: String(localized: "Not trained in the last 4 weeks")
        case 0: String(localized: "Trained today")
        case 1: String(localized: "Last trained yesterday")
        case let days?: String(localized: "Last trained \(days) days ago")
        }
    }
}

/// The server status as the Today screen shows it. Built from the shared `ServerStatus` (SKIE's `onEnum(of:)`
/// turns the Kotlin sealed interface into a Swift enum we can switch over exhaustively).
enum ServerDisplay: Equatable {
    case checking
    /// `version` is nil in prod builds (the Store hides it) or when the server didn't send one.
    case online(version: String?, minIos: String)
    case offline(ConnectionProblem)

    init(_ status: ServerStatus) {
        switch onEnum(of: status) {
        case .loading: self = .checking
        case let .online(online): self = .online(version: online.serverVersion, minIos: online.minIos)
        case let .offline(offline): self = .offline(offline.problem)
        }
    }

    var statusText: LocalizedStringResource {
        switch self {
        case .checking: "Checking…"
        case .online: "Online"
        case .offline(.noConnection): "Offline: can't reach the server"
        case .offline(.serverError): "Offline: the server had a problem"
        case .offline(.unexpected): "Offline: something went wrong"
        }
    }

    /// Shown only in dev and staging builds (see `AppEnvironment.showsServerVersion`).
    var serverVersion: String? {
        if case let .online(version, _) = self {
            version
        } else {
            nil
        }
    }

    var minIos: String? {
        if case let .online(_, minIos) = self {
            minIos
        } else {
            nil
        }
    }
}
