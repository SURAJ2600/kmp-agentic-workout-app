// Hand-written fakes of the Kotlin companion Stores (fakes over mocks): tests push states and events and check the
// intents that reach the Store.
import Shared
@testable import YeahBuddy

/// Kotlin classes aren't Sendable; every use here is on the main actor, so the box is safe.
private struct Sent<Value>: @unchecked Sendable { let value: Value }

/// A stream the test pushes into and the model reads from.
@MainActor
private final class Pipe<Value> {
    let stream: AsyncStream<Sent<Value>>
    private let continuation: AsyncStream<Sent<Value>>.Continuation

    init() {
        (stream, continuation) = AsyncStream.makeStream(of: Sent<Value>.self)
    }

    func send(_ value: Value) {
        continuation.yield(Sent(value: value))
    }

    func read(_ onValue: (Value) -> Void) async {
        for await sent in stream {
            onValue(sent.value)
        }
    }
}

@MainActor
final class FakeCompanionGateSource: CompanionGateSource {
    private(set) var currentState: CompanionGate = CompanionGateLoading.shared
    private(set) var refreshCount = 0
    private(set) var closeCount = 0
    private let states = Pipe<CompanionGate>()

    func emit(_ state: CompanionGate) {
        currentState = state
        states.send(state)
    }

    func observeStates(_ onState: (CompanionGate) -> Void) async {
        await states.read(onState)
    }

    func refresh() {
        refreshCount += 1
    }

    func close() {
        closeCount += 1
    }
}

@MainActor
final class FakeCompanionSetupSource: CompanionSetupSource {
    private(set) var currentState: CompanionSetupUiState
    private(set) var calls: [String] = []
    private(set) var closeCount = 0
    private let states = Pipe<CompanionSetupUiState>()
    private let saved = Pipe<Void>()

    init(_ state: CompanionSetupUiState = CompanionPreviewData.setup()) {
        currentState = state
    }

    func emit(_ state: CompanionSetupUiState) {
        currentState = state
        states.send(state)
    }

    func sendSaved() {
        saved.send(())
    }

    func observeStates(_ onState: (CompanionSetupUiState) -> Void) async {
        await states.read(onState)
    }

    func observeSaved(_ onSaved: () -> Void) async {
        await saved.read { _ in onSaved() }
    }

    func setName(_ name: String) {
        calls.append("name:\(name)")
    }

    func setEmoji(_ emoji: String) {
        calls.append("emoji:\(emoji)")
    }

    func onPersona(id: String) {
        calls.append("persona:\(id)")
    }

    func save() {
        calls.append("save")
    }

    func onResetAlert(open: Bool) {
        calls.append("resetAlert:\(open)")
    }

    func reset(deleteMemory: Bool) {
        calls.append("reset:\(deleteMemory)")
    }

    func close() {
        closeCount += 1
    }
}

@MainActor
final class FakeCompanionChatSource: CompanionChatSource {
    private(set) var currentState: ChatUiState
    private(set) var calls: [String] = []
    private(set) var closeCount = 0
    private let states = Pipe<ChatUiState>()
    private let events = Pipe<ChatEvent>()

    init(_ state: ChatUiState = CompanionPreviewData.chat()) {
        currentState = state
    }

    func emit(_ state: ChatUiState) {
        currentState = state
        states.send(state)
    }

    func send(_ event: ChatEvent) {
        events.send(event)
    }

    func observeStates(_ onState: (ChatUiState) -> Void) async {
        await states.read(onState)
    }

    func observeEvents(_ onEvent: (ChatEvent) -> Void) async {
        await events.read(onEvent)
    }

    func setInput(_ text: String) {
        calls.append("input:\(text)")
    }

    func onSend() {
        calls.append("send")
    }

    func pickSuggestion(_ index: Int32) {
        calls.append("suggestion:\(index)")
    }

    func onRetry(messageId: String) {
        calls.append("retry:\(messageId)")
    }

    func onStartPlan(cardId: String) {
        calls.append("start:\(cardId)")
    }

    func onDismissPlan(cardId: String) {
        calls.append("dismiss:\(cardId)")
    }

    func onUndoMemory(cardId: String) {
        calls.append("undo:\(cardId)")
    }

    func onReport(messageId: String, reason: String, comment: String?) {
        calls.append("report:\(messageId):\(reason):\(comment ?? "nil")")
    }

    func onLoadOlder() {
        calls.append("older")
    }

    func refreshHeader() {
        calls.append("header")
    }

    func close() {
        closeCount += 1
    }
}
