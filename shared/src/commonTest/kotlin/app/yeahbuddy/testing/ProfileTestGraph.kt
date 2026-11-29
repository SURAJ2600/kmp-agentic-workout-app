// M04: the real profile repository, session, gate and onboarding/profile stores over the auth fakes (FakeAuthGateway,
// FakeBackend, in-memory storage), so tests follow answers from a screen to the requests the server gets.
package app.yeahbuddy.testing

import app.yeahbuddy.auth.AuthUser
import app.yeahbuddy.crash.CrashReporter
import app.yeahbuddy.memory.MemoryRepository
import app.yeahbuddy.model.account.CompanionDto
import app.yeahbuddy.model.account.ConsentDto
import app.yeahbuddy.model.account.ConsentKinds
import app.yeahbuddy.model.account.HealthAiPolicy
import app.yeahbuddy.model.account.MeResponse
import app.yeahbuddy.network.ApiResult
import app.yeahbuddy.onboarding.OnboardingGate
import app.yeahbuddy.onboarding.OnboardingStore
import app.yeahbuddy.platform.CurrentYear
import app.yeahbuddy.profile.HealthConsentStore
import app.yeahbuddy.profile.ProfileRepository
import app.yeahbuddy.profile.ProfileStore
import app.yeahbuddy.session.SessionStore
import app.yeahbuddy.session.SessionSyncHook
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlin.time.Clock
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

class ProfileTestGraph(user: AuthUser? = null, unconfined: Boolean = false) {
    val auth = AuthTestGraph(user, unconfined)
    val backend get() = auth.backend
    val crash = RecordingCrashReporter()
    val clock = object : Clock {
        override fun now(): Instant = NOW
    }

    fun repository(scope: CoroutineScope) = ProfileRepository(
        api = backend.api(auth.auth),
        account = auth.account,
        secureStore = auth.secureStore,
        settings = auth.settings,
        crash = crash,
        currentYear = CurrentYear { YEAR },
        scope = scope,
    )

    // The uids whose sync reached the hooks. Runs after the repository's afterSync (hooks run in list order).
    private val synced = MutableStateFlow(emptyList<String>())
    private val syncSpy = object : SessionSyncHook {
        override suspend fun afterSync(uid: String, me: MeResponse) = synced.update { it + uid }
    }

    fun session(scope: CoroutineScope, profiles: ProfileRepository) =
        auth.session(scope, hooks = listOf(profiles, syncSpy))

    /**
     * Waits until [uid]'s sync handed the server's answer to [profiles] and the upload it started in the background
     * (with the consent history read) finished: what a screen sees once the app settled. The owner alone is set
     * earlier (a new guest's at onGuestCreated, before its sync), so waiting for it races the background work.
     */
    suspend fun awaitSynced(profiles: ProfileRepository, uid: String) {
        synced.first { uid in it }
        // The test dispatcher runs one task at a time, in order: that upload was launched before this wakes up, so it
        // took the flush lock first and this waits behind it (its requests run on MockEngine's thread).
        profiles.flush(uid)
    }

    fun gate(scope: CoroutineScope, session: SessionStore, profiles: ProfileRepository) =
        OnboardingGate(session, profiles, auth.settings, scope)

    fun onboarding(scope: CoroutineScope, session: SessionStore, profiles: ProfileRepository) =
        OnboardingStore(session, profiles, clock, CurrentYear { YEAR }, scope)

    fun healthConsent(scope: CoroutineScope, session: SessionStore, profiles: ProfileRepository, gate: OnboardingGate) =
        HealthConsentStore(session, profiles, gate, scope)

    /** [withMemory]: the M11 Memory row, counted through GET /v1/memories. */
    fun profileStore(
        scope: CoroutineScope,
        session: SessionStore,
        profiles: ProfileRepository,
        withMemory: Boolean = false,
        coach: () -> CompanionDto? = { null },
        coachStyle: () -> String? = { null },
        loadCoachStyle: suspend () -> Unit = {},
    ) = ProfileStore(
        session,
        profiles,
        CurrentYear { YEAR },
        scope,
        memory = MemoryRepository(backend.api(auth.auth)).takeIf { withMemory },
        coach = coach,
        coachStyle = coachStyle,
        loadCoachStyle = loadCoachStyle,
    )

    /** GET /v1/me as the signed-in user, like the session's sync hands it to the repository. */
    suspend fun me(): MeResponse = (backend.api(auth.auth).getMe() as ApiResult.Ok).value

    /** The server already holds a health_ai row for the user ([version] = an older text for a re-consent). */
    fun serverHasHealthConsent(granted: Boolean = true, version: String = HealthAiPolicy.VERSION) {
        backend.consents += ConsentDto(ConsentKinds.HEALTH_AI, granted, version, FakeBackend.created - 60.seconds)
    }

    companion object {
        const val YEAR = 2026
        val NOW: Instant = Instant.parse("2026-11-24T10:00:00Z")
        const val OLD_HEALTH_VERSION = "health-ai-2026-01"
    }
}

class RecordingCrashReporter : CrashReporter {
    val recorded = mutableListOf<Throwable>()

    override fun start() = Unit

    override fun record(throwable: Throwable) {
        recorded += throwable
    }
}
