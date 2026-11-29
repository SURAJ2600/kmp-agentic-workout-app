// The Kotlin SessionStore as RootModel's SessionSource: suspend calls become async ones, results become Swift values.
import Shared

extension SessionStore: SessionSource {
    var currentState: SessionState {
        state.value
    }

    func observeStates(_ onState: (SessionState) -> Void) async {
        for await newState in state {
            onState(newState)
        }
    }

    var currentWelcomeNotice: String? {
        welcomeNotice.value
    }

    func observeWelcomeNotice(_ onNotice: (String?) -> Void) async {
        for await notice in welcomeNotice {
            onNotice(notice)
        }
    }

    func signOutAndWait() async {
        // Kotlin objects aren't marked Sendable; the store does its work on the main thread, so handing it to the
        // suspend call is safe.
        let store = UncheckedSendable(self)
        try? await store.value.signOut() // only throws on cancellation; the store always ends signed out
    }

    func startOverAndWait() async {
        let store = UncheckedSendable(self)
        try? await store.value.startOver() // only throws on cancellation
    }

    func signOutCheckResult() async -> UnsyncedData? {
        await Self.check(UncheckedSendable(self))
    }

    func finishWorkoutAndCheckResult() async -> UnsyncedData? {
        await Self.finishAndCheck(UncheckedSendable(self))
    }

    func switchToPreviousAccountAndWait() async {
        let store = UncheckedSendable(self)
        try? await store.value.switchToPreviousAccount() // only throws on cancellation
    }

    /// Off the main actor, so the Kotlin result is read where it arrives and only a Swift value crosses back.
    private nonisolated static func check(_ store: UncheckedSendable<SessionStore>) async -> UnsyncedData? {
        guard let check = try? await store.value.signOutCheck() else { return nil } // throws only on cancellation
        return UnsyncedData(check)
    }

    private nonisolated static func finishAndCheck(_ store: UncheckedSendable<SessionStore>) async -> UnsyncedData? {
        guard let check = try? await store.value.finishWorkoutAndCheck() else { return nil } // only on cancellation
        return UnsyncedData(check)
    }
}
