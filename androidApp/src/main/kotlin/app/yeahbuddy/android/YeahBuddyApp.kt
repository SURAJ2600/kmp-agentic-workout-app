// Application class: runs once when the process starts. Starts Koin with the shared modules + Android ones.
// FlavorAuth is per flavor: dev signs in on the local Firebase Auth emulator; staging/prod can't sign in yet (M19).
// M05: the rest timer's alarm is Android's own (restAlarmModule, listed last so it replaces the shared no-op), and the
// one ActiveWorkoutStore is created here, at process start, so a rest that was running when the process died gets
// its lock-screen alert back even before any screen opens.
// M06: sync's network monitor and WorkManager jobs replace the shared stand-ins (syncModule, listed last). The session
// and the sync scheduler start with the process: WorkManager may start the process just to run a sync job, with no
// screen to start them. Every time the app comes to the front (ProcessLifecycleOwner ON_START), it syncs.
// M07: AppStartup seeds the bundled exercise catalog in the background, so history has splits and muscles on Today.
package app.yeahbuddy.android

import android.app.Application
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import app.yeahbuddy.ai.OnDeviceEngine
import app.yeahbuddy.android.ai.MlKitOnDeviceEngine
import app.yeahbuddy.android.config.buildEnvironment
import app.yeahbuddy.android.flavor.FlavorAuth
import app.yeahbuddy.android.privacy.DownloadsExportSaver
import app.yeahbuddy.android.sync.AndroidBackgroundSync
import app.yeahbuddy.android.sync.AndroidConnectivity
import app.yeahbuddy.android.sync.NetworkStatus
import app.yeahbuddy.android.ui.auth.AuthViewModel
import app.yeahbuddy.android.ui.auth.ConsentViewModel
import app.yeahbuddy.android.ui.companion.CompanionChatViewModel
import app.yeahbuddy.android.ui.companion.CompanionGateViewModel
import app.yeahbuddy.android.ui.companion.CompanionSetupViewModel
import app.yeahbuddy.android.ui.consent.HealthConsentViewModel
import app.yeahbuddy.android.ui.exercises.ExerciseDetailViewModel
import app.yeahbuddy.android.ui.exercises.ExercisesViewModel
import app.yeahbuddy.android.ui.history.HistoryDetailViewModel
import app.yeahbuddy.android.ui.history.HistoryViewModel
import app.yeahbuddy.android.ui.history.MuscleMapViewModel
import app.yeahbuddy.android.ui.memory.MemoryViewModel
import app.yeahbuddy.android.ui.onboarding.OnboardingViewModel
import app.yeahbuddy.android.ui.profile.AccountBackupViewModel
import app.yeahbuddy.android.ui.profile.PrivacyViewModel
import app.yeahbuddy.android.ui.profile.ProfileViewModel
import app.yeahbuddy.android.ui.root.OwnershipViewModel
import app.yeahbuddy.android.ui.root.RootViewModel
import app.yeahbuddy.android.ui.today.TodayViewModel
import app.yeahbuddy.android.ui.workout.ProgramDetailViewModel
import app.yeahbuddy.android.ui.workout.ProgramListViewModel
import app.yeahbuddy.android.ui.workout.SessionViewModel
import app.yeahbuddy.android.ui.workout.SummaryViewModel
import app.yeahbuddy.android.workout.AndroidRestAlarm
import app.yeahbuddy.android.workout.OpenSessionRequests
import app.yeahbuddy.android.workout.RestNotifications
import app.yeahbuddy.crash.CrashReporter
import app.yeahbuddy.di.sharedModules
import app.yeahbuddy.platform.BackgroundSync
import app.yeahbuddy.platform.Connectivity
import app.yeahbuddy.platform.RestAlarm
import app.yeahbuddy.privacy.ExportFileSaver
import app.yeahbuddy.session.SessionStore
import app.yeahbuddy.startup.AppStartup
import app.yeahbuddy.sync.SyncScheduler
import app.yeahbuddy.workout.ActiveWorkoutStore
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

class YeahBuddyApp : Application() {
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
            androidContext(this@YeahBuddyApp)
            modules(
                sharedModules(env, FlavorAuth.module(this@YeahBuddyApp)) + androidModule + restAlarmModule + syncModule,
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
