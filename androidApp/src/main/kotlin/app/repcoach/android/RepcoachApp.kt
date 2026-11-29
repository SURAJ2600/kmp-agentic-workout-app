// Application class: runs once when the process starts. Starts Koin with the shared modules + Android ones.
// FlavorAuth is per flavor: dev signs in on the local Firebase Auth emulator; staging/prod can't sign in yet (M19).
// M05: the rest timer's alarm is Android's own (restAlarmModule, listed last so it replaces the shared no-op), and the
// one ActiveWorkoutStore is created here, at process start, so a rest that was running when the process died gets
// its lock-screen alert back even before any screen opens.
// M06: sync's network monitor and WorkManager jobs replace the shared stand-ins (syncModule, listed last). The session
// and the sync scheduler start with the process: WorkManager may start the process just to run a sync job, with no
// screen to start them. Every time the app comes to the front (ProcessLifecycleOwner ON_START), it syncs.
// M07: AppStartup seeds the bundled exercise catalog in the background, so history has splits and muscles on Today.
package app.repcoach.android

import android.app.Application
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import app.repcoach.ai.OnDeviceEngine
import app.repcoach.android.ai.MlKitOnDeviceEngine
import app.repcoach.android.config.buildEnvironment
import app.repcoach.android.flavor.FlavorAuth
import app.repcoach.android.privacy.DownloadsExportSaver
import app.repcoach.android.sync.AndroidBackgroundSync
import app.repcoach.android.sync.AndroidConnectivity
import app.repcoach.android.sync.NetworkStatus
import app.repcoach.android.ui.auth.AuthViewModel
import app.repcoach.android.ui.auth.ConsentViewModel
import app.repcoach.android.ui.companion.CompanionChatViewModel
import app.repcoach.android.ui.companion.CompanionGateViewModel
import app.repcoach.android.ui.companion.CompanionSetupViewModel
import app.repcoach.android.ui.consent.HealthConsentViewModel
import app.repcoach.android.ui.exercises.ExerciseDetailViewModel
import app.repcoach.android.ui.exercises.ExercisesViewModel
import app.repcoach.android.ui.history.HistoryDetailViewModel
import app.repcoach.android.ui.history.HistoryViewModel
import app.repcoach.android.ui.history.MuscleMapViewModel
import app.repcoach.android.ui.memory.MemoryViewModel
import app.repcoach.android.ui.onboarding.OnboardingViewModel
import app.repcoach.android.ui.profile.AccountBackupViewModel
import app.repcoach.android.ui.profile.PrivacyViewModel
import app.repcoach.android.ui.profile.ProfileViewModel
import app.repcoach.android.ui.root.OwnershipViewModel
import app.repcoach.android.ui.root.RootViewModel
import app.repcoach.android.ui.today.TodayViewModel
import app.repcoach.android.ui.workout.ProgramDetailViewModel
import app.repcoach.android.ui.workout.ProgramListViewModel
import app.repcoach.android.ui.workout.SessionViewModel
import app.repcoach.android.ui.workout.SummaryViewModel
import app.repcoach.android.workout.AndroidRestAlarm
import app.repcoach.android.workout.OpenSessionRequests
import app.repcoach.android.workout.RestNotifications
import app.repcoach.crash.CrashReporter
import app.repcoach.di.sharedModules
import app.repcoach.platform.BackgroundSync
import app.repcoach.platform.Connectivity
import app.repcoach.platform.RestAlarm
import app.repcoach.privacy.ExportFileSaver
import app.repcoach.session.SessionStore
import app.repcoach.startup.AppStartup
import app.repcoach.sync.SyncScheduler
import app.repcoach.workout.ActiveWorkoutStore
import org.koin.android.ext.koin.androidApplication
import org.koin.android.ext.koin.androidContext
import org.koin.core.context.startKoin
import org.koin.core.module.dsl.viewModelOf
import org.koin.dsl.module

// ViewModels: thin Android wrappers over the shared stores.
private val androidModule = module {
    viewModelOf(::TodayViewModel)
    viewModelOf(::RootViewModel)
    viewModelOf(::AuthViewModel)
    viewModelOf(::ConsentViewModel)
    viewModelOf(::ExercisesViewModel)
    viewModelOf(::ExerciseDetailViewModel)
    // M04
    viewModelOf(::OnboardingViewModel)
    viewModelOf(::HealthConsentViewModel)
    viewModelOf(::ProfileViewModel)
    viewModelOf(::SessionViewModel) // M05
    viewModelOf(::ProgramListViewModel)
    viewModelOf(::ProgramDetailViewModel)
    viewModelOf(::SummaryViewModel)
    single { OpenSessionRequests() }
    viewModelOf(::AccountBackupViewModel) // M06
    viewModelOf(::OwnershipViewModel)
    viewModelOf(::HistoryViewModel) // M07
    viewModelOf(::HistoryDetailViewModel)
    viewModelOf(::MuscleMapViewModel)
    viewModelOf(::CompanionGateViewModel) // M10
    viewModelOf(::CompanionSetupViewModel)
    viewModelOf(::CompanionChatViewModel)
    viewModelOf(::MemoryViewModel) // M11
    viewModelOf(::PrivacyViewModel) // M17
    // M17: exports go to Downloads (replaces the shared "ask the screen" saver; a later definition wins).
    single<ExportFileSaver> { DownloadsExportSaver(androidApplication()) }
    // M10: the phone's own model (ML Kit GenAI Prompt) instead of the shared "no model" stand-in.
    single<OnDeviceEngine> { MlKitOnDeviceEngine() }
}

// The rest alert (M05): a later definition of the same type wins in Koin, so this replaces NoopRestAlarm.
private val restAlarmModule = module {
    single<RestAlarm> { AndroidRestAlarm(androidApplication()) }
}

// M06 sync: the platform halves of the shared SyncScheduler (they replace AssumeOnline / NoBackgroundSync).
private val syncModule = module {
    single { AndroidConnectivity(androidApplication()) }
    single<Connectivity> { get<AndroidConnectivity>() }
    single<NetworkStatus> { get<AndroidConnectivity>() }
    single<BackgroundSync> { AndroidBackgroundSync(androidApplication()) }
}

class RepcoachApp : Application() {
    override fun onCreate() {
        super.onCreate()
        // Flavor (dev / staging / prod) values compiled in by androidApp/build.gradle.kts.
        val env = buildEnvironment(
            flavor = BuildConfig.FLAVOR,
            apiBaseUrl = BuildConfig.API_BASE_URL,
            sentryDsn = BuildConfig.SENTRY_DSN,
            versionName = BuildConfig.VERSION_NAME,
        )
        val koin = startKoin {
            androidContext(this@RepcoachApp)
            modules(
                sharedModules(env, FlavorAuth.module(this@RepcoachApp)) + androidModule + restAlarmModule + syncModule,
            )
        }.koin
        koin.get<CrashReporter>().start() // no-op while the DSN is blank
        koin.get<AppStartup>().start() // M07: seeds the bundled catalog in the background (Today's history needs it)
        RestNotifications.createChannels(this)
        koin.get<ActiveWorkoutStore>() // app-wide; its init restores a running rest's alarm
        koin.get<SessionStore>() // signs in (and so lets sync run) even when no screen opens
        val sync = koin.get<SyncScheduler>()
        ProcessLifecycleOwner.get().lifecycle.addObserver(
            object : DefaultLifecycleObserver {
                override fun onStart(owner: LifecycleOwner) = sync.onForeground()
            },
        )
    }
}
