// A hand-written fake of the Kotlin PrivacyStore (fakes over mocks): tests push states and events and check the
// intents that reach the Store. Like the real Store, a tap can change `currentState` at once (`next`).
import Shared
@testable import YeahBuddy

@MainActor
final class FakePrivacySource: PrivacyStoreSource {
    private(set) var currentState: PrivacyUiState
    private(set) var calls: [String] = []
    private(set) var closeCount = 0
    /// The state the next tap leaves behind (the real Store updates its StateFlow synchronously).
    var next: PrivacyUiState?
    private let states = FakeStream<PrivacyUiState>()
    private let events = FakeStream<PrivacyEvent>()

    init(_ state: PrivacyUiState = PrivacyPreviewData.state()) {
        currentState = state
    }

    func emit(_ state: PrivacyUiState) {
        currentState = state
        states.send(state)
    }

    func send(_ event: PrivacyEvent) {
        events.send(event)
    }

    func observeStates(_ onState: (PrivacyUiState) -> Void) async {
        await states.collect(onState)
    }

    func observeEvents(_ onEvent: (PrivacyEvent) -> Void) async {
        await events.collect(onEvent)
    }

    func onVisible() {
        tap("visible")
    }

    func onHidden() {
        tap("hidden")
    }

    func onToggle(kind: String, on isOn: Bool) {
        tap("toggle:\(kind):\(isOn)")
    }

    func onConfirmWithdraw() {
        tap("confirmWithdraw")
    }

    func onCancelWithdraw() {
        tap("cancelWithdraw")
    }

    func onExport() {
        tap("export")
    }

    func onExportSaved(saved: Bool) {
        tap("saved:\(saved)")
    }

    func onDelete() {
        tap("delete")
    }

    func onConfirmDelete() {
        tap("confirmDelete")
    }

    func onCancelDelete() {
        tap("cancelDelete")
    }

    func close() {
        closeCount += 1
    }

    private func tap(_ call: String) {
        calls.append(call)
        if let next {
            currentState = next
            self.next = nil
        }
    }
}
