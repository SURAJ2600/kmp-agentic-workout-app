// M06: whose workouts are on this phone (the shared LocalDataOwner.conflict). When an account signs in on a phone
// that holds a guest's workouts (D2), or another account's workouts that aren't backed up (D3), sync pauses and the
// ownership sheet asks what to do. It can't be dismissed: the user must pick. Android twin: ui/root/OwnershipSheet.kt.
import Foundation
import Observation
import Shared

/// The question the sheet asks (from the shared OwnershipConflict).
enum OwnershipPrompt: Equatable, Identifiable {
    /// D2: a guest's workouts meet an account. [Add to account] [Delete from this phone]
    case guestData(workouts: Int, accountEmail: String?)
    /// D3: another account's workouts that aren't backed up. [Sign in as …] [Delete them and continue]
    case otherAccount(unsyncedWorkouts: Int, previousEmail: String?)

    var id: String {
        switch self {
        case .guestData: "guestData"
        case .otherAccount: "otherAccount"
        }
    }

    init(_ conflict: OwnershipConflict) {
        switch onEnum(of: conflict) {
        case let .guestData(data):
            self = .guestData(workouts: Int(data.workouts), accountEmail: data.accountEmail)
        case let .otherAccount(other):
            self = .otherAccount(unsyncedWorkouts: Int(other.unsyncedWorkouts), previousEmail: other.previousEmail)
        }
    }

    var title: String {
        switch self {
        case let .guestData(workouts, email?):
            switch workouts {
            case 0: String(localized: "Add this phone’s data to \(email)?") // only settings or records
            case 1: String(localized: "Add 1 workout from this phone to \(email)?")
            default: String(localized: "Add \(workouts) workouts from this phone to \(email)?")
            }
        case let .guestData(workouts, nil):
            switch workouts {
            case 0: String(localized: "Add this phone’s data to your account?")
            case 1: String(localized: "Add 1 workout from this phone to your account?")
            default: String(localized: "Add \(workouts) workouts from this phone to your account?")
            }
        case let .otherAccount(workouts, email):
            Self.otherAccountTitle(workouts: workouts, owner: email ?? String(localized: "another account"))
        }
    }

    /// D3's "Sign in as a@x.com"; nil when the earlier account's email is unknown.
    var previousEmail: String? {
        if case let .otherAccount(_, email) = self {
            return email
        }
        return nil
    }

    private static func otherAccountTitle(workouts: Int, owner: String) -> String {
        switch workouts {
        case 0: String(localized: "Some changes from \(owner) aren’t backed up.")
        case 1: String(localized: "1 workout from \(owner) isn’t backed up.")
        default: String(localized: "\(workouts) workouts from \(owner) aren’t backed up.")
        }
    }
}

/// What OwnershipModel needs from the shared LocalDataOwner (it conforms below; tests use a fake).
@MainActor
protocol OwnershipSource: AnyObject {
    var currentPrompt: OwnershipPrompt? { get }
    func observePrompts(_ onPrompt: (OwnershipPrompt?) -> Void) async
    /// [Add to account]: the phone's workouts move into the signed-in account, then sync runs.
    func addToAccountAndWait() async
    /// [Delete from this phone] / [Delete them and continue]: the workouts are wiped, then this account syncs.
    func deleteLocalAndWait() async
}

extension LocalDataOwner: OwnershipSource {
    var currentPrompt: OwnershipPrompt? {
        conflict.value.map(OwnershipPrompt.init)
    }

    func observePrompts(_ onPrompt: (OwnershipPrompt?) -> Void) async {
        for await conflict in conflict {
            onPrompt(conflict.map(OwnershipPrompt.init))
        }
    }

    func addToAccountAndWait() async {
        let owner = UncheckedSendable(self) // app-wide; works on its own scope
        try? await owner.value.addToAccount() // only throws on cancellation
    }

    func deleteLocalAndWait() async {
        let owner = UncheckedSendable(self)
        try? await owner.value.deleteLocal()
    }
}

@MainActor
@Observable
final class OwnershipModel {
    private(set) var prompt: OwnershipPrompt?
    /// A button was tapped and the shared work runs: the buttons are disabled so it runs once.
    private(set) var busy = false

    @ObservationIgnored private let source: any OwnershipSource

    init(source: any OwnershipSource) {
        self.source = source
        prompt = source.currentPrompt
    }

    /// Runs for the app's lifetime (`.task`).
    func observe() async {
        await source.observePrompts { prompt = $0 }
    }

    func addToAccount() {
        run { await $0.addToAccountAndWait() }
    }

    /// [then] runs once the workouts are gone ("Start over" goes on to the welcome screens).
    func deleteLocal(then done: @escaping @MainActor () -> Void = {}) {
        run {
            await $0.deleteLocalAndWait()
            done()
        }
    }

    private func run(_ action: @escaping @MainActor (any OwnershipSource) async -> Void) {
        guard !busy else { return }
        busy = true
        Task {
            await action(source)
            busy = false
        }
    }
}
