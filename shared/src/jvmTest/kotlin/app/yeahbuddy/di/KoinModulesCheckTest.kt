// Checks the Koin graph at test time: every constructor parameter of every definition has a provider.
// Catches "No definition found for X" before the app crashes on start. JVM only (koin-test's verify()).
package app.yeahbuddy.di

import app.yeahbuddy.account.AccountDeletingSignal
import app.yeahbuddy.companion.CompanionChatStore
import app.yeahbuddy.companion.CompanionRepository
import app.yeahbuddy.config.AppEnvironment
import app.yeahbuddy.config.EnvName
import app.yeahbuddy.memory.MemoryRepository
import app.yeahbuddy.memory.MemoryStore
import app.yeahbuddy.platform.RestAlarm
import app.yeahbuddy.privacy.ExportFileSaver
import app.yeahbuddy.privacy.ExportSaveOutcome
import app.yeahbuddy.privacy.PickerExportFileSaver
import app.yeahbuddy.privacy.PrivacyStore
import app.yeahbuddy.profile.ProfileRepository
import app.yeahbuddy.profile.ProfileStore
import app.yeahbuddy.session.SessionStore
import app.yeahbuddy.testing.FakeRestAlarm
import app.yeahbuddy.units.BodyWeightSource
import app.yeahbuddy.units.UnitsSource
import app.yeahbuddy.workout.ActiveWorkoutStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.koin.core.annotation.KoinExperimentalAPI
import org.koin.dsl.koinApplication
import org.koin.dsl.module
import org.koin.test.verify.verify
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class KoinModulesCheckTest {

    // ProfileRepository (app-wide) runs on MainScope(); a plain JVM test has no Main dispatcher, so it gets one.
    @BeforeTest
    fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @AfterTest
    fun tearDown() = Dispatchers.resetMain()

    @OptIn(KoinExperimentalAPI::class)
    @Test
    fun given_sharedModules_when_verified_then_everyDependencyIsDeclared() {
        val env = AppEnvironment(EnvName.DEV, "http://localhost:8080/", sentryDsn = "", appVersion = "0.1.0")
        module { includes(sharedModules(env)) }
            // Values, not Koin definitions: CoroutineScope is a default parameter (Android passes viewModelScope),
            // Boolean is TodayStore's showServerVersion (read from AppEnvironment), and EnvName is a field of
            // AppEnvironment, which the app hands in as a ready-made instance. M06: SyncScheduler's Flows are built
            // in its definition (LocalDataOwner's account, two SQLDelight queries), and SyncEngine's currentUid is a
            // lambda over AuthGateway (a suspend () -> String? is a Function1 on the JVM). M07: TodayStore's profile
            // is ProfileRepository.snapshot (a StateFlow), read in its definition. M10: CompanionRepository's uid is a
            // () -> String? over SessionStore, and the chat store's startPlan / consentFlush are lambdas too.
            .verify(
                extraTypes = listOf(
                    CoroutineScope::class,
                    Boolean::class,
                    EnvName::class,
                    Flow::class,
                    StateFlow::class,
                    Function0::class,
                    Function1::class,
                ),
            )
    }

    // M05: each app adds its own RestAlarm in a module after sharedModules; Koin 4 lets the later one win.
    @Test
    fun given_anAppRestAlarmModule_when_addedAfterTheSharedOnes_then_itReplacesTheNoop() {
        val env = AppEnvironment(EnvName.DEV, "http://localhost:8080/", sentryDsn = "", appVersion = "0.1.0")
        val appAlarm = FakeRestAlarm()

        val koin = koinApplication { modules(sharedModules(env) + module { single<RestAlarm> { appAlarm } }) }.koin

        assertSame(appAlarm, koin.get<RestAlarm>())
    }

    // M05: no body weight without health consent (a fresh install has none), so calories fall back to 70 kg.
    @Test
    fun given_sharedModules_when_bodyWeightIsAsked_then_noneIsKnown() {
        val env = AppEnvironment(EnvName.DEV, "http://localhost:8080/", sentryDsn = "", appVersion = "0.1.0")

        val koin = koinApplication { modules(sharedModules(env)) }.koin

        assertNull(koin.get<BodyWeightSource>().bodyWeightKg())
    }

    // M04 → M05: the workout code's unit and body weight are the profile's (one ProfileRepository for the app).
    @Test
    fun given_sharedModules_when_unitsAndBodyWeightAreAsked_then_bothComeFromTheProfile() {
        val env = AppEnvironment(EnvName.DEV, "http://localhost:8080/", sentryDsn = "", appVersion = "0.1.0")

        val koin = koinApplication { modules(sharedModules(env)) }.koin

        val profiles = koin.get<ProfileRepository>()
        assertSame(profiles, koin.get<UnitsSource>())
        assertSame(profiles, koin.get<BodyWeightSource>())
    }

    // M10: verify() can't see cycles. SessionStore → ActiveWorkoutStore → CompanionCardStarts → CompanionRepository
    // → SessionStore overflowed the stack on the app's first get (the iOS app crashed on launch).
    @Test
    fun given_sharedModules_when_theSessionAndTheOpenWorkoutAreBuilt_then_noDependencyCycle() {
        val env = AppEnvironment(EnvName.DEV, "http://localhost:8080/", sentryDsn = "", appVersion = "0.1.0")

        val koin = koinApplication { modules(sharedModules(env)) }.koin

        assertSame(koin.get<ActiveWorkoutStore>(), koin.get<ActiveWorkoutStore>())
        assertSame(koin.get<SessionStore>(), koin.get<SessionStore>())
        assertSame(koin.get<CompanionRepository>(), koin.get<CompanionRepository>())
    }

    // M11 (review lesson 9): the real roots resolve — the memory viewer, and the chat and profile stores that now take
    // the memory repository and the app-wide write scope — with one repository for the app.
    @Test
    fun given_sharedModules_when_theMemoryStoresAreBuilt_then_theyResolve_sharingOneRepository() {
        val env = AppEnvironment(EnvName.DEV, "http://localhost:8080/", sentryDsn = "", appVersion = "0.1.0")

        val koin = koinApplication { modules(sharedModules(env)) }.koin

        assertSame(koin.get<MemoryRepository>(), koin.get<MemoryRepository>())
        koin.get<MemoryStore>().close()
        koin.get<CompanionChatStore>().close()
        koin.get<ProfileStore>().apply { assertTrue(state.value.memoryRow.show) }.close()
    }

    // M17 (review lesson 9): the Privacy store resolves from the real graph, and the session, the API client and the
    // account share one account-deleting signal (a 401 `account_deleting` from any call must reach the session).
    @Test
    fun given_sharedModules_when_thePrivacyStoreIsBuilt_then_itResolves_andTheDeletingSignalIsShared() {
        val env = AppEnvironment(EnvName.DEV, "http://localhost:8080/", sentryDsn = "", appVersion = "0.1.0")

        val koin = koinApplication { modules(sharedModules(env)) }.koin

        koin.get<PrivacyStore>().apply { assertEquals(4, state.value.toggles.size) }.close()
        assertSame(koin.get<AccountDeletingSignal>(), koin.get<AccountDeletingSignal>())
        assertSame(PickerExportFileSaver, koin.get<ExportFileSaver>())
    }

    // M17: each app binds its own export saver after sharedModules (Android: Downloads); the later one wins.
    @Test
    fun given_anAppExportSaver_when_addedAfterTheSharedOnes_then_itReplacesThePicker() {
        val env = AppEnvironment(EnvName.DEV, "http://localhost:8080/", sentryDsn = "", appVersion = "0.1.0")
        val appSaver = ExportFileSaver { ExportSaveOutcome.SAVED }

        val koin = koinApplication { modules(sharedModules(env) + module { single { appSaver } }) }.koin

        assertSame(appSaver, koin.get<ExportFileSaver>())
    }
}
