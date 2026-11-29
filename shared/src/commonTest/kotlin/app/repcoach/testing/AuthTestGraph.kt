// The real session/auth/account objects wired to fakes at the edges (Firebase, the API, storage), so tests
// check the whole sign-in flow the way the app runs it.
package app.repcoach.testing

import app.repcoach.account.AccountDeletingSignal
import app.repcoach.account.ApiAccountRepository
import app.repcoach.account.SignUpConsents
import app.repcoach.auth.AuthStore
import app.repcoach.auth.AuthUser
import app.repcoach.config.AppEnvironment
import app.repcoach.config.EnvName
import app.repcoach.security.InstallIdProvider
import app.repcoach.security.SettingsSecureStore
import app.repcoach.session.LocalTrainingData
import app.repcoach.session.NoLocalTrainingData
import app.repcoach.session.NoOpenWorkout
import app.repcoach.session.OpenWorkout
import app.repcoach.session.SessionStore
import app.repcoach.session.SessionSyncHook
import app.repcoach.settings.AppSettings
import com.russhwolf.settings.MapSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.datetime.TimeZone

/** [unconfined]: the fake server answers on the caller's thread (store tests in virtual time). */
class AuthTestGraph(user: AuthUser? = null, unconfined: Boolean = false) {
    val events = RequestLog<String>()
    val auth = FakeAuthGateway(user, events)
    val idp = FakeIdpCredentialSource()
    val backend = FakeBackend(events, unconfined)

    /** M17: every 401 `account_deleting` the account calls get reaches the session through this. */
    val deleting = AccountDeletingSignal()

    /** What AppSettings writes (the plain, backed-up prefs file), to check nothing personal lands there. */
    val plainSettings = MapSettings()
    val settings = AppSettings(plainSettings)
    val secureStore = SettingsSecureStore(MapSettings())
    val env = AppEnvironment(EnvName.DEV, FakeBackend.BASE_URL, sentryDsn = "", appVersion = "0.1.0")
    private var keys = 0 // idempotency keys: key-1, key-2, …
    val account = ApiAccountRepository(
        api = backend.api(auth, deleting),
        tokens = auth,
        device = FakeDeviceInfo,
        installIds = InstallIdProvider(secureStore, newId = { INSTALL_ID }),
        settings = settings,
        env = env,
        ids = { "key-${++keys}" },
    )

    /** [uid] passed the consent step before (this phone remembers it), so the session opens without asking. */
    fun consentGiven(uid: String) = settings.saveConsentedVersions(uid, SignUpConsents.versionKey)

    fun session(
        scope: CoroutineScope,
        hooks: List<SessionSyncHook> = emptyList(),
        localData: LocalTrainingData = NoLocalTrainingData,
        openWorkout: OpenWorkout = NoOpenWorkout,
    ) = SessionStore(
        auth,
        account,
        settings,
        secureStore,
        scope,
        hooks,
        localData,
        openWorkout,
        accountDeleting = deleting,
        zones = { TimeZone.UTC },
        clock = TestClock(FakeBackend.created.toEpochMilliseconds()), // the stored deletion dates are still coming
    )

    fun authStore(session: SessionStore, scope: CoroutineScope) = AuthStore(auth, idp, session, scope)

    companion object {
        const val INSTALL_ID = "install-1"
    }
}
