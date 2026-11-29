// The root of the UI, as state: who is using the app (the shared SessionStore: Loading → Welcome → Ready, with
// NeedsConsent for a new account's "One last step" and NeedsSignIn for "Please sign in again") and which auth
// screen is open on top. Welcome pushes Sign in onto its NavigationStack; in the app, the save-progress sheet
// and one full-screen auth screen (Create account or Sign in) are presented over the tabs.
// Each auth screen gets a fresh AuthModel (an empty form) and drops it when it closes.
// Android twin: androidApp ui/root/RootRoute.kt + RootViewModel.kt.
import Foundation
import Observation
import Shared

/// What RootModel needs from the session. The Kotlin SessionStore conforms below; tests use a Swift fake.
@MainActor
protocol SessionSource: AnyObject {
    var currentState: SessionState { get }
    func observeStates(_ onState: (SessionState) -> Void) async
    func getStarted()
    func retry()
    /// Device record → Firebase sign-out → local data; the session then goes back to Welcome.
    func signOutAndWait() async
    /// Leaves "Please sign in again" for the welcome pages.
    func startOverAndWait() async
    /// M06 (D1) "Sign out": one backup try, then what is still only on this phone; nil when cancelled.
    func signOutCheckResult() async -> UnsyncedData?
    /// M06 "You have a workout in progress." › [Finish and sign out]: finishes it, then the same check; nil when
    /// cancelled.
    func finishWorkoutAndCheckResult() async -> UnsyncedData?
    /// M06 (D3) the ownership sheet's "Sign in as a@x.com": "Please sign in again" for that earlier account.
    func switchToPreviousAccountAndWait() async
    /// M17: "This account is being deleted. It'll be gone by …" for the welcome pages (shown once); nil = none.
    var currentWelcomeNotice: String? { get }
    func observeWelcomeNotice(_ onNotice: (String?) -> Void) async
    /// Leaving the welcome pages (Get started, Skip or Sign in): the notice was seen.
    func dismissWelcomeNotice()
}

/// What RootModel tells the shared sync about the app's scene (the shared SyncScheduler + IosBackgroundSync in the
/// app; nil in tests that don't care).
@MainActor
protocol SceneSync: AnyObject {
    /// scenePhase .active: sync now (SyncScheduler.onForeground).
    func appBecameActive()
    /// scenePhase .background: queue the next background refresh.
    func appWentToBackground()
}

/// Carries a non-Sendable Kotlin object into a nonisolated `async` call that SKIE generated.
struct UncheckedSendable<Value>: @unchecked Sendable {
    let value: Value
    init(_ value: Value) {
        self.value = value
    }
}

/// What the root shows.
enum RootScreen: Equatable {
    case loading
    case welcome
    /// "One last step" (RootModel.consent holds its model).
    case consent
    /// "Please sign in again".
    case signInAgain(SignedOutAccount)
    case ready(Account)
}

/// The account whose session ended, from SessionState.NeedsSignIn.
struct SignedOutAccount: Equatable {
    /// Filled into Sign in; nil when unknown.
    let email: String?
    /// A guest can't sign in again, only start over.
    let isGuest: Bool
}

/// The signed-in user (or guest), from SessionState.Ready.
struct Account: Equatable {
    /// Firebase UID; nil for a local (offline) guest whose Firebase guest isn't created yet.
    let uid: String?
    let isGuest: Bool
    let email: String?
    /// One of the shared AuthProvider values ("anonymous", "google", "apple", "password").
    let provider: String
}

/// One open auth screen with its own model. Hashable by identity, so it can sit in a NavigationStack path.
final class AuthFlow: Hashable, Identifiable {
    enum Kind: Equatable {
        case saveProgress
        case createAccount
        case signIn(email: String)
    }

    let kind: Kind
    let model: AuthModel

    init(kind: Kind, model: AuthModel) {
        self.kind = kind
        self.model = model
    }

    static func == (lhs: AuthFlow, rhs: AuthFlow) -> Bool {
        lhs === rhs
    }

    func hash(into hasher: inout Hasher) {
        hasher.combine(ObjectIdentifier(self))
    }
}

/// Which presentation layer is on top, so the dev "Emulator account" sheet is presented from there (SwiftUI can
/// only present one sheet per view, and a sheet over a sheet must come from the top one).
enum PresentationLayer: Equatable {
    case root, saveProgressSheet, authCover
}

@MainActor
@Observable
final class RootModel {
    private(set) var session: SessionState
    /// Welcome's NavigationStack path (Sign in).
    var welcomePath: [AuthFlow] = []
    /// The save-progress sheet (app only).
    var saveProgress: AuthFlow?
    /// The full-screen auth screen over the app (Create account, or Sign in after "email already has an account").
    var authCover: AuthFlow?
    /// Dev builds only: the Firebase UID row in Profile › Account (E2E reads it).
    let showUid: Bool
    /// The app's selected tab. Signing out resets it, so the next sign-in (or "Get started") opens on Today, as on
    /// Android. RootView saves it with @SceneStorage so it survives the app being killed in the background.
    var selectedTab: AppTab = .today
    /// "One last step"'s model while the session is NeedsConsent (fresh ticks for each account), nil otherwise.
    private(set) var consent: ConsentModel?
    /// M06: Sign out's backup check and the "not backed up" dialog.
    private(set) var signOutStep: SignOutStep = .idle
    /// M06: "Please sign in again" was opened by the ownership sheet's "Sign in as a@x.com": it then says why.
    private(set) var signingInToBackUp = false
    /// M17: the one-time banner on the welcome pages after the account was deleted (or found being deleted).
    private(set) var welcomeNotice: String?

    @ObservationIgnored private let source: any SessionSource
    @ObservationIgnored private let makeAuthModel: @MainActor () -> AuthModel
    @ObservationIgnored private let makeConsentModel: @MainActor () -> ConsentModel
    @ObservationIgnored private let sceneSync: (any SceneSync)?

    init(
        session: any SessionSource,
        showUid: Bool,
        makeAuthModel: @escaping @MainActor () -> AuthModel,
        makeConsentModel: @escaping @MainActor () -> ConsentModel,
        sceneSync: (any SceneSync)? = nil
    ) {
        source = session
        self.showUid = showUid
        self.sceneSync = sceneSync
        self.makeAuthModel = makeAuthModel
        self.makeConsentModel = makeConsentModel
        self.session = session.currentState
        welcomeNotice = session.currentWelcomeNotice
        syncConsent()
    }

    var screen: RootScreen {
        switch onEnum(of: session) {
        case .loading: .loading
        case .welcome: .welcome
        case .needsConsent: .consent
        case let .needsSignIn(needs): .signInAgain(SignedOutAccount(email: needs.email, isGuest: needs.isGuest))
        case let .ready(ready):
            .ready(Account(uid: ready.uid, isGuest: ready.isGuest, email: ready.email, provider: ready.provider))
        }
    }

    /// A guest can't open Companion yet: tapping it offers to save their progress instead.
    var companionLocked: Bool {
        if case let .ready(account) = screen {
            return account.isGuest
        }
        return false
    }

    var topLayer: PresentationLayer {
        if authCover != nil {
            return .authCover
        }
        return saveProgress != nil ? .saveProgressSheet : .root
    }

    /// Runs for as long as the root is on screen (`.task`).
    func observe() async {
        await source.observeStates { apply($0) }
    }

    /// A separate `.task` (one stream per task: Swift 6.2.1 crashes on some task groups).
    func observeWelcomeNotice() async {
        await source.observeWelcomeNotice { welcomeNotice = $0 }
    }

    // MARK: - Session

    /// "Get started" or "Skip": open the app as a guest right away.
    func getStarted() {
        source.dismissWelcomeNotice()
        source.getStarted()
    }

    /// The app came back to the foreground: finish a guest sign-in or server sync that failed offline, and sync.
    func sceneBecameActive() {
        source.retry()
        sceneSync?.appBecameActive()
    }

    func sceneWentToBackground() {
        sceneSync?.appWentToBackground()
    }

    /// Sign out (after "Sign out?"): back up first ("Backing up…"); everything backed up → signed out (the phone's
    /// workouts are removed, they're on the server); otherwise the "not backed up" dialog. A guest can't sign in
    /// again, so nothing is backed up: the "Sign out?" warning was enough, it signs out at once.
    func signOut() {
        guard signOutStep == .idle else { return }
        if case let .ready(account) = screen, account.isGuest {
            Task { await source.signOutAndWait() }
            return
        }
        checkThenSignOut()
    }

    /// The dialog's "Try backup again".
    func retryBackup() {
        guard case .notBackedUp = signOutStep else { return }
        checkThenSignOut()
    }

    /// The dialog's "Sign out and delete": signs out and removes what isn't backed up.
    func signOutAndDelete() {
        guard case .notBackedUp = signOutStep else { return }
        signOutStep = .idle
        Task { await source.signOutAndWait() }
    }

    /// Either dialog's "Cancel" (or swiping it away): still signed in, nothing deleted, the workout goes on.
    func cancelSignOut() {
        switch signOutStep {
        case .notBackedUp, .workoutInProgress: signOutStep = .idle
        case .idle, .backingUp: break
        }
    }

    /// "You have a workout in progress." › [Finish and sign out]: finish it, back up once more, then sign out or
    /// show what would be lost.
    func finishAndSignOut() {
        guard signOutStep == .workoutInProgress else { return }
        signOutStep = .backingUp
        Task { await signOutIfBackedUp(source.finishWorkoutAndCheckResult()) }
    }

    private func checkThenSignOut() {
        signOutStep = .backingUp
        Task { await signOutIfBackedUp(source.signOutCheckResult()) }
    }

    /// What a check said: not backed up → that dialog; a workout in progress → its warning; otherwise sign out.
    private func signOutIfBackedUp(_ unsynced: UnsyncedData?) async {
        guard let unsynced else {
            signOutStep = .idle
            return
        }
        if !unsynced.backedUp {
            signOutStep = .notBackedUp(unsynced)
        } else if unsynced.workoutInProgress {
            signOutStep = .workoutInProgress
        } else {
            await source.signOutAndWait()
            signOutStep = .idle
        }
    }

    /// The ownership sheet's "Sign in as a@x.com" (D3): this account signs out keeping the workouts, and "Please
    /// sign in again" opens for the earlier account (titled "Sign in as a@x.com to back up your workouts").
    func signInAsPreviousAccount() {
        signingInToBackUp = true
        Task {
            await source.switchToPreviousAccountAndWait()
            // The source's own state (this model's copy arrives a moment later, through observe()).
            if !(source.currentState is SessionStateNeedsSignIn) {
                signingInToBackUp = false // nothing to switch back to: the app stays as it was
            }
        }
    }

    /// The ownership sheet appeared: the sign-in that led to it is done, so nothing may stay over it.
    func closeAuthScreens() {
        saveProgress = nil
        authCover = nil
    }

    /// "Please sign in again" › Start over: the welcome pages.
    func startOver() {
        Task { await source.startOverAndWait() }
    }

    /// "Please sign in again" › Sign in: the welcome pages with Sign in open on them, the email filled in.
    func signInAgain() {
        guard case let .signInAgain(account) = screen else { return }
        Task {
            await source.startOverAndWait()
            welcomePath = [AuthFlow(kind: .signIn(email: account.email ?? ""), model: makeAuthModel())]
        }
    }

    // MARK: - Auth screens

    /// Welcome's "I already have an account".
    func openSignIn() {
        source.dismissWelcomeNotice()
        welcomePath = [AuthFlow(kind: .signIn(email: ""), model: makeAuthModel())]
    }

    /// Profile's "Save your progress", or a guest tapping Companion.
    func openSaveProgress() {
        guard companionLocked, saveProgress == nil else { return }
        saveProgress = AuthFlow(kind: .saveProgress, model: makeAuthModel())
    }

    /// The sheet's "Continue with email": close the sheet, open Create account.
    func continueWithEmail() {
        saveProgress = nil
        authCover = AuthFlow(kind: .createAccount, model: makeAuthModel())
    }

    /// Create account found that the email has an account: Sign in with it filled in (replaces Create account).
    func goToSignIn(email: String) {
        authCover = AuthFlow(kind: .signIn(email: email), model: makeAuthModel())
    }

    /// Back / Not now / swipe down, or the flow finished (signed in or linked).
    func close(_ flow: AuthFlow) {
        if saveProgress === flow {
            saveProgress = nil
        }
        if authCover === flow {
            authCover = nil
        }
        welcomePath.removeAll { $0 === flow }
    }

    private func apply(_ newState: SessionState) {
        session = newState
        syncConsent()
        if case .ready = screen {} else {
            signOutStep = .idle // left the app: no backup spinner or dialog to come back to
        }
        if case .signInAgain = screen {} else {
            signingInToBackUp = false
        }
        switch screen {
        case .loading: break
        case .welcome, .signInAgain:
            // Signed out: nothing from the app may stay on top, and whoever signs in next starts on Today.
            saveProgress = nil
            authCover = nil
            selectedTab = .today
        case .consent:
            // A new account: the screen that linked or signed it in is done (it may not have closed itself, as
            // the app's views went away under it), so nothing reappears once the consents are given. The app then
            // opens on Today, as on Android.
            welcomePath = []
            saveProgress = nil
            authCover = nil
            selectedTab = .today
        case .ready:
            welcomePath = [] // signed in from Welcome's Sign in
        }
    }

    private func syncConsent() {
        if screen == .consent {
            if consent == nil {
                consent = makeConsentModel()
            }
        } else {
            consent = nil
        }
    }
}
