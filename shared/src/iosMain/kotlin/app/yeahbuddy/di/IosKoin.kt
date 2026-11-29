// Swift entry points into Koin. Swift can't use Kotlin's reified `get()`, so we expose plain functions.
// Swift usage: `IosKoinKt.setUpKoin(env: AppEnvironment(...), auth: FirebaseAuthBridge(), idp: …)` then
// `IosDependencies.shared.sessionStore()`. `setUpKoin(env:)` alone runs without sign-in (local guest only).
// M05: the overloads with `restAlarm:` also hand in the Swift rest-timer alert (`IosRestAlarm`).
// M10: the ones the app calls also take `onDevice:` (FoundationModelsBridge: Apple's on-device model, iOS 26+).
package app.yeahbuddy.di

import app.yeahbuddy.ai.IosOnDeviceBridge
import app.yeahbuddy.ai.IosOnDeviceEngine
import app.yeahbuddy.ai.OnDeviceEngine
import app.yeahbuddy.auth.AuthGateway
import app.yeahbuddy.auth.AuthStore
import app.yeahbuddy.auth.ConsentStore
import app.yeahbuddy.auth.IdpCredentialSource
import app.yeahbuddy.auth.IosAuthBridge
import app.yeahbuddy.auth.IosAuthGateway
import app.yeahbuddy.auth.IosIdpBridge
import app.yeahbuddy.auth.IosIdpCredentialSource
import app.yeahbuddy.catalog.ExerciseDetailStore
import app.yeahbuddy.catalog.ExerciseListStore
import app.yeahbuddy.companion.CompanionChatStore
import app.yeahbuddy.companion.CompanionGateStore
import app.yeahbuddy.companion.CompanionSetupStore
import app.yeahbuddy.config.AppEnvironment
import app.yeahbuddy.crash.CrashReporter
import app.yeahbuddy.history.HistoryDetailStore
import app.yeahbuddy.history.HistoryStore
import app.yeahbuddy.history.MuscleMapStore
import app.yeahbuddy.memory.MemoryStore
import app.yeahbuddy.platform.BackgroundSync
import app.yeahbuddy.platform.Connectivity
import app.yeahbuddy.platform.RestAlarm
import app.yeahbuddy.program.ProgramDetailStore
import app.yeahbuddy.program.ProgramListStore
import app.yeahbuddy.session.SessionStore
import app.yeahbuddy.startup.AppStartup
import app.yeahbuddy.sync.LocalDataOwner
import app.yeahbuddy.sync.SyncScheduler
import app.yeahbuddy.today.TodayStore
import app.yeahbuddy.workout.ActiveWorkoutStore
import app.yeahbuddy.workout.WorkoutSummaryStore
import org.koin.core.component.KoinComponent
import org.koin.core.component.get
import org.koin.core.context.startKoin
import org.koin.core.module.Module
import org.koin.dsl.module

fun setUpKoin(env: AppEnvironment) = start(env, unavailableAuthModule)

fun setUpKoin(env: AppEnvironment, auth: IosAuthBridge, idp: IosIdpBridge) = start(
    env,
    module {
        single<AuthGateway> { IosAuthGateway(auth) }
        single<IdpCredentialSource> { IosIdpCredentialSource(idp) }
    },
)

// M05: same as above plus the app's RestAlarm (it overrides the shared no-op: the later module wins).
// M10: plus the on-device model (it overrides the shared UnavailableOnDeviceEngine).
fun setUpKoin(env: AppEnvironment, restAlarm: RestAlarm, onDevice: IosOnDeviceBridge) =
    start(env, unavailableAuthModule, alarmModule(restAlarm), onDeviceModule(onDevice))

fun setUpKoin(env: AppEnvironment, auth: IosAuthBridge, idp: IosIdpBridge, restAlarm: RestAlarm) = start(
    env,
    module {
        single<AuthGateway> { IosAuthGateway(auth) }
        single<IdpCredentialSource> { IosIdpCredentialSource(idp) }
    },
    alarmModule(restAlarm),
)

// M06: same as above plus the app's network monitor and background scheduler (IosConnectivity, IosBackgroundSync).
// M10: plus the on-device model.
@Suppress("LongParameterList") // Swift's entry point: each platform service is one labelled argument
fun setUpKoin(
    env: AppEnvironment,
    auth: IosAuthBridge,
    idp: IosIdpBridge,
    restAlarm: RestAlarm,
    connectivity: Connectivity,
    backgroundSync: BackgroundSync,
    onDevice: IosOnDeviceBridge,
) = start(
    env,
    module {
        single<AuthGateway> { IosAuthGateway(auth) }
        single<IdpCredentialSource> { IosIdpCredentialSource(idp) }
    },
    alarmModule(restAlarm),
    module {
        single<Connectivity> { connectivity }
        single<BackgroundSync> { backgroundSync }
    },
    onDeviceModule(onDevice),
)

private fun alarmModule(restAlarm: RestAlarm) = module { single<RestAlarm> { restAlarm } }

private fun onDeviceModule(bridge: IosOnDeviceBridge) = module { single<OnDeviceEngine> { IosOnDeviceEngine(bridge) } }

private fun start(env: AppEnvironment, authModule: Module, vararg extra: Module) {
    val koin = startKoin { modules(sharedModules(env, authModule) + extra) }.koin
    koin.get<CrashReporter>().start() // no-op while the DSN is blank
    koin.get<AppStartup>().start() // M07: seeds the bundled catalog in the background
}

@Suppress("TooManyFunctions") // one accessor per object Swift needs; Swift can't call Koin's reified get()
object IosDependencies : KoinComponent {
    fun todayStore(): TodayStore = get()

    /** The app-wide session (one instance). */
    fun sessionStore(): SessionStore = get()

    /** A new store per auth screen; call `close()` when the screen goes away. */
    fun authStore(): AuthStore = get()

    /** A new store per "One last step" screen (it loads the Terms and Privacy links itself); call `close()`. */
    fun consentStore(): ConsentStore = get()

    /** A new store per Exercises grid; call `close()` when the screen goes away. */
    fun exerciseListStore(): ExerciseListStore = get()

    /** A new store per exercise detail pane; `show(exerciseId:)` picks the exercise. Call `close()`. */
    fun exerciseDetailStore(): ExerciseDetailStore = get()

    // M05 — workout logging

    /** The one open workout (app-wide, one instance): session, rest panel, mini bar, Start buttons. Never close it. */
    fun activeWorkoutStore(): ActiveWorkoutStore = get()

    /** A new store per Programs list; call `close()`. */
    fun programListStore(): ProgramListStore = get()

    /** A new store per program detail; `show(programId:)` picks it. Call `close()`. */
    fun programDetailStore(): ProgramDetailStore = get()

    /** A new store per summary screen; `show(workoutId:)`. Call `close()`. */
    fun workoutSummaryStore(): WorkoutSummaryStore = get()

    // M07 — Today dashboard and history

    /** A new store per History list; `loadMore()` near the end. Call `close()`. */
    fun historyStore(): HistoryStore = get()

    /** A new store per history detail: `show(workoutId:)`, `repeat()`, `delete()` → `confirmDelete()`; `close()`. */
    fun historyDetailStore(): HistoryDetailStore = get()

    /** A new store per muscle balance screen; `selectPeriod(period:)`. Call `close()`. */
    fun muscleMapStore(): MuscleMapStore = get()

    // M06 — sync

    /** App-wide: `onForeground()` on scenePhase .active, `syncInBackground()` from the BGTask, `status` for the UI. */
    fun syncScheduler(): SyncScheduler = get()

    /** App-wide: `conflict` drives the ownership sheet; `addToAccount()` / `deleteLocal()` are its buttons. */
    fun localDataOwner(): LocalDataOwner = get()

    // M10 — companion chat

    /** A new store per Companion tab: `state` picks guest / consent / setup / chat; `refresh()`; call `close()`. */
    fun companionGateStore(): CompanionGateStore = get()

    /** A new store per create/edit companion screen; `events` says Saved. Call `close()`. */
    fun companionSetupStore(): CompanionSetupStore = get()

    /** A new store per chat screen (loads the history itself); call `close()`. */
    fun companionChatStore(): CompanionChatStore = get()

    // M11 — memory

    /** A new store per Profile › Memory screen (loads the list itself); `refresh()` for Retry; call `close()`. */
    fun memoryStore(): MemoryStore = get()
}
