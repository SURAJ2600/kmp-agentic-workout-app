// RootModel: routing on the shared session state, the auth screens on top and the guest's Companion gate
// (ports Android's RootRoute / AppShell step-10 cases).
import Shared
import SwiftUI
import Testing
@testable import YeahBuddy

@MainActor
struct RootModelTests {
    private final class Factory {
        var made = 0
        @MainActor func make() -> AuthModel {
            made += 1
            return AuthModel(store: FakeAuthSource())
        }

        var consentsMade = 0
        @MainActor func makeConsent() -> ConsentModel {
            consentsMade += 1
            return ConsentModel(store: FakeConsentSource())
        }
    }

    /// Swift Testing creates a new suite instance per test, so every test gets its own count.
    private let factory = Factory()

    private func model(_ state: SessionState) -> (RootModel, FakeSessionSource) {
        let source = FakeSessionSource(state)
        let model = RootModel(
            session: source,
            showUid: true,
            makeAuthModel: { [factory] in factory.make() },
            makeConsentModel: { [factory] in factory.makeConsent() }
        )
        return (model, source)
    }

    // MARK: - Routing per session state

    @Test func loading_showsNothingYet() {
        #expect(model(SessionStateLoading.shared).0.screen == .loading)
    }

    @Test func welcome_showsTheWelcomePages() {
        #expect(model(SessionStateWelcome.shared).0.screen == .welcome)
    }

    @Test func ready_showsTheAppWithTheAccount() {
        let (model, _) = model(FakeSessionSource.google)

        #expect(model.screen == .ready(Account(
            uid: "u1", isGuest: false, email: "sam@example.test", provider: AuthProvider.shared.GOOGLE
        )))
    }

    @Test func needsConsent_showsOneLastStep_withAFreshModel() {
        let (model, _) = model(FakeSessionSource.needsConsent)

        #expect(model.screen == .consent)
        #expect(model.consent != nil)
        #expect(factory.consentsMade == 1)
    }

    @Test func needsSignIn_showsSignInAgain_withTheEmail() {
        let (model, _) = model(SessionStateNeedsSignIn(
            email: "sam@example.test",
            provider: AuthProvider.shared.PASSWORD
        ))

        #expect(model.screen == .signInAgain(SignedOutAccount(email: "sam@example.test", isGuest: false)))
        #expect(model.consent == nil)
    }

    @Test func needsSignIn_forAGuest_isAGuest() {
        let (model, _) = model(SessionStateNeedsSignIn(email: nil, provider: AuthProvider.shared.ANONYMOUS))

        #expect(model.screen == .signInAgain(SignedOutAccount(email: nil, isGuest: true)))
    }

    @Test func linkFromTheSheet_endsOnOneLastStep_thenTheAppWithoutTheSheet() async {
        let (model, source) = model(FakeSessionSource.guest)
        let observing = Task { await model.observe() }
        model.openSaveProgress()
        model.selectedTab = .profile
        #expect(model.saveProgress != nil)

        source.emit(FakeSessionSource.needsConsent)
        await waitUntil { model.screen == .consent }
        #expect(model.saveProgress == nil)
        #expect(model.consent != nil)

        source.emit(FakeSessionSource.google)
        await waitUntil { model.consent == nil }
        #expect(model.saveProgress == nil) // the sheet doesn't come back after the consents
        #expect(model.selectedTab == .today)
        observing.cancel()
    }

    @Test func signInAgain_startsOver_thenOpensSignInWithTheEmail() async {
        let (model, source) = model(SessionStateNeedsSignIn(
            email: "sam@example.test",
            provider: AuthProvider.shared.GOOGLE
        ))

        model.signInAgain()
        await waitUntil { !model.welcomePath.isEmpty }

        #expect(source.startOverCount == 1)
        #expect(model.welcomePath.first?.kind == .signIn(email: "sam@example.test"))
    }

    @Test func startOver_leavesForTheWelcomePages() async {
        let (model, source) = model(SessionStateNeedsSignIn(email: nil, provider: AuthProvider.shared.ANONYMOUS))

        model.startOver()
        await waitUntil { source.startOverCount == 1 }

        #expect(source.startOverCount == 1)
        #expect(model.welcomePath.isEmpty)
    }

    @Test func localGuest_isReadyWithoutAUid() {
        let local = SessionStateReady(uid: nil, isGuest: true, email: nil, provider: AuthProvider.shared.ANONYMOUS)

        #expect(model(local).0.screen == .ready(Account(
            uid: nil, isGuest: true, email: nil, provider: AuthProvider.shared.ANONYMOUS
        )))
    }

    @Test func observing_followsTheSession_loadingToWelcomeToReady() async {
        let (model, source) = model(SessionStateLoading.shared)
        let observing = Task { await model.observe() }

        source.emit(SessionStateWelcome.shared)
        await waitUntil { model.screen == .welcome }
        #expect(model.screen == .welcome)

        source.emit(FakeSessionSource.guest)
        await waitUntil { model.screen != .welcome }
        #expect(model.companionLocked)
        observing.cancel()
    }

    // MARK: - Welcome

    @Test func getStarted_opensTheAppAsAGuest() {
        let (model, source) = model(SessionStateWelcome.shared)

        model.getStarted()

        #expect(source.getStartedCount == 1)
    }

    @Test func haveAccount_pushesSignInWithAFreshForm() {
        let (model, _) = model(SessionStateWelcome.shared)

        model.openSignIn()

        #expect(model.welcomePath.map(\.kind) == [.signIn(email: "")])
        #expect(factory.made == 1)
        #expect(model.topLayer == .root) // the emulator sheet comes from the root while Sign in is pushed
    }

    @Test func signingInFromWelcome_clearsTheWelcomeStack() async {
        let (model, source) = model(SessionStateWelcome.shared)
        let observing = Task { await model.observe() }
        model.openSignIn()

        source.emit(FakeSessionSource.google)
        await waitUntil { model.welcomePath.isEmpty }

        #expect(model.welcomePath.isEmpty)
        observing.cancel()
    }

    // MARK: - Save progress, Create account, Sign in over the app

    @Test func companion_isLockedForGuestsOnly() {
        #expect(model(FakeSessionSource.guest).0.companionLocked)
        #expect(!model(FakeSessionSource.google).0.companionLocked)
        #expect(!model(SessionStateWelcome.shared).0.companionLocked)
    }

    @Test func guest_openSaveProgress_showsTheSheet_once() {
        let (model, _) = model(FakeSessionSource.guest)

        model.openSaveProgress()
        model.openSaveProgress() // double tap

        #expect(model.saveProgress?.kind == .saveProgress)
        #expect(factory.made == 1)
        #expect(model.topLayer == .saveProgressSheet)
    }

    @Test func account_neverGetsTheSaveProgressSheet() {
        let (model, _) = model(FakeSessionSource.google)

        model.openSaveProgress()

        #expect(model.saveProgress == nil)
    }

    @Test func continueWithEmail_closesTheSheet_andOpensCreateAccount() {
        let (model, _) = model(FakeSessionSource.guest)
        model.openSaveProgress()

        model.continueWithEmail()

        #expect(model.saveProgress == nil)
        #expect(model.authCover?.kind == .createAccount)
        #expect(model.topLayer == .authCover)
    }

    @Test func emailInUse_replacesCreateAccountWithSignIn() {
        let (model, _) = model(FakeSessionSource.guest)
        model.openSaveProgress()
        model.continueWithEmail()

        model.goToSignIn(email: "sam@example.test")

        #expect(model.authCover?.kind == .signIn(email: "sam@example.test"))
        #expect(factory.made == 3) // sheet, Create account, Sign in: each starts with an empty form
    }

    @Test func close_closesOnlyThatScreen() throws {
        let (model, _) = model(FakeSessionSource.guest)
        model.openSaveProgress()
        model.continueWithEmail()
        let cover = try #require(model.authCover)

        model.close(cover)

        #expect(model.authCover == nil)
        #expect(model.topLayer == .root)
    }

    @Test func signingOut_closesEverythingOnTop() async {
        let (model, source) = model(FakeSessionSource.guest)
        let observing = Task { await model.observe() }
        model.openSaveProgress()
        model.continueWithEmail()

        source.emit(SessionStateWelcome.shared)
        await waitUntil { model.screen == .welcome }

        #expect(model.authCover == nil)
        #expect(model.saveProgress == nil)
        observing.cancel()
    }

    @Test func signingBackIn_opensToday() async {
        let (model, source) = model(FakeSessionSource.google)
        let observing = Task { await model.observe() }
        model.selectedTab = .profile

        source.emit(SessionStateWelcome.shared)
        await waitUntil { model.screen == .welcome }
        source.emit(FakeSessionSource.google)
        await waitUntil { model.screen != .welcome }

        #expect(model.selectedTab == .today)
        observing.cancel()
    }

    @Test func linkingTheGuest_keepsTheTab() async {
        let (model, source) = model(FakeSessionSource.guest)
        let observing = Task { await model.observe() }
        model.selectedTab = .profile

        source.emit(FakeSessionSource.google)
        await waitUntil { !model.companionLocked }

        #expect(model.selectedTab == .profile)
        observing.cancel()
    }

    @Test func signOut_asksTheSession() async {
        let (model, source) = model(FakeSessionSource.guest)

        model.signOut()
        await waitUntil { source.signOutCount == 1 }

        #expect(source.signOutCount == 1)
    }

    @Test func comingBack_retriesThePendingSignIn() {
        let (model, source) = model(FakeSessionSource.guest)

        model.sceneBecameActive()

        #expect(source.retryCount == 1)
    }

    // MARK: - Companion tab gate

    /// Binding's closures are @Sendable; the tests run on the main actor only, so the box is safe.
    private final class Box<Value>: @unchecked Sendable {
        var value: Value
        init(_ value: Value) {
            self.value = value
        }
    }

    @Test func lockedCompanionTap_offersSaveProgress_andKeepsTheTab() {
        let selected = Box(AppTab.today)
        let offered = Box(0)
        let binding = TabSelection.binding(
            Binding(get: { selected.value }, set: { selected.value = $0 }),
            companionLocked: true,
            onCompanionLocked: { offered.value += 1 }
        )

        binding.wrappedValue = .companion
        #expect(selected.value == .today)
        #expect(offered.value == 1)

        binding.wrappedValue = .profile
        #expect(selected.value == .profile)
    }

    @Test func unlockedCompanion_opensNormally() {
        let selected = Box(AppTab.today)
        let binding = TabSelection.binding(
            Binding(get: { selected.value }, set: { selected.value = $0 }),
            companionLocked: false,
            onCompanionLocked: { Issue.record("an account is never offered save-progress") }
        )

        binding.wrappedValue = .companion

        #expect(selected.value == .companion)
    }
}
