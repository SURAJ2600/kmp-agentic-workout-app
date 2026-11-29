// Hand-written fakes of the Kotlin SessionStore, AuthStore and ConsentStore (fakes over mocks): tests push states and
// check calls.
import Foundation
import Shared
@testable import YeahBuddy

/// Kotlin classes aren't Sendable; every use here is on the main actor, so the box is safe.
private struct Sent<Value>: @unchecked Sendable { let value: Value }

@MainActor
final class FakeSessionSource: SessionSource {
    private(set) var currentState: SessionState
    private(set) var getStartedCount = 0
    private(set) var retryCount = 0
    private(set) var signOutCount = 0
    private(set) var startOverCount = 0
    private let stream: AsyncStream<Sent<SessionState>>
    private let continuation: AsyncStream<Sent<SessionState>>.Continuation

    init(_ state: SessionState = SessionStateLoading.shared) {
        currentState = state
        (stream, continuation) = AsyncStream.makeStream(of: Sent<SessionState>.self)
    }

    func emit(_ state: SessionState) {
        currentState = state
        continuation.yield(Sent(value: state))
    }

    func observeStates(_ onState: (SessionState) -> Void) async {
        for await sent in stream {
            onState(sent.value)
        }
    }

    func getStarted() {
        getStartedCount += 1
    }

    func retry() {
        retryCount += 1
    }

    func signOutAndWait() async {
        signOutCount += 1
    }

    func startOverAndWait() async {
        startOverCount += 1
    }

    // M06

    private(set) var checkCount = 0
    private(set) var switchCount = 0
    /// What signOutCheck answers, in order (the last one repeats); nil = cancelled. Default: all backed up.
    var checks: [UnsyncedData?] = [UnsyncedData(workouts: 0, changes: 0, backedUp: true)]
    /// Where switchToPreviousAccount leads; nil = no earlier account (nothing happens).
    var afterSwitch: SessionState?

    func signOutCheckResult() async -> UnsyncedData? {
        checkCount += 1
        return checks.count > 1 ? checks.removeFirst() : checks.first ?? nil
    }

    private(set) var finishCount = 0
    /// What finishWorkoutAndCheck answers ([Finish and sign out]); nil = cancelled. Default: all backed up.
    var afterFinish: UnsyncedData? = UnsyncedData(workouts: 0, changes: 0, backedUp: true)

    func finishWorkoutAndCheckResult() async -> UnsyncedData? {
        finishCount += 1
        return afterFinish
    }

    func switchToPreviousAccountAndWait() async {
        switchCount += 1
        if let afterSwitch {
            emit(afterSwitch)
        }
    }

    // M17

    private(set) var currentWelcomeNotice: String?
    private(set) var dismissNoticeCount = 0
    private let notices = FakeStream<String?>()

    func emitNotice(_ notice: String?) {
        currentWelcomeNotice = notice
        notices.send(notice)
    }

    func observeWelcomeNotice(_ onNotice: (String?) -> Void) async {
        await notices.collect(onNotice)
    }

    func dismissWelcomeNotice() {
        dismissNoticeCount += 1
        currentWelcomeNotice = nil
    }

    static let guest = SessionStateReady(uid: "u1", isGuest: true, email: nil, provider: AuthProvider.shared.ANONYMOUS)
    static let google = SessionStateReady(
        uid: "u1", isGuest: false, email: "sam@example.test", provider: AuthProvider.shared.GOOGLE
    )
    static let needsConsent = SessionStateNeedsConsent(
        uid: "u1", email: "sam@example.test", provider: AuthProvider.shared.GOOGLE
    )
}

/// Records every call. The email updates the state like the real store does, so the real Kotlin
/// `canCreateAccount` rule runs on what the model shows.
@MainActor
final class FakeAuthSource: AuthStateSource {
    private(set) var currentState: AuthUiState
    private(set) var calls: [String] = []
    private let stream: AsyncStream<Sent<AuthUiState>>
    private let continuation: AsyncStream<Sent<AuthUiState>>.Continuation

    init(_ state: AuthUiState = .make()) {
        currentState = state
        (stream, continuation) = AsyncStream.makeStream(of: Sent<AuthUiState>.self)
    }

    func emit(_ state: AuthUiState) {
        currentState = state
        continuation.yield(Sent(value: state))
    }

    func observeStates(_ onState: (AuthUiState) -> Void) async {
        for await sent in stream {
            onState(sent.value)
        }
    }

    func onEmailChange(email: String) {
        calls.append("email:\(email)")
        update(email: email)
    }

    func onPasswordChange(password: String) {
        calls.append("password")
        update(password: password)
    }

    func createAccount() {
        calls.append("createAccount")
    }

    func signInWithEmail() {
        calls.append("signInWithEmail")
    }

    func continueWith(provider: IdpProvider) {
        calls.append("continueWith:\(provider.displayName)")
    }

    func signInWith(provider: IdpProvider) {
        calls.append("signInWith:\(provider.displayName)")
    }

    func confirmSwitch() {
        calls.append("confirmSwitch")
    }

    func cancelSwitch() {
        calls.append("cancelSwitch")
    }

    func navigationHandled() {
        calls.append("navigationHandled")
        update(clearNavigation: true)
    }

    func close() {
        calls.append("close")
    }

    private func update(email: String? = nil, password: String? = nil, clearNavigation: Bool = false) {
        let old = currentState
        emit(.make(
            email: email ?? old.email,
            password: password ?? old.password,
            emailError: old.emailError,
            passwordError: old.passwordError,
            busy: old.busy,
            message: old.message,
            switchAccountPrompt: old.switchAccountPrompt,
            navigation: clearNavigation ? nil : old.navigation
        ))
    }
}

/// Records every call. The ticks update the state like the real store does, so the real Kotlin `canContinue` rule
/// runs on what the model shows.
@MainActor
final class FakeConsentSource: ConsentStateSource {
    private(set) var currentState: ConsentUiState
    private(set) var calls: [String] = []
    private let stream: AsyncStream<Sent<ConsentUiState>>
    private let continuation: AsyncStream<Sent<ConsentUiState>>.Continuation

    init(_ state: ConsentUiState = .make()) {
        currentState = state
        (stream, continuation) = AsyncStream.makeStream(of: Sent<ConsentUiState>.self)
    }

    func emit(_ state: ConsentUiState) {
        currentState = state
        continuation.yield(Sent(value: state))
    }

    func observeStates(_ onState: (ConsentUiState) -> Void) async {
        for await sent in stream {
            onState(sent.value)
        }
    }

    func onAgeConfirmedChange(checked: Bool) {
        calls.append("age:\(checked)")
        update(ageConfirmed: checked)
    }

    func onTermsAcceptedChange(checked: Bool) {
        calls.append("terms:\(checked)")
        update(termsAccepted: checked)
    }

    func onMarketingOptInChange(checked: Bool) {
        calls.append("marketing:\(checked)")
        update(marketingOptIn: checked)
    }

    func accept() {
        calls.append("accept")
    }

    func close() {
        calls.append("close")
    }

    private func update(ageConfirmed: Bool? = nil, termsAccepted: Bool? = nil, marketingOptIn: Bool? = nil) {
        let old = currentState
        emit(.make(
            ageConfirmed: ageConfirmed ?? old.ageConfirmed,
            termsAccepted: termsAccepted ?? old.termsAccepted,
            marketingOptIn: marketingOptIn ?? old.marketingOptIn,
            busy: old.busy,
            links: old.links
        ))
    }
}
