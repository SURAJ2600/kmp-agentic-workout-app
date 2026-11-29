// The root of the UI: nothing while the session loads, the welcome pages (with Sign in pushed on their
// NavigationStack) for a new or signed-out user, "One last step" for a new account's consents, "Please sign in
// again" when the account's session ended, the 4-tab app for a guest or an account. Over the app it presents
// the save-progress sheet and the full-screen auth screens, and in dev builds the "Emulator account" sheet. M04: a
// new user answers the onboarding questions before the app (onboardingGate). M06: the scene phase drives sync (front
// → sync now, background → queue the background refresh); over the app, Sign out's "Backing up…" and "not backed up"
// dialog, and the ownership sheet while the shared LocalDataOwner asks whose workouts these are.
// Android twin: ui/root/RootRoute.kt.
import Shared
import SwiftUI

struct RootView: View {
    @Bindable var model: RootModel
    let today: TodayModel
    /// Dev builds with the Auth emulator: the fake Google/Apple account picker. Nil otherwise.
    let emulatorPrompt: EmulatorAccountPrompt?
    /// Makes the Workouts tab's models the first time it opens; nil shows the placeholder (tests).
    var makeExercises: (@MainActor () -> ExerciseModels)?
    /// M04: onboarding instead of the app while the shared OnboardingGate says so, and the health re-consent
    /// prompt over the app; nil (tests) shows the app as it is.
    var onboardingGate: OnboardingGateModel?
    /// M10: makes the Companion tab's models the first time it opens; nil (tests) shows the placeholder.
    var makeCompanion: (@MainActor () -> CompanionModels)?
    /// M04: makes the Profile tab's model the first time it opens; nil (tests) shows only the account section.
    var makeProfileModel: (@MainActor () -> ProfileModel)?
    /// M06: the ownership sheet's model (app-wide, observed by the app); nil (tests) never shows it.
    var ownership: OwnershipModel?
    @Environment(\.scenePhase) private var scenePhase
    /// The selected tab, saved so it survives the app being killed in the background (RootModel owns the live one).
    @SceneStorage("selectedTab") private var savedTab: AppTab = .today

    var body: some View {
        content
            .task {
                model.selectedTab = savedTab
                await model.observe()
            }
            .task { await model.observeWelcomeNotice() }
            .onChange(of: model.selectedTab) { _, tab in savedTab = tab }
            .onChange(of: scenePhase) { _, phase in
                switch phase {
                case .active: model.sceneBecameActive()
                case .background: model.sceneWentToBackground()
                default: break
                }
            }
            .onChange(of: ownership?.prompt != nil) { _, asking in
                if asking {
                    model.closeAuthScreens()
                }
            }
            .emulatorAccountSheet(emulatorPrompt, isActive: model.topLayer == .root)
    }

    @ViewBuilder private var content: some View {
        switch model.screen {
        case .loading:
            Color.yb.background.ignoresSafeArea()
        case .welcome:
            NavigationStack(path: $model.welcomePath) {
                WelcomeView(
                    onGetStarted: model.getStarted,
                    onHaveAccount: model.openSignIn,
                    notice: model.welcomeNotice
                )
                .navigationDestination(for: AuthFlow.self) { flow in
                    authScreen(flow, onClose: nil)
                }
            }
            .tint(Color.yb.text)
        case .consent:
            if let consent = model.consent {
                ConsentView(model: consent)
            }
        case let .signInAgain(account):
            SignInAgainView(
                account: account,
                toBackUp: model.signingInToBackUp,
                onSignIn: { model.signInAgain() },
                onStartOver: { model.startOver() }
            )
            .overlay { ownershipSheet }
        case let .ready(account):
            AppShell(
                selection: $model.selectedTab,
                today: today,
                profile: ProfileView(
                    account: account,
                    showUid: model.showUid,
                    onSaveProgress: model.openSaveProgress,
                    onSignOut: model.signOut,
                    makeModel: makeProfileModel
                ),
                makeExercises: makeExercises,
                makeCompanion: makeCompanion,
                companionLocked: model.companionLocked,
                onCompanionLocked: model.openSaveProgress
            )
            .sheet(item: $model.saveProgress) { flow in
                SaveProgressSheet(
                    model: flow.model,
                    onDismiss: { model.close(flow) },
                    onContinueWithEmail: model.continueWithEmail
                )
                .emulatorAccountSheet(emulatorPrompt, isActive: model.topLayer == .saveProgressSheet)
            }
            .fullScreenCover(item: $model.authCover) { flow in
                NavigationStack {
                    authScreen(flow, onClose: { model.close(flow) })
                }
                .tint(Color.yb.text)
                .emulatorAccountSheet(emulatorPrompt, isActive: model.topLayer == .authCover)
            }
            .onboardingGate(onboardingGate)
            .sheet(item: unsyncedDialog) { unsynced in
                UnsyncedSignOutDialog(
                    unsynced: unsynced,
                    onRetry: { model.retryBackup() },
                    onSignOutAndDelete: { model.signOutAndDelete() },
                    onCancel: { model.cancelSignOut() }
                )
            }
            .sheet(isPresented: workoutDialog) {
                WorkoutInProgressSignOutDialog(
                    onFinishAndSignOut: { model.finishAndSignOut() },
                    onCancel: { model.cancelSignOut() }
                )
            }
            .overlay {
                if model.signOutStep == .backingUp {
                    SignOutProgress()
                }
            }
            .overlay { ownershipSheet }
        }
    }

    /// M06: whose workouts are these? Over the app, and over "Please sign in again" when "Start over" would leave
    /// another account's unsaved workouts to the next guest ([Delete them and continue] then goes on to Welcome).
    @ViewBuilder private var ownershipSheet: some View {
        if let ownership, let prompt = ownership.prompt {
            OwnershipSheet(
                prompt: prompt,
                busy: ownership.busy,
                onAddToAccount: { ownership.addToAccount() },
                onDeleteLocal: { ownership.deleteLocal(then: { model.startOver() }) },
                onSignInPrevious: { model.signInAsPreviousAccount() }
            )
        }
    }

    /// "You have a workout in progress." while Sign out shows it; swiping it away is Cancel.
    private var workoutDialog: Binding<Bool> {
        Binding(
            get: { model.signOutStep == .workoutInProgress },
            set: { shown in
                if !shown {
                    model.cancelSignOut()
                }
            }
        )
    }

    /// The "not backed up" dialog while Sign out shows it; swiping it away is Cancel.
    private var unsyncedDialog: Binding<UnsyncedData?> {
        Binding(
            get: {
                if case let .notBackedUp(unsynced) = model.signOutStep {
                    return unsynced
                }
                return nil
            },
            set: { newValue in
                if newValue == nil {
                    model.cancelSignOut()
                }
            }
        )
    }

    @ViewBuilder
    private func authScreen(_ flow: AuthFlow, onClose: (() -> Void)?) -> some View {
        switch flow.kind {
        case .createAccount:
            CreateAccountView(
                model: flow.model,
                onClose: onClose,
                onDone: { model.close(flow) },
                onGoToSignIn: { model.goToSignIn(email: $0) }
            )
        case let .signIn(email):
            SignInView(model: flow.model, initialEmail: email, onClose: onClose, onDone: { model.close(flow) })
        case .saveProgress:
            EmptyView() // shown as a sheet, never pushed
        }
    }
}
