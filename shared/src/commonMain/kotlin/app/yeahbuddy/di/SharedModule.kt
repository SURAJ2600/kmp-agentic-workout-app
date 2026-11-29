// Koin dependency graph for the shared code. Apps call `sharedModules(env, authModule)` once at startup with their
// AppEnvironment (dev / staging / prod values) and their Firebase adapter. Platform-specific pieces (HTTP engine,
// SQLite driver, settings, secure store, device info) come from `platformModule` (expect/actual).
package app.yeahbuddy.di

import app.cash.sqldelight.coroutines.asFlow
import app.cash.sqldelight.coroutines.mapToOne
import app.yeahbuddy.account.AccountDeletingSignal
import app.yeahbuddy.account.AccountRepository
import app.yeahbuddy.account.ApiAccountRepository
import app.yeahbuddy.ai.AiRouter
import app.yeahbuddy.ai.OnDeviceEngine
import app.yeahbuddy.ai.OnDeviceModel
import app.yeahbuddy.ai.UnavailableOnDeviceEngine
import app.yeahbuddy.auth.AuthGateway
import app.yeahbuddy.auth.AuthStore
import app.yeahbuddy.auth.ConsentStore
import app.yeahbuddy.auth.IdpCredentialSource
import app.yeahbuddy.auth.TokenProvider
import app.yeahbuddy.auth.UnavailableAuthGateway
import app.yeahbuddy.auth.UnavailableIdpCredentialSource
import app.yeahbuddy.catalog.CatalogAccess
import app.yeahbuddy.catalog.CatalogRepository
import app.yeahbuddy.catalog.ExerciseDetailStore
import app.yeahbuddy.catalog.ExerciseListStore
import app.yeahbuddy.catalog.MediaUrlResolver
import app.yeahbuddy.companion.CompanionCardStarts
import app.yeahbuddy.companion.CompanionChatStore
import app.yeahbuddy.companion.CompanionGateStore
import app.yeahbuddy.companion.CompanionRepository
import app.yeahbuddy.companion.CompanionSetupStore
import app.yeahbuddy.companion.PlanWeights
import app.yeahbuddy.companion.ProgressionPlanWeights
import app.yeahbuddy.config.AppEnvironment
import app.yeahbuddy.config.BaseUrlProvider
import app.yeahbuddy.config.BaseUrlResolver
import app.yeahbuddy.config.NoRemoteConfig
import app.yeahbuddy.config.RemoteConfigSource
import app.yeahbuddy.core.IdGenerator
import app.yeahbuddy.core.UuidV7IdGenerator
import app.yeahbuddy.crash.CrashReporter
import app.yeahbuddy.crash.SentryCrashReporter
import app.yeahbuddy.db.YeahBuddyDatabase
import app.yeahbuddy.history.HistoryDetailStore
import app.yeahbuddy.history.HistoryRepository
import app.yeahbuddy.history.HistoryStore
import app.yeahbuddy.history.MuscleMapStore
import app.yeahbuddy.memory.MemoryRepository
import app.yeahbuddy.memory.MemoryStore
import app.yeahbuddy.model.account.Platform
import app.yeahbuddy.network.ApiClient
import app.yeahbuddy.network.ClientHeaders
import app.yeahbuddy.onboarding.OnboardingGate
import app.yeahbuddy.onboarding.OnboardingStore
import app.yeahbuddy.platform.AssumeOnline
import app.yeahbuddy.platform.BackgroundSync
import app.yeahbuddy.platform.Connectivity
import app.yeahbuddy.platform.CurrentYear
import app.yeahbuddy.platform.DeviceInfo
import app.yeahbuddy.platform.LocalCalendar
import app.yeahbuddy.platform.NoBackgroundSync
import app.yeahbuddy.platform.NoopRestAlarm
import app.yeahbuddy.platform.RestAlarm
import app.yeahbuddy.platform.SystemCurrentYear
import app.yeahbuddy.platform.SystemZone
import app.yeahbuddy.platform.ZoneSource
import app.yeahbuddy.privacy.ExportFileSaver
import app.yeahbuddy.privacy.PickerExportFileSaver
import app.yeahbuddy.privacy.PrivacyRepository
import app.yeahbuddy.privacy.PrivacyStore
import app.yeahbuddy.profile.HealthConsentStore
import app.yeahbuddy.profile.ProfileRepository
import app.yeahbuddy.profile.ProfileStore
import app.yeahbuddy.program.ProgramDetailStore
import app.yeahbuddy.program.ProgramListStore
import app.yeahbuddy.program.ProgramRepository
import app.yeahbuddy.repository.ApiConfigRepository
import app.yeahbuddy.repository.ConfigRepository
import app.yeahbuddy.security.InstallIdProvider
import app.yeahbuddy.session.LocalTrainingData
import app.yeahbuddy.session.OpenWorkout
import app.yeahbuddy.session.SessionState
import app.yeahbuddy.session.SessionStore
import app.yeahbuddy.session.SessionSyncHook
import app.yeahbuddy.settings.AppSettings
import app.yeahbuddy.settings.AppearanceStore
import app.yeahbuddy.startup.AppStartup
import app.yeahbuddy.sync.LocalDataOwner
import app.yeahbuddy.sync.LocalSyncProgress
import app.yeahbuddy.sync.SyncEngine
import app.yeahbuddy.sync.SyncGate
import app.yeahbuddy.sync.SyncNudge
import app.yeahbuddy.sync.SyncRunner
import app.yeahbuddy.sync.SyncScheduler
import app.yeahbuddy.sync.SyncSessionHook
import app.yeahbuddy.today.TodayStore
import app.yeahbuddy.units.BodyWeightSource
import app.yeahbuddy.units.UnitsSource
import app.yeahbuddy.workout.ActiveWorkoutStore
import app.yeahbuddy.workout.CompanionStartListener
import app.yeahbuddy.workout.WorkoutPrefs
import app.yeahbuddy.workout.WorkoutRepository
import app.yeahbuddy.workout.WorkoutSummaryStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import org.koin.core.module.Module
import org.koin.core.qualifier.named
import org.koin.core.scope.Scope
import org.koin.dsl.bind
import org.koin.dsl.binds
import org.koin.dsl.module
import kotlin.time.Clock

/**
 * Provides `HttpClientEngine`, `SqlDriver`, `Settings`, `SecureStore`, `DeviceInfo` and `CatalogSnapshotSource` for the
 * current platform.
 */
internal expect val platformModule: Module

/**
 * Sign-in for builds without a Firebase adapter (staging/prod until M19, tests): nobody can sign in and the app
 * runs as a local guest. Each app passes its own module with an `AuthGateway` and an `IdpCredentialSource`.
 */
val unavailableAuthModule: Module = module {
    single<AuthGateway> { UnavailableAuthGateway }
    single<IdpCredentialSource> { UnavailableIdpCredentialSource }
}

fun sharedModules(env: AppEnvironment, authModule: Module = unavailableAuthModule): List<Module> = listOf(
    platformModule,
    authModule,
    workoutModule, // M05
    syncModule, // M06
    todayModule, // M07
    companionModule, // M10
    onDeviceModule, // M10
    module {
        single { env }
        single<CrashReporter> { SentryCrashReporter(environment = get()) }
        single<RemoteConfigSource> { NoRemoteConfig } // Firebase Remote Config arrives with a Firebase project
        single<BaseUrlProvider> { BaseUrlResolver(environment = get(), remoteConfig = get(), settings = get()) }
        single<TokenProvider> { get<AuthGateway>() }
        single {
            ApiClient(
                engine = get(),
                baseUrl = get(),
                tokens = get(),
                clientHeaders = ClientHeaders(platform = get<DeviceInfo>().platform, appVersion = env.appVersion),
                accountDeleting = get(),
            )
        }
        single { AccountDeletingSignal() } // M17: a 401 `account_deleting` from any call ends the session
        single { YeahBuddyDatabase(driver = get()) }
        single { AppSettings(settings = get()) }
        single { InstallIdProvider(secureStore = get()) }
        // Time and ids are injected so logic never calls Clock.System / random directly (tests pass fakes).
        // Instants are always UTC; only the UI formats them in the user's time zone.
        single<Clock> { Clock.System }
        single<IdGenerator> { UuidV7IdGenerator }
        single<ConfigRepository> { ApiConfigRepository(api = get()) }
        single<AccountRepository> { accountRepository() }
        // One session for the whole app; one AuthStore per auth screen, one ConsentStore per consent screen.
        single { sessionStore() }
        factory { AuthStore(auth = get(), idp = get(), session = get()) }
        factory { ConsentStore(session = get(), config = get()) }
        // Exercise library (M03): one catalog for the app; a new Store per grid / detail pane.
        single { MediaUrlResolver(apiBaseUrl = get()) }
        // GET /v1/catalog needs an account with a uid; a local guest browses the bundled catalog only.
        single { CatalogAccess { (get<SessionStore>().state.value as? SessionState.Ready)?.uid != null } }
        single {
            CatalogRepository(
                db = get(),
                api = get(),
                snapshot = get(),
                access = get(),
                media = get(),
                crash = get(),
            )
        }
        factory { ExerciseListStore(repo = get()) }
        factory { ExerciseDetailStore(repo = get(), workouts = get(), activeWorkout = get()) }
        single { AppStartup(catalog = get()) } // M07: both apps call start() once, right after Koin starts
    },
    profileModule,
    privacyModule, // M17
)

private fun Scope.accountRepository() = ApiAccountRepository(
    api = get(),
    tokens = get(),
    device = get(),
    installIds = get(),
    settings = get(),
    env = get(),
    ids = get(),
)

/**
 * afterSync: every definition bound to SessionSyncHook (M04: the profile upload; M06: sync). localData: the
 * workouts on this phone (M06: sign-out backs them up, then removes them).
 */
private fun Scope.sessionStore() = SessionStore(
    auth = get(),
    account = get(),
    settings = get(),
    secureStore = get(),
    afterSync = getAll(),
    localData = get(),
    openWorkout = get(),
    accountDeleting = get(),
    zones = get(),
)

// M05 — workout logging (its own module so the main list stays short).
private val workoutModule: Module = module {
    // Units and body weight come from the profile (M04's ProfileRepository, bound in profileModule). RestAlarm is a
    // no-op here; each app adds a module after sharedModules with its own (a later definition overrides).
    single<RestAlarm> { NoopRestAlarm }
    single { WorkoutPrefs(settings = get()) }
    // RestOverride: only the dev Android build binds one (E2E short rests).
    single {
        WorkoutRepository(
            db = get(),
            clock = get(),
            ids = get(),
            units = get(),
            bodyWeight = get(),
            restOverride = getOrNull(),
            sync = get(),
        )
    }
    // One open workout for the whole app (mini bar, session, Start buttons share it).
    single {
        ActiveWorkoutStore(
            repo = get(),
            alarm = get(),
            units = get(),
            prefs = get(),
            clock = get(),
            crash = get(),
            companionStarts = get(), // M10: the chat's plan cards
        )
    } bind OpenWorkout::class // M06: sign-out finishes the open workout first
    factory { WorkoutSummaryStore(repo = get(), units = get(), bodyWeight = get(), clock = get(), ai = get()) }
    single { ProgramRepository(db = get()) }
    factory { ProgramListStore(repo = get(), catalog = get()) }
    factory { ProgramDetailStore(repo = get(), workouts = get(), units = get()) }
}

/**
 * M07 Today dashboard and history: read-only views of the finished workouts on the phone (one repository), "now" for
 * the stats (the app clock, the phone's current zone, the locale's first weekday) and a new Store per screen.
 */
private val todayModule: Module = module {
    single { HistoryRepository(db = get(), workouts = get()) }
    single<ZoneSource> { SystemZone }
    single { LocalCalendar(clock = get(), zones = get(), weekStart = get()) }
    factory {
        TodayStore(
            config = get(),
            showServerVersion = get<AppEnvironment>().showsServerVersion,
            history = get(),
            profile = get<ProfileRepository>().snapshot,
            units = get(),
            activeWorkout = get(),
            calendar = get(),
        )
    }
    factory { HistoryStore(history = get(), units = get(), calendar = get()) }
    factory { HistoryDetailStore(history = get(), workouts = get(), activeWorkout = get(), units = get()) }
    factory { MuscleMapStore(history = get(), calendar = get()) }
}

/**
 * M10 companion chat (+ M11 memory): one repository and one plan-card listener for the app (a start confirmed after
 * the chat closed still reaches the server); a new Store per screen. The consent flush sends a consent given offline
 * before the stores ask again (a 403 from the server).
 */
private val companionModule: Module = module {
    single {
        // Looked up on first use, not now: SessionStore → ActiveWorkoutStore → CompanionCardStarts → this repository
        // is a cycle (resolving it here overflowed the stack on launch).
        val koin = getKoin()
        val session by lazy { koin.get<SessionStore>() }
        CompanionRepository(
            api = get(),
            settings = get(),
            uid = { (session.state.value as? SessionState.Ready)?.uid },
            clock = get(),
            ids = get(),
        )
    }
    single {
        CompanionCardStarts(repo = get(), scope = CoroutineScope(SupervisorJob() + Dispatchers.Default))
    } bind CompanionStartListener::class
    single<PlanWeights> { ProgressionPlanWeights(workouts = get(), units = get()) }
    factory {
        CompanionGateStore(
            repo = get(),
            session = get<SessionStore>().state,
            consent = get<ProfileRepository>().snapshot.map { it.healthConsent },
            consentFlush = consentFlush(),
        )
    }
    factory { CompanionSetupStore(repo = get()) }
    // M11 memory: one repository and one app-wide write scope; a new viewer Store per screen.
    single(named(APP_SCOPE)) { CoroutineScope(SupervisorJob() + Dispatchers.Default) }
    single { MemoryRepository(api = get()) }
    factory {
        MemoryStore(repo = get(), companion = get(), appScope = get(named(APP_SCOPE)), zones = get(), clock = get())
    }
    factory {
        CompanionChatStore(
            repo = get(),
            startPlan = get<ActiveWorkoutStore>()::startCompanionPlan,
            cardStarts = get<CompanionCardStarts>().starts,
            weights = get(),
            ids = get(),
            clock = get(),
            consentFlush = consentFlush(),
            sync = get(),
            memory = get(),
            appScope = get(named(APP_SCOPE)),
        )
    }
}

/**
 * M17 Privacy & data: one repository; a new Store per screen (so reopening it reads the export's state afresh). Each
 * app binds its own ExportFileSaver after sharedModules (Android: Downloads); the default hands the file to the screen.
 */
private val privacyModule: Module = module {
    single { PrivacyRepository(api = get(), ids = get()) }
    single<ExportFileSaver> { PickerExportFileSaver }
    factory {
        val companion = get<CompanionRepository>()
        PrivacyStore(
            session = get(),
            profiles = get(),
            repo = get(),
            saver = get(),
            appScope = get(named(APP_SCOPE)),
            ios = get<DeviceInfo>().platform == Platform.IOS,
            coachName = { companion.cachedCompanion()?.name },
            zones = get(),
            clock = get(),
        )
    }
}

/** App-wide scope for writes a closed screen must not cancel (memory edits, deletes, undo). */
private const val APP_SCOPE = "appScope"

/**
 * M10 on-device AI: no model here; the Android app adds a module with its ML Kit engine (a later definition overrides),
 * iOS hands in its Foundation Models bridge in S7b.
 */
private val onDeviceModule: Module = module {
    single<OnDeviceEngine> { UnavailableOnDeviceEngine }
    single { OnDeviceModel(engine = get()) }
    single { AiRouter(onDevice = get()) }
}

/** Uploads the signed-in user's queued profile changes (a consent given offline comes first). */
private fun Scope.consentFlush(): suspend () -> Unit {
    val session = get<SessionStore>()
    val profiles = get<ProfileRepository>()
    return { (session.state.value as? SessionState.Ready)?.uid?.let { profiles.flush(it) } }
}

/**
 * M06 sync: one engine, one owner check and one scheduler for the whole app. Connectivity and BackgroundSync are
 * stand-ins here; each app adds a module after sharedModules with its own (a later definition overrides). The hook is
 * also the session's LocalTrainingData (sign-out backs up, then removes the workouts).
 */
private val syncModule: Module = module {
    single<Connectivity> { AssumeOnline }
    single<BackgroundSync> { NoBackgroundSync }
    single {
        val auth = get<AuthGateway>()
        SyncEngine(
            api = get(),
            db = get<YeahBuddyDatabase>(),
            clock = get(),
            crash = get(),
            currentUid = { auth.currentUser()?.uid },
        )
    } binds arrayOf(SyncRunner::class, SyncGate::class)
    single { LocalDataOwner(db = get(), secureStore = get(), ids = get(), clock = get(), gate = get()) }
    single {
        val db = get<YeahBuddyDatabase>()
        SyncScheduler(
            runner = get(),
            accounts = get<LocalDataOwner>().syncAccount,
            progress = combine(
                db.trainingQueries.countOutbox().asFlow().mapToOne(Dispatchers.IO),
                db.syncQueries.lastSuccessAt().asFlow().mapToOne(Dispatchers.IO),
            ) { pending, last -> LocalSyncProgress(pending, last.last_success_at) },
            connectivity = get(),
            background = get(),
            scope = CoroutineScope(SupervisorJob() + Dispatchers.Default), // app-wide, like the process
        )
    } bind SyncNudge::class
    single { SyncSessionHook(owner = get(), scheduler = get()) } binds
        arrayOf(SessionSyncHook::class, LocalTrainingData::class)
}

/**
 * M04 onboarding & profile: one profile cache/upload queue, onboarding gate and appearance for the whole app; a new
 * Store per screen. The repository is also a SessionSyncHook, so SessionStore runs its upload after every sync.
 */
private val profileModule: Module = module {
    single<CurrentYear> { SystemCurrentYear }
    single {
        ProfileRepository(
            api = get(),
            account = get(),
            secureStore = get(),
            settings = get(),
            crash = get(),
            currentYear = get(),
        )
    } binds arrayOf(SessionSyncHook::class, UnitsSource::class, BodyWeightSource::class) // M05 reads the last two
    single { OnboardingGate(session = get(), profiles = get(), settings = get()) }
    single { AppearanceStore(settings = get()) }
    factory { OnboardingStore(session = get(), profiles = get(), clock = get(), currentYear = get()) }
    factory { HealthConsentStore(session = get(), profiles = get(), gate = get()) }
    factory {
        val companion = get<CompanionRepository>()
        ProfileStore(
            session = get(),
            profiles = get(),
            currentYear = get(),
            memory = get(),
            coach = companion::cachedCompanion,
            coachStyle = companion::cachedPersonaName,
            loadCoachStyle = { companion.personas() },
        )
    }
}
