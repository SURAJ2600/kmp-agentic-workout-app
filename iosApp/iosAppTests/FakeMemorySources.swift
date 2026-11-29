// A hand-written fake of the Kotlin MemoryStore (fakes over mocks): tests push states and events and check the
// intents that reach the Store. Like the real Store, a tap can change `currentState` at once (`next`).
import Shared
@testable import YeahBuddy

@MainActor
final class FakeMemorySource: MemoryStoreSource {
    private(set) var currentState: MemoryUiState
    private(set) var calls: [String] = []
    private(set) var closeCount = 0
    /// The state the next tap leaves behind (the real Store updates its StateFlow synchronously).
    var next: MemoryUiState?
    private let states = FakeStream<MemoryUiState>()
    private let events = FakeStream<MemoryEvent>()

    init(_ state: MemoryUiState = MemoryPreviewData.state()) {
        currentState = state
    }

    func emit(_ state: MemoryUiState) {
        currentState = state
        states.send(state)
    }

    func send(_ event: MemoryEvent) {
        events.send(event)
    }

    func observeStates(_ onState: (MemoryUiState) -> Void) async {
        await states.collect(onState)
    }

    func observeEvents(_ onEvent: (MemoryEvent) -> Void) async {
        await events.collect(onEvent)
    }

    func refresh() {
        tap("refresh")
    }

    func onEdit(id: String) {
        tap("edit:\(id)")
    }

    func setEditText(_ text: String) {
        tap("text:\(text)")
    }

    func setEditCategory(_ category: String) {
        tap("category:\(category)")
    }

    func onSaveEdit() {
        tap("save")
    }

    func onCancelEdit() {
        tap("cancelEdit")
    }

    func onDelete(id: String) {
        tap("delete:\(id)")
    }

    func onClearAll() {
        tap("clearAll")
    }

    func onConfirmClearAll() {
        tap("confirmClearAll")
    }

    func onCancelClearAll() {
        tap("cancelClearAll")
    }

    func onReviewConsent() {
        tap("reviewConsent")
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
