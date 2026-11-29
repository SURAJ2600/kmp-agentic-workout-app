// RootModel (M06): Sign out backs up first (D1: "Backing up…", then the "not backed up" dialog), the ownership
// sheet's "Sign in as a@x.com" (D3) and the scene phase reaching sync.
import Shared
import Testing
@testable import YeahBuddy

@MainActor
struct RootModelSyncTests {
    private func model(_ state: SessionState) -> (RootModel, FakeSessionSource) {
        let source = FakeSessionSource(state)
        let model = RootModel(
            session: source,
            showUid: false,
            makeAuthModel: { AuthModel(store: FakeAuthSource()) },
            makeConsentModel: { ConsentModel(store: FakeConsentSource()) }
        )
        return (model, source)
    }

    // MARK: - M06: sign out backs up first (D1)

    @Test func signOut_backedUp_signsOutAfterTheCheck() async {
        let (model, source) = model(FakeSessionSource.google)

        model.signOut()
        #expect(model.signOutStep == .backingUp) // "Backing up…" at once
        await waitUntil { source.signOutCount == 1 }
        await waitUntil { model.signOutStep == .idle }

        #expect(source.checkCount == 1)
        #expect(model.signOutStep == .idle)
    }

    @Test func signOut_asAGuest_signsOutAtOnce_withoutABackupOrTheSpinner() async {
        let (model, source) = model(FakeSessionSource.guest)
        source.checks = [UnsyncedData(workouts: 2, changes: 4, backedUp: false)]

        model.signOut()
        #expect(model.signOutStep == .idle) // no "Backing up…": a guest has nothing to back up to
        await waitUntil { source.signOutCount == 1 }

        #expect(source.checkCount == 0)
        #expect(model.signOutStep == .idle)
    }

    @Test func signOut_notBackedUp_showsTheDialog_andKeepsTheUserSignedIn() async {
        let (model, source) = model(FakeSessionSource.google)
        let unsynced = UnsyncedData(workouts: 2, changes: 4, backedUp: false)
        source.checks = [unsynced]

        model.signOut()
        await waitUntil { model.signOutStep != .backingUp }

        #expect(model.signOutStep == .notBackedUp(unsynced))
        #expect(source.signOutCount == 0)
    }

    // MARK: - M06: a workout in progress at sign-out (the owner, 2026-11-25)

    @Test func signOut_withAWorkoutInProgress_andAllBackedUp_warnsFirst() async {
        let (model, source) = model(FakeSessionSource.google)
        source.checks = [UnsyncedData(workouts: 0, changes: 0, backedUp: true, workoutInProgress: true)]

        model.signOut()
        await waitUntil { model.signOutStep != .backingUp }

        #expect(model.signOutStep == .workoutInProgress)
        #expect(source.signOutCount == 0)
        #expect(source.finishCount == 0)
    }

    @Test func signOut_withAWorkoutInProgress_andWorkoutsNotBackedUp_showsTheUnsyncedDialog() async {
        let (model, source) = model(FakeSessionSource.google)
        let unsynced = UnsyncedData(workouts: 2, changes: 4, backedUp: false, workoutInProgress: true)
        source.checks = [unsynced]

        model.signOut()
        await waitUntil { model.signOutStep != .backingUp }

        #expect(model.signOutStep == .notBackedUp(unsynced))
    }

    @Test func finishAndSignOut_finishesThenBacksUp_thenSignsOut() async {
        let (model, source) = model(FakeSessionSource.google)
        source.checks = [UnsyncedData(workouts: 0, changes: 0, backedUp: true, workoutInProgress: true)]
        model.signOut()
        await waitUntil { model.signOutStep == .workoutInProgress }

        model.finishAndSignOut()
        await waitUntil { source.signOutCount == 1 }

        #expect(source.finishCount == 1)
        await waitUntil { model.signOutStep == .idle }
        #expect(model.signOutStep == .idle)
    }

    @Test func finishAndSignOut_offline_showsTheUnsyncedDialog() async {
        let (model, source) = model(FakeSessionSource.google)
        source.checks = [UnsyncedData(workouts: 0, changes: 0, backedUp: true, workoutInProgress: true)]
        let unsynced = UnsyncedData(workouts: 1, changes: 3, backedUp: false)
        source.afterFinish = unsynced
        model.signOut()
        await waitUntil { model.signOutStep == .workoutInProgress }

        model.finishAndSignOut()
        await waitUntil { model.signOutStep == .notBackedUp(unsynced) }

        #expect(source.signOutCount == 0)
    }

    @Test func workoutWarning_cancel_keepsTheWorkoutGoing() async {
        let (model, source) = model(FakeSessionSource.google)
        source.checks = [UnsyncedData(workouts: 0, changes: 0, backedUp: true, workoutInProgress: true)]
        model.signOut()
        await waitUntil { model.signOutStep == .workoutInProgress }

        model.cancelSignOut()
        model.finishAndSignOut() // no dialog any more: nothing happens

        #expect(model.signOutStep == .idle)
        #expect(source.finishCount == 0)
    }

    @Test func tryBackupAgain_checksAgain_andSignsOutOnceBackedUp() async {
        let (model, source) = model(FakeSessionSource.google)
        source.checks = [
            UnsyncedData(workouts: 1, changes: 1, backedUp: false),
            UnsyncedData(workouts: 0, changes: 0, backedUp: true),
        ]
        model.signOut()
        await waitUntil { model.signOutStep != .backingUp }

        model.retryBackup()
        await waitUntil { source.signOutCount == 1 }

        #expect(source.checkCount == 2)
    }

    @Test func signOutAndDelete_signsOutWithoutAnotherCheck() async {
        let (model, source) = model(FakeSessionSource.google)
        source.checks = [UnsyncedData(workouts: 2, changes: 2, backedUp: false)]
        model.signOut()
        await waitUntil { model.signOutStep != .backingUp }

        model.signOutAndDelete()
        await waitUntil { source.signOutCount == 1 }

        #expect(model.signOutStep == .idle)
        #expect(source.checkCount == 1)
    }

    @Test func cancel_closesTheDialog_andStaysSignedIn() async {
        let (model, source) = model(FakeSessionSource.google)
        source.checks = [UnsyncedData(workouts: 2, changes: 2, backedUp: false)]
        model.signOut()
        await waitUntil { model.signOutStep != .backingUp }

        model.cancelSignOut()

        #expect(model.signOutStep == .idle)
        #expect(source.signOutCount == 0)
    }

    @Test func aCancelledCheck_goesBackToIdle() async {
        let (model, source) = model(FakeSessionSource.google)
        source.checks = [nil]

        model.signOut()
        await waitUntil { model.signOutStep == .idle }

        #expect(model.signOutStep == .idle)
        #expect(source.signOutCount == 0)
    }

    @Test func dialogButtons_doNothingWithoutTheDialog() async {
        let (model, source) = model(FakeSessionSource.google)

        model.retryBackup()
        model.signOutAndDelete()
        await Task.yield()

        #expect(source.checkCount == 0)
        #expect(source.signOutCount == 0)
    }

    @Test func leavingTheApp_dropsTheDialog() async {
        let (model, source) = model(FakeSessionSource.google)
        let observing = Task { await model.observe() }
        source.checks = [UnsyncedData(workouts: 2, changes: 2, backedUp: false)]
        model.signOut()
        await waitUntil { model.signOutStep != .backingUp }

        source.emit(SessionStateNeedsSignIn(email: "sam@example.test", provider: AuthProvider.shared.GOOGLE))
        await waitUntil { model.signOutStep == .idle }

        #expect(model.signOutStep == .idle)
        observing.cancel()
    }

    // MARK: - M06: "Sign in as a@x.com" (D3)

    @Test func signInAsPrevious_opensSignInAgain_sayingWhy() async {
        let (model, source) = model(FakeSessionSource.google)
        let observing = Task { await model.observe() }
        source.afterSwitch = SessionStateNeedsSignIn(email: "a@x.com", provider: AuthProvider.shared.PASSWORD)

        model.signInAsPreviousAccount()
        await waitUntil { model.screen == .signInAgain(SignedOutAccount(email: "a@x.com", isGuest: false)) }

        #expect(source.switchCount == 1)
        #expect(model.signingInToBackUp)
        observing.cancel()
    }

    @Test func signInAsPrevious_isForgottenOnceTheScreenIsLeft() async {
        let (model, source) = model(FakeSessionSource.google)
        let observing = Task { await model.observe() }
        source.afterSwitch = SessionStateNeedsSignIn(email: "a@x.com", provider: AuthProvider.shared.PASSWORD)
        model.signInAsPreviousAccount()
        await waitUntil { model.signingInToBackUp && model.screen != .ready(Self.googleAccount) }

        source.emit(SessionStateWelcome.shared)
        await waitUntil { model.screen == .welcome }

        #expect(!model.signingInToBackUp)
        observing.cancel()
    }

    @Test func signInAsPrevious_withNoEarlierAccount_changesNothing() async {
        let (model, source) = model(FakeSessionSource.google)

        model.signInAsPreviousAccount()
        await waitUntil { !model.signingInToBackUp }

        #expect(source.switchCount == 1)
        #expect(!model.signingInToBackUp)
    }

    @Test func ownershipQuestion_closesTheAuthScreens() {
        let (model, _) = model(FakeSessionSource.guest)
        model.openSaveProgress()
        model.continueWithEmail()
        #expect(model.authCover != nil)

        model.closeAuthScreens()

        #expect(model.authCover == nil)
        #expect(model.saveProgress == nil)
    }

    // MARK: - M06: scene phase → sync

    @MainActor
    private final class FakeSceneSync: SceneSync {
        var calls: [String] = []
        func appBecameActive() {
            calls.append("active")
        }

        func appWentToBackground() {
            calls.append("background")
        }
    }

    @Test func scenePhases_reachTheSync() {
        let sceneSync = FakeSceneSync()
        let source = FakeSessionSource(FakeSessionSource.google)
        let model = RootModel(
            session: source,
            showUid: false,
            makeAuthModel: { AuthModel(store: FakeAuthSource()) },
            makeConsentModel: { ConsentModel(store: FakeConsentSource()) },
            sceneSync: sceneSync
        )

        model.sceneBecameActive()
        model.sceneWentToBackground()

        #expect(sceneSync.calls == ["active", "background"])
        #expect(source.retryCount == 1)
    }

    private static let googleAccount = Account(
        uid: "u1", isGuest: false, email: "sam@example.test", provider: AuthProvider.shared.GOOGLE
    )
}
