// M06 Swift models over shared sync: the Profile › Account backup line, the ownership sheet (D2 / D3) and its
// model, and the sign-out dialog title (D1). Copy: docs/plans/M06-step6-interfaces.md › Final copy.
import Foundation
import Shared
import Testing
@testable import YeahBuddy

@MainActor
final class FakeBackupStatusSource: BackupStatusSource {
    private(set) var currentBackup: BackupStatus
    private let stream: AsyncStream<BackupStatus>
    private let continuation: AsyncStream<BackupStatus>.Continuation

    init(_ status: BackupStatus = BackupStatus()) {
        currentBackup = status
        (stream, continuation) = AsyncStream.makeStream(of: BackupStatus.self)
    }

    func emit(_ status: BackupStatus) {
        currentBackup = status
        continuation.yield(status)
    }

    func observeBackup(_ onStatus: (BackupStatus) -> Void) async {
        for await status in stream {
            onStatus(status)
        }
    }
}

final class FakeOnlineSource: OnlineSource, @unchecked Sendable {
    private let stream: AsyncStream<Bool>
    private let continuation: AsyncStream<Bool>.Continuation

    init() {
        (stream, continuation) = AsyncStream.makeStream(of: Bool.self)
    }

    func emit(_ online: Bool) {
        continuation.yield(online)
    }

    func onlineUpdates() -> AsyncStream<Bool> {
        stream
    }
}

@MainActor
final class FakeOwnershipSource: OwnershipSource {
    private(set) var currentPrompt: OwnershipPrompt?
    private(set) var calls: [String] = []
    private let stream: AsyncStream<OwnershipPrompt?>
    private let continuation: AsyncStream<OwnershipPrompt?>.Continuation
    private var release: CheckedContinuation<Void, Never>?

    init(_ prompt: OwnershipPrompt? = nil) {
        currentPrompt = prompt
        (stream, continuation) = AsyncStream.makeStream(of: OwnershipPrompt?.self)
    }

    func emit(_ prompt: OwnershipPrompt?) {
        currentPrompt = prompt
        continuation.yield(prompt)
    }

    func observePrompts(_ onPrompt: (OwnershipPrompt?) -> Void) async {
        for await prompt in stream {
            onPrompt(prompt)
        }
    }

    func addToAccountAndWait() async {
        calls.append("addToAccount")
        await withCheckedContinuation { release = $0 }
    }

    func deleteLocalAndWait() async {
        calls.append("deleteLocal")
        await withCheckedContinuation { release = $0 }
    }

    /// Lets the running action finish.
    func finish() {
        release?.resume()
        release = nil
    }
}

struct BackupLineTests {
    private static let now = Date(timeIntervalSince1970: 1_800_000_000)
    private static let english = Locale(identifier: "en_US")

    private func text(_ status: BackupStatus, online: Bool = true) -> String? {
        BackupLine.text(status, online: online, now: Self.now, locale: Self.english)
    }

    @Test func lastSync_saysWhenRelatively() {
        let status = BackupStatus(lastSuccessAt: Self.now.addingTimeInterval(-5 * 60))

        #expect(text(status) == "Last backed up 5 minutes ago")
    }

    @Test func whileSyncing_saysBackingUp() {
        let status = BackupStatus(pending: 3, lastSuccessAt: Self.now, running: true)

        #expect(text(status, online: false) == "Backing up…")
    }

    @Test func waitingWhileOffline_saysSo() {
        let status = BackupStatus(pending: 2, lastSuccessAt: Self.now.addingTimeInterval(-3600))

        #expect(text(status, online: false) == "Not backed up yet — you’re offline")
    }

    @Test func offlineWithNothingWaiting_stillShowsTheLastBackup() {
        let status = BackupStatus(pending: 0, lastSuccessAt: Self.now.addingTimeInterval(-2 * 3600))

        #expect(text(status, online: false) == "Last backed up 2 hours ago")
    }

    @Test func neverSynced_andNothingOffline_hidesTheLine() {
        #expect(text(BackupStatus()) == nil)
        #expect(text(BackupStatus(), online: false) == nil)
        #expect(text(BackupStatus(pending: 4)) == nil) // online: the sync is about to run
    }

    @Test func aClockThatMovedBack_neverSaysInTheFuture() {
        let status = BackupStatus(lastSuccessAt: Self.now.addingTimeInterval(120))

        #expect(text(status) == "Last backed up just now")
    }

    @Test func underAMinute_saysJustNow() {
        #expect(text(BackupStatus(lastSuccessAt: Self.now.addingTimeInterval(-59))) == "Last backed up just now")
        #expect(text(BackupStatus(lastSuccessAt: Self.now)) == "Last backed up just now")
        #expect(text(BackupStatus(lastSuccessAt: Self.now.addingTimeInterval(-60))) == "Last backed up 1 minute ago")
    }

    @Test func kotlinStatus_becomesSwiftValues() {
        let status = BackupStatus(SyncStatus(
            pending: 7,
            lastSuccessAt: KotlinInstant.companion.fromEpochMilliseconds(epochMilliseconds: 1_800_000_000_500),
            running: true
        ))

        #expect(status == BackupStatus(
            pending: 7, lastSuccessAt: Date(timeIntervalSince1970: 1_800_000_000.5), running: true
        ))
    }
}

@MainActor
struct SyncStatusModelTests {
    @Test func followsTheSchedulerAndTheNetwork() async {
        let source = FakeBackupStatusSource()
        let online = FakeOnlineSource()
        let model = SyncStatusModel(source: source, connectivity: online)
        let statuses = Task { await model.observeStatus() }
        let network = Task { await model.observeOnline() }
        #expect(model.backupLine(now: Date()) == nil)

        source.emit(BackupStatus(pending: 1))
        online.emit(false)
        await waitUntil { !model.online && model.status.pending == 1 }

        #expect(model.backupLine(now: Date()) == "Not backed up yet — you’re offline")
        statuses.cancel()
        network.cancel()
    }
}

@MainActor
struct OwnershipTests {
    @Test func guestData_asksToAddTheWorkouts() {
        #expect(OwnershipPrompt.guestData(workouts: 3, accountEmail: "sam@mail.com").title
            == "Add 3 workouts from this phone to sam@mail.com?")
        #expect(OwnershipPrompt.guestData(workouts: 1, accountEmail: "sam@mail.com").title
            == "Add 1 workout from this phone to sam@mail.com?")
        #expect(OwnershipPrompt.guestData(workouts: 2, accountEmail: nil).title
            == "Add 2 workouts from this phone to your account?")
    }

    @Test func guestData_withNoWorkouts_asksToAddThisPhonesData() {
        #expect(OwnershipPrompt.guestData(workouts: 0, accountEmail: "sam@mail.com").title
            == "Add this phone’s data to sam@mail.com?")
        #expect(OwnershipPrompt.guestData(workouts: 0, accountEmail: nil).title
            == "Add this phone’s data to your account?")
    }

    @Test func otherAccount_saysWhoseWorkoutsArentBackedUp() {
        let prompt = OwnershipPrompt.otherAccount(unsyncedWorkouts: 2, previousEmail: "a@x.com")

        #expect(prompt.title == "2 workouts from a@x.com aren’t backed up.")
        #expect(prompt.previousEmail == "a@x.com")
        #expect(OwnershipPrompt.otherAccount(unsyncedWorkouts: 1, previousEmail: "a@x.com").title
            == "1 workout from a@x.com isn’t backed up.")
        #expect(OwnershipPrompt.otherAccount(unsyncedWorkouts: 0, previousEmail: "a@x.com").title
            == "Some changes from a@x.com aren’t backed up.")
        #expect(OwnershipPrompt.otherAccount(unsyncedWorkouts: 2, previousEmail: nil).title
            == "2 workouts from another account aren’t backed up.")
    }

    @Test func guestData_hasNoEarlierAccount() {
        #expect(OwnershipPrompt.guestData(workouts: 3, accountEmail: "sam@mail.com").previousEmail == nil)
    }

    @Test func kotlinConflicts_becomePrompts() {
        #expect(OwnershipPrompt(OwnershipConflictGuestData(workouts: 3, accountEmail: "sam@mail.com"))
            == .guestData(workouts: 3, accountEmail: "sam@mail.com"))
        #expect(OwnershipPrompt(OwnershipConflictOtherAccount(unsyncedWorkouts: 2, previousEmail: nil))
            == .otherAccount(unsyncedWorkouts: 2, previousEmail: nil))
    }

    @Test func model_showsTheSourcesPrompt_untilItClears() async {
        let source = FakeOwnershipSource(.guestData(workouts: 3, accountEmail: "sam@mail.com"))
        let model = OwnershipModel(source: source)
        let observing = Task { await model.observe() }
        #expect(model.prompt == .guestData(workouts: 3, accountEmail: "sam@mail.com"))

        source.emit(nil)
        await waitUntil { model.prompt == nil }

        #expect(model.prompt == nil)
        observing.cancel()
    }

    @Test func addToAccount_runsOnce_whileBusy() async {
        let source = FakeOwnershipSource(.guestData(workouts: 3, accountEmail: "sam@mail.com"))
        let model = OwnershipModel(source: source)

        model.addToAccount()
        await waitUntil { source.calls.count == 1 }
        model.addToAccount() // a second tap while it runs
        model.deleteLocal()

        #expect(model.busy)
        #expect(source.calls == ["addToAccount"])
        source.finish()
        await waitUntil { !model.busy }
        #expect(!model.busy)
    }

    @Test func deleteLocal_asksTheSource() async {
        let source = FakeOwnershipSource(.otherAccount(unsyncedWorkouts: 2, previousEmail: "a@x.com"))
        let model = OwnershipModel(source: source)

        model.deleteLocal()
        await waitUntil { source.calls == ["deleteLocal"] }

        #expect(source.calls == ["deleteLocal"])
        source.finish()
    }

    @Test func deleteLocal_thenGoesOn_onlyOnceTheWorkoutsAreGone() async {
        let source = FakeOwnershipSource(.otherAccount(unsyncedWorkouts: 2, previousEmail: "a@x.com"))
        let model = OwnershipModel(source: source)
        var startedOver = false

        model.deleteLocal(then: { startedOver = true })
        await waitUntil { source.calls == ["deleteLocal"] }
        #expect(!startedOver) // still deleting

        source.finish()
        await waitUntil { startedOver }
        #expect(startedOver)
    }
}

struct SignOutDialogTextTests {
    @Test func title_countsTheWorkouts() {
        #expect(UnsyncedData(workouts: 2, changes: 9, backedUp: false).title == "2 workouts aren’t backed up yet.")
        #expect(UnsyncedData(workouts: 1, changes: 1, backedUp: false).title == "1 workout isn’t backed up yet.")
    }

    @Test func aWorkoutInProgress_addsALineToTheUnsyncedDialog() {
        #expect(UnsyncedData(workouts: 2, changes: 9, backedUp: false, workoutInProgress: true).finishesWorkoutLine
            == "Your workout in progress will be finished first.")
        #expect(UnsyncedData(workouts: 2, changes: 9, backedUp: false).finishesWorkoutLine == nil)
    }

    @Test func onlyOtherChanges_saySomeChanges() {
        #expect(UnsyncedData(workouts: 0, changes: 3, backedUp: false).title == "Some changes aren’t backed up yet.")
    }

    @Test func signInAgain_fromTheOwnershipSheet_saysWhy() {
        let account = SignedOutAccount(email: "a@x.com", isGuest: false)

        let backUp = SignInAgainView(account: account, toBackUp: true, onSignIn: {}, onStartOver: {})
        let ended = SignInAgainView(account: account, onSignIn: {}, onStartOver: {})

        #expect(String(localized: backUp.title) == "Sign in as a@x.com to back up your workouts")
        #expect(backUp.backUpEmail == "a@x.com")
        #expect(String(localized: ended.title) == "Signed out")
        #expect(ended.backUpEmail == nil)
    }

    @Test func signInAgain_withoutAnEmail_keepsTheUsualTitle() {
        let view = SignInAgainView(
            account: SignedOutAccount(email: nil, isGuest: false), toBackUp: true, onSignIn: {}, onStartOver: {}
        )

        #expect(String(localized: view.title) == "Signed out")
    }
}
