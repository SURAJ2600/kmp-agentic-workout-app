// A hand-written fake of the Kotlin TodayStore (fakes over mocks): tests push states and check the calls.
import Shared
@testable import YeahBuddy

@MainActor
final class FakeTodaySource: TodayStateSource {
    private(set) var currentState: TodayState
    private(set) var refreshCount = 0
    private(set) var resumeCount = 0
    private(set) var startCount = 0
    private(set) var closeCount = 0
    private let stream: AsyncStream<Sent>
    private let continuation: AsyncStream<Sent>.Continuation

    /// Kotlin classes aren't Sendable; every use here is on the main actor, so the box is safe.
    private struct Sent: @unchecked Sendable { let state: TodayState }

    init(_ server: ServerStatus = ServerStatusLoading.shared) {
        currentState = TodayPreviewData.loading(server: server)
        (stream, continuation) = AsyncStream.makeStream(of: Sent.self)
    }

    init(state: TodayState) {
        currentState = state
        (stream, continuation) = AsyncStream.makeStream(of: Sent.self)
    }

    func emit(_ server: ServerStatus) {
        emit(state: TodayPreviewData.loading(server: server))
    }

    func emit(state: TodayState) {
        currentState = state
        continuation.yield(Sent(state: state))
    }

    func observeStates(_ onState: (TodayState) -> Void) async {
        for await sent in stream {
            onState(sent.state)
        }
    }

    func refresh() {
        refreshCount += 1
    }

    func onResume() {
        resumeCount += 1
    }

    func startSuggested() {
        startCount += 1
    }

    func close() {
        closeCount += 1
    }
}

/// Lets other main-actor tasks run until `condition` holds (or gives up after ~1 s).
@MainActor
func waitUntil(_ condition: () -> Bool) async {
    for _ in 0 ..< 200 where !condition() {
        try? await Task.sleep(for: .milliseconds(5))
    }
}
