// The real session/auth/account objects wired to fakes at the edges (Firebase, the API, storage), so tests
// check the whole sign-in flow the way the app runs it.
package app.yeahbuddy.testing

import app.yeahbuddy.account.AccountDeletingSignal
import app.yeahbuddy.account.ApiAccountRepository
import app.yeahbuddy.account.SignUpConsents
import app.yeahbuddy.auth.AuthStore
import app.yeahbuddy.auth.AuthUser
import app.yeahbuddy.config.AppEnvironment
import app.yeahbuddy.config.EnvName
import app.yeahbuddy.security.InstallIdProvider
import app.yeahbuddy.security.SettingsSecureStore
import app.yeahbuddy.session.LocalTrainingData
import app.yeahbuddy.session.NoLocalTrainingData
import app.yeahbuddy.session.NoOpenWorkout
import app.yeahbuddy.session.OpenWorkout
import app.yeahbuddy.session.SessionStore
import app.yeahbuddy.session.SessionSyncHook
import app.yeahbuddy.settings.AppSettings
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
