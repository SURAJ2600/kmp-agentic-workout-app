// Who is using the app right now, for the root of both apps: Loading → Welcome (first start, or after sign-out)
// → Ready (a guest or a linked account). An account (not a guest) passes NeedsConsent first, once per policy
// version; NeedsSignIn when the server no longer accepts the account. One instance for the whole app (Koin
// single), like an app-scoped Android ViewModel. It also keeps the server in step: POST /v1/me and device
// registration after every sign-in.
package app.yeahbuddy.session

import app.yeahbuddy.account.AccountDeletingSignal
import app.yeahbuddy.account.AccountRepository
import app.yeahbuddy.account.SignUpConsents
import app.yeahbuddy.auth.AuthGateway
import app.yeahbuddy.auth.AuthOutcome
import app.yeahbuddy.auth.AuthUser
import app.yeahbuddy.model.account.AuthProvider
import app.yeahbuddy.model.account.ConsentUpdateItem
import app.yeahbuddy.model.account.DataRequestDto
import app.yeahbuddy.model.account.MeResponse
import app.yeahbuddy.network.ApiResult
import app.yeahbuddy.network.AppError
import app.yeahbuddy.platform.SystemZone
import app.yeahbuddy.platform.ZoneSource
import app.yeahbuddy.privacy.PrivacyText
import app.yeahbuddy.security.SecureStore
import app.yeahbuddy.settings.AppSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.time.Clock
import kotlin.time.Instant

sealed interface SessionState {
    data object Loading : SessionState

    /** Show the welcome screens. */
    data object Welcome : SessionState

    /**
     * Show the app. [uid] is null for a *local* guest: "Get started" works offline, and the Firebase guest is
     * created when the network is back ([SessionStore.retry]) or on the next start.
     */
    data class Ready(val uid: String?, val isGuest: Boolean, val email: String?, val provider: String) : SessionState

    /**
     * "One last step": a signed-in account (never a guest) that hasn't given the required consents at the current
     * versions (16+, Terms, Privacy). Shown after every sign-up, link or sign-in that needs it, and on start; no way
     * around it except signing out. The screen's state holder is ConsentStore; continuing leads to [Ready].
     */
    data class NeedsConsent(val uid: String, val email: String?, val provider: String) : SessionState

    /**
     * "Please sign in again": the account's session is gone (disabled, deleted, or its sessions were revoked) and a
     * fresh token didn't help. The user's local values were already cleared, like a sign-out. [email] and
     * [provider] (one of AuthProvider) are of the account that was signed in, to prefill Sign in; a guest
     * ([isGuest]) can't sign in again and only starts over. Leave with [SessionStore.startOver].
     */
    data class NeedsSignIn(val email: String?, val provider: String) : SessionState {
        val isGuest: Boolean get() = provider == AuthProvider.ANONYMOUS
    }
}

@Suppress("TooManyFunctions") // one public function per session moment both apps and the auth screens call
class SessionStore(
    private val auth: AuthGateway,
    private val account: AccountRepository,
    private val settings: AppSettings,
    private val secureStore: SecureStore,
    private val scope: CoroutineScope = MainScope(),
    // M04: work that runs after every POST /v1/me that went through (the profile upload) and on sign-out.
    private val afterSync: List<SessionSyncHook> = emptyList(),
    // M06: the workouts on this phone (sign-out backs them up, then removes them).
    private val localData: LocalTrainingData = NoLocalTrainingData,
    // M06: the workout being logged (sign-out finishes it first).
    private val openWorkout: OpenWorkout = NoOpenWorkout,
    // M17: any request answered 401 `account_deleting` (ApiClient reports it) ends the session to Welcome.
    private val accountDeleting: AccountDeletingSignal? = null,
    // M17: the zone the deleting notice's date is shown in.
    private val zones: ZoneSource = SystemZone,
    // M17: whether a stored deletion date has passed (the account is gone by then).
    private val clock: Clock = Clock.System,
) {
    private val _state = MutableStateFlow<SessionState>(SessionState.Loading)
    val state: StateFlow<SessionState> = _state.asStateFlow()

    private val _welcomeNotice = MutableStateFlow<String?>(null)

    /**
     * M17: the one-time line the welcome screens show after the account was deleted, or when it is signed in to during
     * its 30 days ("This account is being deleted. It'll be gone by 27 Dec 2026."). Null = none.
     */
    val welcomeNotice: StateFlow<String?> = _welcomeNotice.asStateFlow()

    // One sign-in/sync/sign-out at a time: a double tap or a retry can't create two guests.
    private val lock = Mutex()

    // The uid whose POST /v1/me went through this run; retry() syncs again while this doesn't match.
    private var syncedUid: String? = null

    init {
        scope.launch { start() }
        accountDeleting?.let { signal -> scope.launch { signal.events.collect { onAccountDeleting() } } }
    }

    /** "Get started" on the welcome screens: open the app as a guest right away, sign in in the background. */
    fun getStarted() {
        settings.welcomeSeen = true
        settings.onboardingPending = true // M04: a new guest answers the onboarding questions first
        _state.value = LOCAL_GUEST
        scope.launch { lock.withLock { signInAsGuest() } }
    }

    /** Try the pending work again: create the Firebase guest, or POST /v1/me. Call when the app comes back. */
    fun retry() {
        scope.launch {
            lock.withLock {
                val current = _state.value
                val uid = current.accountUid
                when {
                    current is SessionState.Ready && uid == null -> signInAsGuest()

                    uid == null -> Unit

                    // welcome, needs sign-in, loading: nothing pending
                    syncedUid != uid -> auth.currentUser()?.let { settle(it, sync(it, forceRefreshToken = false)) }

                    else -> sendConsentsOf(uid) // no request when nothing is queued
                }
            }
        }
    }

    /**
     * After a link or sign-in (AuthStore): tell the server, with a fresh token so it sees the new provider, then
     * show the account, or the consent step when it still needs it. Returns the POST /v1/me result; a failure is
     * retried later and doesn't undo the sign-in.
     */
    suspend fun onSignedIn(user: AuthUser): ApiResult<MeResponse> = lock.withLock {
        if (consentKnown(user)) _state.value = user.toReady()
        sync(user, forceRefreshToken = true).also { settle(user, it) }
    }

    /**
     * "Continue" on the consent step. The choices are queued on this phone first (works offline, never lost) and
     * the app opens at once; they reach the server now if it already has the user, else after the next sync.
     */
    suspend fun acceptConsents(marketingEmail: Boolean) {
        lock.withLock {
            val needs = _state.value as? SessionState.NeedsConsent ?: return@withLock
            settings.saveConsentedVersions(needs.uid, SignUpConsents.versionKey)
            _state.value =
                SessionState.Ready(needs.uid, isGuest = false, email = needs.email, provider = needs.provider)
            queueAndSend(needs.uid, SignUpConsents.items(marketingEmail))
        }
    }

    /**
     * Records consent choices for the signed-in user. They are queued on this phone first, then sent if the server
     * already has the user; otherwise (offline right after a link) they go after the next successful sync.
     */
    suspend fun recordConsents(items: List<ConsentUpdateItem>) {
        lock.withLock {
            val uid = (_state.value as? SessionState.Ready)?.uid ?: return@withLock // a local guest has no account
            queueAndSend(uid, items)
        }
    }

    private suspend fun queueAndSend(uid: String, items: List<ConsentUpdateItem>) {
        account.queueConsents(uid, items)
        if (syncedUid == uid) sendConsentsOf(uid)
    }

    /**
     * The queue belongs to [uid] but the request carries whoever's token is current: during an account switch Firebase
     * can already be on the next user, so only send while the signed-in user still owns the queue.
     */
    private suspend fun sendConsentsOf(uid: String) {
        if (auth.currentUser()?.uid == uid) account.sendPendingConsents(uid)
    }

    /**
     * Tapping "Sign out" (D1): tries one backup now, then says what is still only on this phone. Backed up → call
     * [signOut]; otherwise show "2 workouts aren't backed up yet" ([Try backup again] calls this again). A guest
     * can't sign in again, so there is nothing to back up to: no backup, and the "Sign out?" warning was the answer.
     */
    suspend fun signOutCheck(): SignOutCheck = if ((_state.value as? SessionState.Ready)?.isGuest == true) {
        SignOutCheck(unsyncedWorkouts = 0, unsyncedChanges = 0)
    } else {
        // not under the lock: it waits on the network
        localData.signOutCheck().copy(hasActiveWorkout = openWorkout.isOpen())
    }

    /**
     * "You have a workout in progress." › [Finish and sign out]: finishes it the normal way, then [signOutCheck] (one
     * backup with the finished workout in it). Backed up → [signOut]; otherwise the "not backed up" dialog (D1).
     */
    suspend fun finishWorkoutAndCheck(): SignOutCheck {
        openWorkout.finishForSignOut()
        return signOutCheck()
    }

    /**
     * Signs out AND removes this phone's workouts (D1: after [signOutCheck] said they are backed up, or the user
     * chose "Sign out and delete"). Order matters: a workout still in progress is finished first ("Your workout in
     * progress will be finished first."), then this phone's device record goes (needs the token), then sign out of
     * Firebase, forget the user's local values, and last remove the workouts (after sync has stopped). A failed
     * device delete never blocks signing out.
     */
    suspend fun signOut() = lock.withLock {
        openWorkout.finishForSignOut()
        _state.value.accountUid?.let { account.removeDevice(it) }
        forgetUser()
        localData.clear()
        _state.value = SessionState.Welcome
    }

    /**
     * "Delete account" confirmed (M17): DELETE /v1/me. Accepted (202) → a workout in progress is finished (like
     * [signOut]), the user is forgotten, every workout on this phone goes, and Welcome shows the notice with the date
     * it will be gone by. Any failure (offline: "You're offline…") changes nothing, the workout in progress included.
     */
    suspend fun deleteAccount(): ApiResult<DataRequestDto> = lock.withLock {
        val uid = (_state.value as? SessionState.Ready)?.uid
            ?: return@withLock ApiResult.Failure(AppError.Api.notSignedIn())
        account.deleteAccount().also { result ->
            if (result is ApiResult.Ok) {
                result.value.dueAt?.let { settings.saveDeletionDueAt(uid, it.toEpochMilliseconds()) }
                openWorkout.finishForSignOut()
                forgetUser()
                localData.clear()
                showWelcome(result.value.dueAt)
            }
        }
    }

    /** The welcome screens showed [welcomeNotice] (it is shown once). */
    fun dismissWelcomeNotice() {
        _welcomeNotice.value = null
    }

    /**
     * The ownership sheet's "Sign in as a@x.com" (D3): signs the current user out but keeps the workouts, which
     * belong to that earlier account, and shows "Please sign in again" for it with its email filled in.
     */
    suspend fun switchToPreviousAccount() = lock.withLock {
        val previous = localData.previousAccount() ?: return@withLock
        _state.value.accountUid?.let { account.removeDevice(it) }
        forgetUser()
        _state.value = SessionState.NeedsSignIn(email = previous.email, provider = previous.provider)
    }

    /**
     * For a sign-in that can switch Firebase to another account (AuthStore): sync stops first (a running run ends, no
     * new one starts) and resumes after. The same guard as [sendConsentsOf]: this phone's outbox and pulled rows
     * belong to the user signed in until now, never to the token of the next one. Not under [lock]: it waits on the
     * network.
     */
    suspend fun <T> whileSyncPaused(block: suspend () -> T): T = localData.whileSyncPaused(block)

    /**
     * "Sign in" or "Start over" on the sign-in-again screen: back to the welcome screens (Sign in is one tap on). The
     * ended account's workouts first follow D3 for "nobody": backed up → removed now, so the next local guest never
     * sees them; not backed up → the ownership sheet asks and this stays put. [Delete them and continue] calls this
     * again; [Sign in as …] is [switchToPreviousAccount].
     */
    suspend fun startOver() = lock.withLock {
        if (_state.value is SessionState.NeedsSignIn && localData.releaseForStartOver()) {
            _state.value = SessionState.Welcome
        }
    }

    /** iOS calls this if the store is ever dropped (Android's app-wide instance lives as long as the process). */
    fun close() = scope.cancel()

    private suspend fun start() = lock.withLock {
        val user = auth.currentUser()
        when {
            user != null -> {
                // Known consents: open the app at once. Otherwise stay on Loading until the server answered.
                if (consentKnown(user)) _state.value = user.toReady()
                settle(user, sync(user, forceRefreshToken = false))
            }

            settings.welcomeSeen -> {
                _state.value = LOCAL_GUEST // an earlier offline "Get started": try the guest sign-in again
                signInAsGuest()
            }

            else -> _state.value = SessionState.Welcome
        }
    }

    private suspend fun signInAsGuest() {
        if ((_state.value as? SessionState.Ready)?.uid != null) return // already done (double tap, retry)
        val outcome = auth.signInAnonymously()
        if (outcome is AuthOutcome.Success) {
            afterSync.forEach { it.onGuestCreated(outcome.user.uid) } // M04: the local guest's answers are its own
            _state.value = outcome.user.toReady()
            sync(outcome.user, forceRefreshToken = false)
        } // otherwise (offline, unavailable) the user stays a local guest and can keep logging workouts
    }

    // A forced refresh that didn't go through (offline right after a link) is remembered in needsFreshToken, so
    // the retry or the next start forces it again instead of posting the cached token of the old provider.
    private suspend fun sync(user: AuthUser, forceRefreshToken: Boolean): ApiResult<MeResponse> {
        val force = forceRefreshToken || settings.needsFreshToken
        val me = account.upsertMe(force)
        if (me is ApiResult.Ok) {
            syncedUid = user.uid
            settings.needsFreshToken = false
            account.registerDevice(user.uid) // best effort; the next sync registers again
            sendConsentsOf(user.uid) // consents queued while the server couldn't be reached
            afterSync.forEach { it.afterSync(user.uid, me.value) } // M04
        } else {
            syncedUid = null // e.g. a link keeps the uid: retry() must still post the new provider
            if (force) settings.needsFreshToken = true
            when {
                me.isAccountDeleting() -> endDeletingAccount(user.uid)
                me.isSessionGone() -> endSession(user)
            }
        }
        return me
    }

    /**
     * After a sync: Ready, or NeedsConsent for an account whose required consents aren't known to be given at the
     * current versions. Unknown and can't ask (offline, server error) = fail-safe: show the consent step; its
     * answer is queued, so nothing breaks offline and the server gets the rows later (history keeps duplicates).
     */
    private suspend fun settle(user: AuthUser, me: ApiResult<MeResponse>) {
        if (_state.value is SessionState.NeedsSignIn || me.isAccountDeleting()) return // sync ended the session
        when (val given = consentGiven(user, me)) {
            null -> endSession(user)
            true -> _state.value = user.toReady()
            false -> _state.value = SessionState.NeedsConsent(user.uid, user.email, user.provider)
        }
    }

    /** True/false = the required consents are (not) given; null = the server refused the session while asking. */
    private suspend fun consentGiven(user: AuthUser, me: ApiResult<MeResponse>): Boolean? {
        if (consentKnown(user)) return true
        val consents = if (me is ApiResult.Ok) account.consents() else null
        val given = (consents as? ApiResult.Ok)?.value?.let(SignUpConsents::areGiven) == true
        if (given) settings.saveConsentedVersions(user.uid, SignUpConsents.versionKey)
        return if (consents?.isSessionGone() == true) null else given
    }

    private fun consentKnown(user: AuthUser) =
        user.isGuest || settings.consentedVersions(user.uid) == SignUpConsents.versionKey

    private val SessionState.accountUid: String?
        get() = when (this) {
            is SessionState.Ready -> uid
            is SessionState.NeedsConsent -> uid
            SessionState.Loading, SessionState.Welcome, is SessionState.NeedsSignIn -> null
        }

    // 401 `unauthenticated` here means ApiClient's refresh-and-retry already failed, or the SDK had no token at all
    // for a user it still has cached (disabled, deleted, revoked: the platform gateways map those to null).
    private fun ApiResult<*>.isSessionGone() =
        ((this as? ApiResult.Failure)?.error as? AppError.Api)?.isUnauthenticated == true

    private fun ApiResult<*>.isAccountDeleting() =
        ((this as? ApiResult.Failure)?.error as? AppError.Api)?.isAccountDeleting == true

    /**
     * The account can't be used any more: forget it on this phone like a sign-out, then ask to sign in again.
     * The device record stays on the server (no valid token to delete it; the 20-device cap retires it). Unlike a
     * sign-out, the workouts and their unsent changes STAY (D3): the same account signing back in carries on
     * syncing them; another account (or "Start over") gets them replaced if backed up, else is asked first.
     */
    private suspend fun endSession(user: AuthUser) {
        forgetUser()
        _state.value = SessionState.NeedsSignIn(email = user.email, provider = user.provider)
    }

    /** Some request got 401 `account_deleting` (signed in on another phone that deleted it): end like a sync would. */
    private suspend fun onAccountDeleting() = lock.withLock {
        _state.value.accountUid?.let { endDeletingAccount(it) } // already ended (the sync's own answer): nothing
    }

    /**
     * The account is being deleted (M17): forget it, remove its workouts from this phone (another account's stay), and
     * show Welcome with the notice. The date is known only on a phone that deleted it (the 401 has none).
     */
    private suspend fun endDeletingAccount(uid: String) {
        val dueAt = settings.deletionDueAt(uid, clock.now())?.let(Instant::fromEpochMilliseconds)
        forgetUser()
        localData.clearIfOwnedBy(uid)
        showWelcome(dueAt)
    }

    private fun showWelcome(deletionDueAt: Instant?) {
        _state.value = SessionState.Welcome
        _welcomeNotice.value =
            deletionDueAt?.let { PrivacyText.deletingNotice(it, zones.zone()) } ?: PrivacyText.DELETING_NOTICE
    }

    private suspend fun forgetUser() {
        auth.signOut()
        secureStore.clearUserScoped()
        settings.clearUserScoped()
        syncedUid = null
        afterSync.forEach { it.onUserForgotten() } // M04
    }

    private fun AuthUser.toReady() =
        SessionState.Ready(uid = uid, isGuest = isGuest, email = email, provider = provider)

    private companion object {
        val LOCAL_GUEST = SessionState.Ready(
            uid = null,
            isGuest = true,
            email = null,
            provider = AuthProvider.ANONYMOUS,
        )
    }
}
