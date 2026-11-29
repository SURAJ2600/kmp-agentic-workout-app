// Bridges the shared MemoryStore (Profile › Memory, s-memory, M11) into SwiftUI. The list, its groups and captions,
// the gates, the edit sheet, the delete-all dialog and every text are the Store's (MemoryUiState, M11 B6); this model
// only mirrors them, forwards taps and turns the Store's events into a short notice or "open s-consent". One model per
// open viewer (it loads the list afresh each time); it closes its Store when it goes away.
// Android twin: ui/memory/MemoryViewModel.kt.
import Observation
import Shared

/// What MemoryModel needs from the Store. The Kotlin MemoryStore conforms below; tests use a fake. (Not named
/// MemorySource: Shared already exports that name, the memory's source values.)
@MainActor
protocol MemoryStoreSource: AnyObject {
    var currentState: MemoryUiState { get }
    func observeStates(_ onState: (MemoryUiState) -> Void) async
    func observeEvents(_ onEvent: (MemoryEvent) -> Void) async
    func refresh()
    func onEdit(id: String)
    func setEditText(_ text: String)
    func setEditCategory(_ category: String)
    func onSaveEdit()
    func onCancelEdit()
    func onDelete(id: String)
    func onClearAll()
    func onConfirmClearAll()
    func onCancelClearAll()
    func onReviewConsent()
    func close()
}

extension MemoryStore: MemoryStoreSource {
    var currentState: MemoryUiState {
        state.value
    }

    func observeStates(_ onState: (MemoryUiState) -> Void) async {
        for await newState in state {
            onState(newState)
        }
    }

    func observeEvents(_ onEvent: (MemoryEvent) -> Void) async {
        for await event in events {
            onEvent(event)
        }
    }

    // Swift names for the Store's one-letter Kotlin parameters.

    func setEditText(_ text: String) {
        onEditText(s: text)
    }

    func setEditCategory(_ category: String) {
        onEditCategory(c: category)
    }
}

@MainActor
@Observable
final class MemoryModel {
    private(set) var state: MemoryUiState
    /// A short notice over the list ("This memory was deleted."); `noticeCount` restarts its timer.
    private(set) var notice: String?
    private(set) var noticeCount = 0
    /// "Review consent" on the gate: Profile shows s-consent.
    @ObservationIgnored var onOpenConsent: @MainActor () -> Void = {}
    @ObservationIgnored private let store: any MemoryStoreSource

    init(store: any MemoryStoreSource) {
        self.store = store
        state = store.currentState
    }

    // Two separate `.task`s: state and events in one task group crash the Swift 6.2.1 compiler.

    func observeState() async {
        await store.observeStates { state = $0 }
    }

    func observeEvents() async {
        await store.observeEvents { handle($0) }
    }

    /// Retry, and back from s-consent: reads the list again.
    func refresh() {
        send { store.refresh() }
    }

    func edit(_ id: String) {
        send { store.onEdit(id: id) }
    }

    func setEditText(_ text: String) {
        send { store.setEditText(text) }
    }

    func setEditCategory(_ category: String) {
        send { store.setEditCategory(category) }
    }

    func saveEdit() {
        send { store.onSaveEdit() }
    }

    func cancelEdit() {
        send { store.onCancelEdit() }
    }

    func delete(_ id: String) {
        send { store.onDelete(id: id) }
    }

    func clearAll() {
        send { store.onClearAll() }
    }

    func confirmClearAll() {
        send { store.onConfirmClearAll() }
    }

    func cancelClearAll() {
        send { store.onCancelClearAll() }
    }

    func reviewConsent() {
        store.onReviewConsent()
    }

    func noticeShown() {
        notice = nil
    }

    /// Runs a tap, then reads the Store's state at once (it changes synchronously), so a sheet or dialog the tap
    /// closed is closed before SwiftUI reads its binding again, and the edit box never lags a keystroke behind.
    private func send(_ tap: () -> Void) {
        tap()
        state = store.currentState
    }

    private func handle(_ event: MemoryEvent) {
        switch onEnum(of: event) {
        case let .toast(toast):
            notice = toast.text
            noticeCount += 1
        case .openConsent:
            onOpenConsent()
        }
    }

    isolated deinit { store.close() }
}
