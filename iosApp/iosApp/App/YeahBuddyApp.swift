// App entry point (@main). Starts Firebase (dev: the local Auth emulator) and Koin (the shared Kotlin DI) once with
// this build's environment, then shows the root (welcome pages or the app). The appearance follows the system
// setting unless Profile › Appearance says Dark or Light (AppearanceController sets it on the windows).
// M06: registers the background sync task (iOS requires it before launch ends) and hands the Swift network monitor
// and background scheduler to Koin, so the shared SyncScheduler can use them.
// M10: hands in Apple's on-device model (FoundationModelsBridge) and makes the Companion tab's models.
import Shared
import SwiftUI
import UserNotifications

@main
struct YeahBuddyApp: App {
    @State private var root: RootModel
    @State private var today: TodayModel
    /// The one open workout (M05), shared by every screen through the environment.
    @State private var activeWorkout: ActiveWorkoutModel
    /// Dev builds with the Auth emulator: the fake Google/Apple account picker that RootView presents. It must be
    /// kept: without it "Continue with Google/Apple" would wait for an answer forever.
    @State private var emulatorPrompt: EmulatorAccountPrompt?
    /// M04: Profile › Appearance applied to the windows, and the onboarding / health re-consent gate.
    @State private var appearance: AppearanceController
    @State private var onboardingGate: OnboardingGateModel
    /// M06: Profile › Account's backup line, and the ownership sheet (both app-wide, like the shared objects).
    @State private var syncStatus: SyncStatusModel
    @State private var ownership: OwnershipModel

    init() {
        let info = Bundle.main.infoDictionary ?? [:]
        let env = AppEnvironment.fromInfoDictionary(info)
        let firebase = FirebaseSettings.fromInfoDictionary(info)
        let firebaseConfigured = FirebaseSetup.configure(firebase)
        // Before Koin: the shared SessionStore must never see a Firebase user left over from an earlier install.
        FirstRunKeychainReset.live(firebaseConfigured: firebaseConfigured).runIfNeeded()
        // M05: the rest timer's lock-screen alert. Koin keeps it alive; it also decides how the alert shows while the
        // app is open (the centre's delegate is weak, so Koin's reference is the one that counts).
        let restAlarm = IosRestAlarm()
        UNUserNotificationCenter.current().delegate = restAlarm
        // M06: sync. The BG task handler must be registered before the app finishes launching.
        let connectivity = IosConnectivity()
        let backgroundSync = IosBackgroundSync()
        backgroundSync.register()
        let prompt = Self.startKoin(
            env: env,
            firebase: firebaseConfigured ? firebase : nil,
            platform: PlatformServices(restAlarm: restAlarm, connectivity: connectivity, backgroundSync: backgroundSync)
        )
        // Created here, after Koin starts: a property initialiser would run before init's body.
        let dependencies = IosDependencies.shared
        let profiles = IosProfileDependencies.shared
        _appearance = State(initialValue: AppearanceController(source: profiles.appearanceStore()))
        _onboardingGate = State(initialValue: OnboardingGateModel(
            source: profiles.onboardingGate(),
            makeOnboarding: {
                OnboardingModel( // a new store per onboarding run
                    store: IosProfileDependencies.shared.onboardingStore(),
                    makeHealthConsent: { Self.makeHealthConsent() }
                )
            },
            makeHealthConsent: { Self.makeHealthConsent() }
        ))
        _emulatorPrompt = State(initialValue: prompt)
        let syncScheduler = dependencies.syncScheduler()
        _syncStatus = State(initialValue: SyncStatusModel(source: syncScheduler, connectivity: connectivity))
        _ownership = State(initialValue: OwnershipModel(source: dependencies.localDataOwner()))
        _today = State(initialValue: Self.makeToday(showsServerCard: env.name == .dev))
        let activeWorkout = Self.makeActiveWorkout()
        restAlarm.onTapped = { activeWorkout.requestOpenSession() } // a tap on the rest alert opens the session
        _activeWorkout = State(initialValue: activeWorkout)
        _root = State(initialValue: RootModel(
            session: dependencies.sessionStore(),
            showUid: env.name == .dev,
            makeAuthModel: {
                AuthModel(store: IosDependencies.shared.authStore()) // a new store per auth screen
            },
            makeConsentModel: {
                ConsentModel(store: IosDependencies.shared.consentStore()) // loads the Terms/Privacy links itself
            },
            sceneSync: AppSceneSync(scheduler: syncScheduler, background: backgroundSync)
        ))
    }

    var body: some Scene {
        WindowGroup {
            RootView(
                model: root,
                today: today,
                emulatorPrompt: emulatorPrompt,
                makeExercises: {
                    // New stores when the Workouts tab first opens; the models close them when released.
                    let dependencies = IosDependencies.shared
                    return ExerciseModels(
                        list: ExerciseListModel(store: dependencies.exerciseListStore()),
                        detail: ExerciseDetailModel(store: dependencies.exerciseDetailStore()),
                        programs: ProgramListModel(store: dependencies.programListStore()),
                        programDetail: ProgramDetailModel(store: dependencies.programDetailStore())
                    )
                },
                onboardingGate: onboardingGate,
                makeCompanion: { Self.makeCompanion() },
                makeProfileModel: {
                    ProfileModel( // a new store when the Profile tab first opens
                        store: IosProfileDependencies.shared.profileStore(),
                        makeHealthConsent: { Self.makeHealthConsent() },
                        makeMemory: { MemoryModel(store: IosDependencies.shared.memoryStore()) }, // M11: one per open
                        makePrivacy: { PrivacyModel(store: IosProfileDependencies.shared.privacyStore()) }, // M17
                        makeCoach: { CompanionSetupModel(store: IosDependencies.shared.companionSetupStore()) }
                    )
                },
                ownership: ownership
            )
            .environment(activeWorkout)
            .environment(appearance)
            .environment(syncStatus)
            .task { await appearance.observe() } // System / Dark / Light on the windows
            // One task per stream (Swift 6.2.1 crashes on some task groups that mix them).
            .task { await syncStatus.observeStatus() }
            .task { await syncStatus.observeOnline() }
            .task { await ownership.observe() }
        }
    }

    /// The Swift objects shared code calls back into (Koin keeps them).
    private struct PlatformServices {
        let restAlarm: IosRestAlarm
        let connectivity: IosConnectivity
        let backgroundSync: IosBackgroundSync
        /// M10: Apple's on-device model (unavailable on phones without Apple Intelligence).
        let onDevice = FoundationModelsBridge()
    }

    /// Starts Koin; returns the dev "Emulator account" prompt when sign-in uses the Auth emulator.
    private static func startKoin(
        env: AppEnvironment,
        firebase: FirebaseSettings?,
        platform: PlatformServices
    ) -> EmulatorAccountPrompt? {
        guard let firebase else {
            // Staging/prod until M19: no sign-in, local guest. No accounts, so nothing ever syncs: the shared no-op
            // network monitor and background scheduler are enough.
            IosKoinKt.setUpKoin(env: env, restAlarm: platform.restAlarm, onDevice: platform.onDevice)
            return nil
        }
        let idp = IdpBridges.make(env: env, firebase: firebase)
        IosKoinKt.setUpKoin(
            env: env,
            auth: FirebaseAuthBridge(),
            idp: idp.bridge,
            restAlarm: platform.restAlarm,
            connectivity: platform.connectivity,
            backgroundSync: platform.backgroundSync,
            onDevice: platform.onDevice
        )
        return idp.prompt
    }

    /// The one open workout (M05): app-wide, never closed.
    @MainActor
    private static func makeToday(showsServerCard: Bool) -> TodayModel {
        TodayModel(
            store: IosDependencies.shared.todayStore(),
            showsServerCard: showsServerCard,
            history: HistoryModels( // a new store per History / workout / muscle map screen
                list: { HistoryListModel(store: IosDependencies.shared.historyStore()) },
                detail: { HistoryDetailModel(store: IosDependencies.shared.historyDetailStore()) },
                muscleMap: { MuscleMapModel(store: IosDependencies.shared.muscleMapStore()) }
            )
        )
    }

    private static func makeActiveWorkout() -> ActiveWorkoutModel {
        ActiveWorkoutModel(
            store: IosDependencies.shared.activeWorkoutStore(),
            makeExerciseSearch: {
                ExerciseListModel(store: IosDependencies.shared.exerciseListStore()) // a new store per Add/Swap sheet
            },
            makeSummary: {
                WorkoutSummaryModel(store: IosDependencies.shared.workoutSummaryStore()) // a new store per summary
            }
        )
    }

    /// M10: the Companion tab's gate (a new store when the tab first opens) and its screens' factories.
    @MainActor
    private static func makeCompanion() -> CompanionModels {
        let dependencies = IosDependencies.shared
        return CompanionModels(
            gate: CompanionGateModel(store: dependencies.companionGateStore()),
            makeSetup: { CompanionSetupModel(store: IosDependencies.shared.companionSetupStore()) },
            makeChat: { CompanionChatModel(store: IosDependencies.shared.companionChatStore()) },
            makeHealthConsent: { Self.makeHealthConsent() }
        )
    }

    /// A new store per health-consent screen (onboarding, Profile, the re-consent prompt).
    @MainActor
    private static func makeHealthConsent() -> HealthConsentModel {
        HealthConsentModel(
            store: IosProfileDependencies.shared.healthConsentStore(),
            links: IosDependencies.shared.consentStore() // only for its /v1/config policy link
        )
    }
}
