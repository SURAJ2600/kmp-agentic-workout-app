// Bridges the shared companion Stores (M10) into SwiftUI: CompanionGateStore picks what the Companion tab shows,
// CompanionSetupStore runs "Create your companion" / "Edit companion", CompanionChatStore runs the chat. Every text and
// show/hide rule comes from the Stores' states (CompanionText); these models only mirror them and forward taps. Each
// model closes its Store when it is released (like a ViewModel's onCleared). Android twin: ui/companion/*ViewModel.kt.
import Foundation
import Observation
import Shared

// MARK: Gate

/// What CompanionGateModel needs from the Store. The Kotlin CompanionGateStore conforms below; tests use a fake.
@MainActor
protocol CompanionGateSource: AnyObject {
    var currentState: CompanionGate { get }
    func observeStates(_ onState: (CompanionGate) -> Void) async
    func refresh()
    func close()
}

extension CompanionGateStore: CompanionGateSource {
    var currentState: CompanionGate {
        state.value
    }

    func observeStates(_ onState: (CompanionGate) -> Void) async {
        for await newState in state {
            onState(newState)
        }
    }
}

/// The Companion tab's screen, decided by the shared gate.
enum CompanionScreen: Equatable {
    case loading
    /// Not an account (the shell normally stops a guest before the tab opens).
    case guest
    case consent
    case setup
    /// Paused, not available, or offline with nothing cached: the shared text.
    case notice(String)
    case chat
}

@MainActor
@Observable
final class CompanionGateModel {
    private(set) var state: CompanionGate
    @ObservationIgnored private let store: any CompanionGateSource

    init(store: any CompanionGateSource) {
        self.store = store
        state = store.currentState
    }

    var screen: CompanionScreen {
        switch onEnum(of: state) {
        case .loading: .loading
        case .guest: .guest
        case .needsConsent: .consent
        case .needsSetup: .setup
        case let .paused(paused): .notice(paused.text)
        case let .unavailable(unavailable): .notice(unavailable.text)
        case let .offline(offline): .notice(offline.text)
        case .ready: .chat
        }
    }

    func observeState() async {
        await store.observeStates { state = $0 }
    }

    /// Decide again: setup saved, the tab came back, or a pull to refresh on a notice.
    func refresh() {
        store.refresh()
    }

    isolated deinit { store.close() }
}

// MARK: Setup

/// What CompanionSetupModel needs from the Store. The Kotlin CompanionSetupStore conforms below; tests use a fake.
@MainActor
protocol CompanionSetupSource: AnyObject {
    var currentState: CompanionSetupUiState { get }
    func observeStates(_ onState: (CompanionSetupUiState) -> Void) async
    func observeSaved(_ onSaved: () -> Void) async
    func setName(_ name: String)
    func setEmoji(_ emoji: String)
    func onPersona(id: String)
    func save()
    func onResetAlert(open: Bool)
    func reset(deleteMemory: Bool)
    func close()
}

extension CompanionSetupStore: CompanionSetupSource {
    var currentState: CompanionSetupUiState {
        state.value
    }

    func observeStates(_ onState: (CompanionSetupUiState) -> Void) async {
        for await newState in state {
            onState(newState)
        }
    }

    func observeSaved(_ onSaved: () -> Void) async {
        for await event in events {
            switch onEnum(of: event) {
            case .saved, .reset: onSaved() // either way the screen is done (M17: reset closes it too)
            }
        }
    }

    // Swift names for the Store's one-letter Kotlin parameters (onName(s:) …).

    func setName(_ name: String) {
        onName(s: name)
    }

    func setEmoji(_ emoji: String) {
        onEmoji(e: emoji)
    }
}

@MainActor
@Observable
final class CompanionSetupModel {
    private(set) var state: CompanionSetupUiState
    /// Called once the companion is saved, or reset (M17), on the server: the screen then closes.
    @ObservationIgnored var onSaved: @MainActor () -> Void = {}
    @ObservationIgnored private let store: any CompanionSetupSource

    init(store: any CompanionSetupSource) {
        self.store = store
        state = store.currentState
    }

    // Two separate `.task`s: state and events in one task group crash the Swift 6.2.1 compiler.

    func observeState() async {
        await store.observeStates { state = $0 }
    }

    func observeEvents() async {
        await store.observeSaved { onSaved() }
    }

    func setName(_ name: String) {
        store.setName(name)
    }

    func setEmoji(_ emoji: String) {
        store.setEmoji(emoji)
    }

    func setPersona(_ personaId: String) {
        store.onPersona(id: personaId)
    }

    func save() {
        store.save()
    }

    /// "Reset companion" (true) or the alert's Cancel (false).
    func resetAlert(_ open: Bool) {
        store.onResetAlert(open: open)
    }

    /// One of the alert's reset buttons; true = "Reset and delete memory".
    func reset(deleteMemory: Bool) {
        store.reset(deleteMemory: deleteMemory)
    }

    isolated deinit { store.close() }
}

// MARK: Chat

/// What CompanionChatModel needs from the Store. The Kotlin CompanionChatStore conforms below; tests use a fake.
@MainActor
protocol CompanionChatSource: AnyObject {
    var currentState: ChatUiState { get }
    func observeStates(_ onState: (ChatUiState) -> Void) async
    func observeEvents(_ onEvent: (ChatEvent) -> Void) async
    func setInput(_ text: String)
    func onSend()
    func pickSuggestion(_ index: Int32)
    func onRetry(messageId: String)
    func onStartPlan(cardId: String)
    func onDismissPlan(cardId: String)
    func onUndoMemory(cardId: String)
    func onReport(messageId: String, reason: String, comment: String?)
    func onLoadOlder()
    func refreshHeader()
    func close()
}

extension CompanionChatStore: CompanionChatSource {
    var currentState: ChatUiState {
        state.value
    }

    func observeStates(_ onState: (ChatUiState) -> Void) async {
        for await newState in state {
            onState(newState)
        }
    }

    func observeEvents(_ onEvent: (ChatEvent) -> Void) async {
        for await event in events {
            onEvent(event)
        }
    }

    // Swift names for the Store's one-letter Kotlin parameters.

    func setInput(_ text: String) {
        onInput(s: text)
    }

    func pickSuggestion(_ index: Int32) {
        onSuggestion(i: index)
    }
}

/// The reply the report sheet is open for.
struct ReportTarget: Identifiable, Equatable {
    let messageId: String

    var id: String {
        messageId
    }
}

@MainActor
@Observable
final class CompanionChatModel {
    private(set) var state: ChatUiState
    /// A short notice over the chat ("Thanks — we'll review it.", exercises missing, an undo that failed);
    /// `noticeCount` restarts its timer.
    private(set) var notice: String?
    private(set) var noticeCount = 0
    /// The server wants the health consent again: the tab shows s-consent.
    var isConsentRequested = false
    /// The report sheet (long-press or the VoiceOver action on a reply).
    var reportTarget: ReportTarget?
    @ObservationIgnored private let store: any CompanionChatSource

    init(store: any CompanionChatSource) {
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

    func setInput(_ text: String) {
        store.setInput(text)
    }

    func send() {
        store.onSend()
    }

    func suggestion(_ index: Int) {
        store.pickSuggestion(Int32(index))
    }

    func retry(_ messageId: String) {
        store.onRetry(messageId: messageId)
    }

    func startPlan(_ cardId: String) {
        store.onStartPlan(cardId: cardId)
    }

    func dismissPlan(_ cardId: String) {
        store.onDismissPlan(cardId: cardId)
    }

    func loadOlder() {
        store.onLoadOlder()
    }

    /// A memory chip's Undo (M11); the Store ignores a second tap and says why one didn't go through.
    func undoMemory(_ cardId: String) {
        store.onUndoMemory(cardId: cardId)
    }

    /// After "Edit companion" saved: the header and the texts with the name read the new companion.
    func refreshHeader() {
        store.refreshHeader()
    }

    func askReport(_ messageId: String) {
        reportTarget = ReportTarget(messageId: messageId)
    }

    /// "Send report": closes the sheet; the thanks notice follows the Store's ReportSent.
    func sendReport(reason: String, comment: String) {
        guard let target = reportTarget else { return }
        reportTarget = nil
        store.onReport(messageId: target.messageId, reason: reason, comment: comment.isEmpty ? nil : comment)
    }

    func noticeShown() {
        notice = nil
    }

    private func handle(_ event: ChatEvent) {
        switch onEnum(of: event) {
        case let .reportSent(sent): post(sent.message)
        case let .exercisesMissing(missing): post(missing.message)
        case let .memoryNotice(memory): post(memory.message)
        case .openConsent: isConsentRequested = true
        }
    }

    private func post(_ text: String) {
        notice = text
        noticeCount += 1
    }

    isolated deinit { store.close() }
}

/// The Companion tab's factories (made when the tab first opens; nil in previews and tests).
struct CompanionModels {
    let gate: CompanionGateModel
    /// A new Store per create / edit screen.
    let makeSetup: @MainActor () -> CompanionSetupModel
    /// A new Store per chat (it loads the history itself).
    let makeChat: @MainActor () -> CompanionChatModel
    /// s-consent, for the consent gate and the server's "consent required".
    let makeHealthConsent: @MainActor () -> HealthConsentModel
}
