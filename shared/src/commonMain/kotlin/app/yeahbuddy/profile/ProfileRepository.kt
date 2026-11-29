// The user's onboarding answers, body stats, units and health consent on this phone, and their trip to the server.
// Like an Android Repository with a tiny "run when connected" queue (think WorkManager): every change is saved
// encrypted on the phone first (SecureStore, never AppSettings: it holds health data), then uploaded in a fixed
// order once the user has a server account:
//   1. the consent decision (PUT /v1/me/consents), so the server already knows the answer
//   2. units (PATCH /v1/me)
//   3. answers and body stats (PATCH /v1/me/profile); the server refuses health data without a current consent.
// A local guest (offline "Get started", no uid yet) can finish onboarding: the upload has no owner until the guest's
// own anonymous account adopts it (when it is created, or at its first sync). Any other account that signs in drops
// it: a guest's answers and consent decision are never sent as an existing account's (a "no" would wipe its data).
// It is also where the workout code (M05) reads the unit set weights show in and the body weight calories use.
package app.yeahbuddy.profile

import app.yeahbuddy.account.AccountRepository
import app.yeahbuddy.account.PolicyVersions
import app.yeahbuddy.account.SignUpConsents
import app.yeahbuddy.crash.CrashReporter
import app.yeahbuddy.model.account.AuthProvider
import app.yeahbuddy.model.account.ConsentDto
import app.yeahbuddy.model.account.ConsentKinds
import app.yeahbuddy.model.account.ConsentUpdateItem
import app.yeahbuddy.model.account.HealthAiPolicy
import app.yeahbuddy.model.account.MeResponse
import app.yeahbuddy.model.account.ProfileDto
import app.yeahbuddy.model.account.Units
import app.yeahbuddy.model.account.UpdateMeRequest
import app.yeahbuddy.model.account.UpdateProfileRequest
import app.yeahbuddy.network.ApiClient
import app.yeahbuddy.network.ApiResult
import app.yeahbuddy.network.AppError
import app.yeahbuddy.network.apiCode
import app.yeahbuddy.platform.CurrentYear
import app.yeahbuddy.security.SecureKeys
import app.yeahbuddy.security.SecureStore
import app.yeahbuddy.session.SessionSyncHook
import app.yeahbuddy.settings.AppSettings
import app.yeahbuddy.units.BodyWeightSource
import app.yeahbuddy.units.UnitsSource
import app.yeahbuddy.units.WeightUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json

/** How heights are shown ([AppSettings.heightUnit]); the server always stores cm. */
object HeightUnits {
    const val CM = "cm"
    const val FT_IN = "ft_in"
}

/** What the app knows about the user's profile right now (cached encrypted, so it opens offline). */
@Serializable
data class ProfileSnapshot(
    /** The uid these values belong to; null for a local guest (only its own anonymous account adopts them). */
    val owner: String? = null,
    /** Answers and body stats. Body stats only while [healthConsent] is current; never injuries. */
    val profile: ProfileDto = ProfileDto(),
    /** One of [Units]; null = not known yet. */
    val weightUnit: String? = null,
    val healthConsent: HealthConsentState = HealthConsentState.NOT_ASKED,
    /** "I'm 16 or older" is known to be recorded at the current version. */
    val ageConfirmed: Boolean = false,
    /** True/false = onboarding is (not) finished; null = unknown (offline with nothing cached). */
    val onboardingDone: Boolean? = null,
    /**
     * M17: the switches of [OptionalConsents.KINDS] that are on (granted at the current version). Never answered = off
     * (opt-in): analytics, ad tracking and marketing email only record the choice for now.
     */
    val optionalConsents: Set<String> = emptySet(),
) {
    /** These values count for [uid]: its own, or a local guest's (no owner) while [isGuest]. */
    fun belongsTo(uid: String?, isGuest: Boolean): Boolean = ownedBy(owner, uid, isGuest)
}

/** A value of [owner] counts for [uid]: the same user, or a local guest's (owner null) for a guest [uid] only. */
internal fun ownedBy(owner: String?, uid: String?, isGuest: Boolean): Boolean =
    owner == uid || (owner == null && isGuest)

/** M17: the consents Privacy & data switches besides health_ai, with the text version each one records. */
object OptionalConsents {
    val VERSIONS: Map<String, String> = mapOf(
        ConsentKinds.ANALYTICS to PolicyVersions.ANALYTICS,
        ConsentKinds.AD_TRACKING to PolicyVersions.AD_TRACKING,
        ConsentKinds.MARKETING_EMAIL to PolicyVersions.MARKETING_EMAIL,
    )
    val KINDS: Set<String> = VERSIONS.keys

    /** The kinds whose latest row is a grant of the current text. */
    fun granted(consents: List<ConsentDto>): Set<String> = consents.filter { it.kind in KINDS }
        .groupBy { it.kind }.mapValues { (_, rows) -> rows.maxBy { it.createdAt } }
        .filterValues { it.granted && it.policyVersion == VERSIONS[it.kind] }.keys
}

/** Result of [ProfileRepository.saveProfile]. */
sealed interface ProfileSaveResult {
    /** Saved on the phone; it reaches the server now or after the next sync. */
    data object Saved : ProfileSaveResult

    /** It carries health data but the health consent isn't current: nothing was saved. Show s-consent. */
    data object NeedsHealthConsent : ProfileSaveResult

    /** [field] breaks a ProfileRules rule: nothing was saved. */
    data class Invalid(val field: String) : ProfileSaveResult
}

/** What waits for the server, saved encrypted until it got there. */
@Serializable
internal data class PendingProfileUpload(
    /** Whose it is; null = a local guest's, adopted only by that guest's own anonymous account. */
    val owner: String? = null,
    val consents: List<ConsentUpdateItem> = emptyList(),
    val units: String? = null,
    val patch: UpdateProfileRequest? = null,
) {
    val isEmpty: Boolean get() = consents.isEmpty() && units == null && patch == null

    /** The health decision not confirmed by the server yet, if any. */
    val healthDecision: ConsentUpdateItem? get() = consents.lastOrNull { it.kind == ConsentKinds.HEALTH_AI }
}

/** A PATCH /v1/me/profile the server refused (400). Field names only: values may be health data. */
class ProfileUploadRejected(fields: List<String>, requestId: String?) :
    Exception("PATCH /v1/me/profile rejected (validation_failed) fields=${fields.joinToString(",")} request=$requestId")

@Suppress("TooManyFunctions") // one function per profile action; the upload steps are private
class ProfileRepository(
    private val api: ApiClient,
    private val account: AccountRepository,
    private val secureStore: SecureStore,
    private val settings: AppSettings,
    private val crash: CrashReporter,
    private val currentYear: CurrentYear,
    private val scope: CoroutineScope = MainScope(), // app-wide (Koin single): uploads outlive the screen that asked
) : SessionSyncHook,
    UnitsSource,
    BodyWeightSource {

    private val _snapshot = MutableStateFlow(ProfileSnapshot())
    val snapshot: StateFlow<ProfileSnapshot> = _snapshot.asStateFlow()

    /** One of [Units]; kg until the server or the user said otherwise. M05 shows set weights in it. */
    val weightUnit: StateFlow<String> =
        _snapshot.map { it.weightUnit ?: Units.KG }.stateIn(scope, SharingStarted.Eagerly, Units.KG)

    /** [weightUnit] for the workout code (M05): set weights show, step and are typed in it. */
    override val unit: StateFlow<WeightUnit> =
        _snapshot.map { if (it.weightUnit == Units.LB) WeightUnit.LB else WeightUnit.KG }
            .stateIn(scope, SharingStarted.Eagerly, WeightUnit.KG)

    private val heightUnitChoice = MutableStateFlow(settings.heightUnit)

    private val _healthConsentSent = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

    /**
     * M11: a health decision just reached the server. The snapshot already showed it (it changes on the phone first),
     * so screens that ask the server for health data (the Memory count) ask again now: before, they got a 403.
     */
    val healthConsentSent: SharedFlow<Unit> = _healthConsentSent

    /** One of [HeightUnits]: the user's choice, else feet-inches for lb users and cm for everyone else. */
    val heightUnit: StateFlow<String> = combine(heightUnitChoice, weightUnit) { choice, weight ->
        choice ?: if (weight == Units.LB) HeightUnits.FT_IN else HeightUnits.CM
    }.stateIn(scope, SharingStarted.Eagerly, settings.heightUnit ?: HeightUnits.CM)

    // stateLock guards the snapshot and the pending upload (memory + SecureStore) and is never held across a network
    // call, so saving never waits for a slow request. flushLock lets one upload run at a time.
    private val stateLock = Mutex()
    private val flushLock = Mutex()
    private var loaded = false
    private var pending: PendingProfileUpload? = null

    // Which signed-in user's turn it is: onUserForgotten (sign-out) bumps it. An upload remembers it when it starts
    // and, once a request answers, writes nothing if it changed: a late answer never lands in the next user's state.
    private var session = 0

    init {
        scope.launch { stateLock.withLock { ensureLoaded() } }
    }

    /** The body weight for calorie maths, or null without a current health consent (callers use a default). */
    override fun bodyWeightKg(): Double? = _snapshot.value.takeIf { it.healthConsent.isCurrent }?.profile?.weightKg

    /** s-consent shows the unticked "I'm 16 or older" box unless the user is known to have confirmed it. */
    fun needsAgeCheck(uid: String?): Boolean = !_snapshot.value.ageConfirmed &&
        (uid == null || settings.consentedVersions(uid) != SignUpConsents.versionKey)

    /**
     * Saves [request] on this phone and uploads it for [uid] (null = a local guest: after its first sync).
     * Health data needs a current consent; [completesOnboarding] also marks onboarding done on this phone.
     */
    suspend fun saveProfile(
        uid: String?,
        request: UpdateProfileRequest,
        completesOnboarding: Boolean = false,
    ): ProfileSaveResult {
        val result = stateLock.withLock {
            ensureLoaded()
            when {
                ProfileRules.touchesHealthData(request) && !_snapshot.value.healthConsent.isCurrent ->
                    ProfileSaveResult.NeedsHealthConsent

                else -> when (val checked = ProfileRules.validate(request, currentYear.get())) {
                    is ProfileValidation.Invalid -> ProfileSaveResult.Invalid(checked.field)

                    is ProfileValidation.Valid -> {
                        queue(uid) { it.copy(patch = (it.patch ?: UpdateProfileRequest()).then(checked.request)) }
                        updateSnapshot {
                            it.copy(
                                profile = it.profile.with(checked.request),
                                onboardingDone = if (completesOnboarding) true else it.onboardingDone,
                            )
                        }
                        if (completesOnboarding) settings.onboardingPending = false
                        ProfileSaveResult.Saved
                    }
                }
            }
        }
        if (result == ProfileSaveResult.Saved) uid?.let(::requestFlush)
        return result
    }

    /**
     * The answer on s-consent, or the Privacy switch turned off (withdraw: [granted] false). A "no" also removes
     * health data waiting for upload and from this phone; the server wipes its copy. [confirmAge] also records
     * "I'm 16 or older". Not for "Not now" on a re-consent prompt: that records nothing.
     */
    suspend fun recordHealthConsent(uid: String?, granted: Boolean, confirmAge: Boolean) {
        stateLock.withLock {
            ensureLoaded()
            val items = buildList {
                add(ConsentUpdateItem(ConsentKinds.HEALTH_AI, granted, HealthAiPolicy.VERSION))
                if (confirmAge) add(ConsentUpdateItem(ConsentKinds.AGE_CONFIRMED, true, PolicyVersions.AGE))
            }
            val kinds = items.map { it.kind }.toSet()
            queue(uid) { upload ->
                upload.copy(
                    consents = upload.consents.filterNot { it.kind in kinds } + items,
                    patch = if (granted) upload.patch else upload.patch?.let(ProfileRules::withoutHealthData),
                )
            }
            updateSnapshot {
                it.copy(
                    healthConsent = if (granted) GRANTED else DECLINED,
                    ageConfirmed = it.ageConfirmed || confirmAge,
                    profile = if (granted) it.profile else it.profile.withoutHealthData(),
                )
            }
        }
        uid?.let(::requestFlush)
    }

    /**
     * M17: a Privacy & data switch of [OptionalConsents.KINDS]: shown at once, queued like every consent (survives an
     * offline phone and an app restart) and sent in the background.
     */
    suspend fun recordOptionalConsent(uid: String?, kind: String, granted: Boolean) {
        val version = requireNotNull(OptionalConsents.VERSIONS[kind]) { "not an optional consent" }
        stateLock.withLock {
            ensureLoaded()
            val item = ConsentUpdateItem(kind, granted, version)
            queue(uid) { upload -> upload.copy(consents = upload.consents.filterNot { it.kind == kind } + item) }
            updateSnapshot { it.copy(optionalConsents = it.optionalConsents.with(kind, granted)) }
        }
        uid?.let(::requestFlush)
    }

    /**
     * M17: reads the consent history again (Privacy & data opens), so a choice made on another phone shows. Choices
     * not uploaded yet stay on top. False when it couldn't be read (offline): the cached switches stay.
     */
    suspend fun refreshConsents(): Boolean {
        val started = stateLock.withLock { session }
        val consents = account.consents() as? ApiResult.Ok ?: return false
        return inSession(started) { applyConsents(consents.value) } != null
    }

    /** Profile › Units (kg/lb): shown at once, sent with PATCH /v1/me. */
    suspend fun setWeightUnit(uid: String?, units: String) {
        require(units == Units.KG || units == Units.LB) { "units must be kg or lb" }
        stateLock.withLock {
            ensureLoaded()
            queue(uid) { it.copy(units = units) }
            updateSnapshot { it.copy(weightUnit = units) }
        }
        uid?.let(::requestFlush)
    }

    /** How heights are shown (one of [HeightUnits]); a display choice on this phone only. */
    fun setHeightUnit(unit: String) {
        require(unit == HeightUnits.CM || unit == HeightUnits.FT_IN) { "unknown height unit" }
        settings.heightUnit = unit
        heightUnitChoice.value = unit
    }

    /** Uploads what waits for [uid] in the background (the caller's screen may close meanwhile). */
    private fun requestFlush(uid: String) {
        scope.launch { flush(uid) }
    }

    /**
     * Sends what waits for [uid], in order: consents → units → profile. Stops at the first step that can't reach
     * the server (kept for the next sync). Returns the health decision the server confirmed now, if any.
     */
    suspend fun flush(uid: String): HealthConsentState? = flushLock.withLock { upload(uid) }

    private suspend fun upload(uid: String): HealthConsentState? {
        val (upload, started) = stateLock.withLock { claim(uid) to session }
        if (upload == null) return null
        return if (sendConsents(uid, upload, started)) {
            if (sendUnits(upload.units, started)) sendPatch(started)
            upload.healthDecision?.let { if (it.granted) GRANTED else DECLINED }
        } else {
            null
        }
    }

    /**
     * After every sync: the server's profile, units and consent replace the cache (local changes not uploaded yet
     * stay on top), then what waits is uploaded in the background. Values of another account, or a local guest's
     * when [uid] isn't a guest, are dropped first. Runs inside the session's lock, so it never waits for the upload:
     * a slow network must not hold up a sign-out or the next sign-in.
     */
    override suspend fun afterSync(uid: String, me: MeResponse) {
        val started = stateLock.withLock {
            ensureLoaded()
            takeOver(uid, isGuest = me.user.authProvider == AuthProvider.ANONYMOUS)
            applyServer(uid, me)
            session
        }
        scope.launch { uploadAndReadHistory(uid, me.access.consentRequired, started) }
    }

    // Under the flush lock: no other upload slips in between this one and the history read it decides on.
    private suspend fun uploadAndReadHistory(uid: String, consentRequired: Boolean, started: Int) = flushLock.withLock {
        val decided = upload(uid)
        val unsent = stateLock.withLock { pending?.healthDecision != null }
        if (decided == null && !unsent && consentRequired) {
            // Not current: ask the history whether it's never asked, declined, or agreed to an older text.
            val consents = account.consents()
            if (consents is ApiResult.Ok) inSession(started) { applyConsents(consents.value) }
        }
    }

    /** The local guest's anonymous account exists now: what the guest saved offline is its own. */
    override suspend fun onGuestCreated(uid: String) {
        stateLock.withLock {
            ensureLoaded()
            takeOver(uid, isGuest = true)
        }
    }

    /** Sign-out: SecureStore's user values are already wiped; forget the copies in memory too. */
    override suspend fun onUserForgotten() {
        stateLock.withLock {
            session++
            pending = null
            _snapshot.value = ProfileSnapshot()
            secureStore.delete(PENDING_KEY)
            secureStore.delete(SNAPSHOT_KEY)
        }
    }

    // ---- upload steps (no lock held while a request runs) ----

    /**
     * PUT /v1/me/consents with [upload]'s decisions, and with any queued by an earlier flush that couldn't reach the
     * server: the profile must never go before the consent it depends on. True when the server has them all.
     */
    private suspend fun sendConsents(uid: String, upload: PendingProfileUpload, started: Int): Boolean {
        if (upload.consents.isNotEmpty()) account.queueConsents(uid, upload.consents)
        val sent = account.sendPendingConsents(uid)
        if (sent is ApiResult.Failure) {
            if (sent.isRefusal()) onConsentsRefused(uid, upload, started)
            return false
        }
        val decision = upload.healthDecision
        return inSession(started) {
            edit { it.copy(consents = it.consents - upload.consents.toSet()) }
            decision?.let { d -> updateSnapshot { it.copy(healthConsent = if (d.granted) GRANTED else DECLINED) } }
            true
        }?.also { if (decision != null) _healthConsentSent.tryEmit(Unit) } ?: false
    }

    /**
     * M17: the server refused queued consents for good (403: a health grant; 400: the batch) and the account queue
     * dropped them: they leave this upload too (else every flush queues them again), then the history decides.
     */
    private suspend fun onConsentsRefused(uid: String, upload: PendingProfileUpload, started: Int) {
        val queued = account.queuedConsents(uid).toSet()
        val dropped = upload.consents.filterNot { it in queued }.toSet()
        inSession(started) { edit { it.copy(consents = it.consents - dropped) } }
        (account.consents() as? ApiResult.Ok)?.let { inSession(started) { applyConsents(it.value) } }
    }

    private fun ApiResult.Failure.isRefusal() = (error as? AppError.Api)?.httpStatus.let {
        it == AppError.Api.HTTP_FORBIDDEN || it == AppError.Api.HTTP_BAD_REQUEST
    }

    /** PATCH /v1/me with the units; true when nothing (more) waits for it. */
    private suspend fun sendUnits(units: String?, started: Int): Boolean {
        if (units == null) return true
        val result = api.updateMe(UpdateMeRequest(units = units))
        val done = result is ApiResult.Ok || result.apiCode() == AppError.Api.VALIDATION_FAILED
        return done && inSession(started) { edit { if (it.units == units) it.copy(units = null) else it } } != null
    }

    /**
     * PATCH /v1/me/profile. A 403 (consent not current any more) drops the health part and sends the rest once;
     * a 400 drops it (retrying can't help); offline or a server error keeps it for the next sync.
     */
    private suspend fun sendPatch(started: Int, consentRefused: Boolean = false) {
        val patch = inSession(started) { pending?.patch } ?: return
        val result = api.updateProfile(patch)
        val error = (result as? ApiResult.Failure)?.error as? AppError.Api
        when {
            result is ApiResult.Ok -> inSession(started) { onPatchSaved(patch, result.value) }

            error?.code == AppError.Api.CONSENT_REQUIRED && !consentRefused -> {
                inSession(started) { onConsentRefused() } ?: return
                sendPatch(started, consentRefused = true)
                // Ask the history whether it was withdrawn or an older text: the UI asks differently.
                (account.consents() as? ApiResult.Ok)?.let { inSession(started) { applyConsents(it.value) } }
            }

            error?.code == AppError.Api.VALIDATION_FAILED -> {
                crash.record(ProfileUploadRejected(patch.fieldNames(), error.requestId))
                inSession(started) { edit { if (it.patch == patch) it.copy(patch = null) else it } }
            }

            else -> Unit // offline, server error, no account yet: kept for the next sync
        }
    }

    /** [change] under the state lock, unless the user was forgotten since [started]: then nothing, and null. */
    private suspend fun <T : Any> inSession(started: Int, change: suspend () -> T?): T? =
        stateLock.withLock { if (session == started) change() else null }

    // ---- state changes (call with stateLock held) ----

    /**
     * The pending upload of [uid], or null if nothing of theirs waits. Anyone else's is left alone (an upload that
     * started late for an earlier user must not drop the current one's); [takeOver] drops it when [uid] syncs.
     */
    private suspend fun claim(uid: String): PendingProfileUpload? {
        ensureLoaded()
        return pending?.takeIf { it.owner == uid }
    }

    /**
     * From now on the values on this phone are [uid]'s: a local guest's (no owner) are adopted only when [uid] is a
     * guest ([isGuest]: its own anonymous account); anything else that isn't [uid]'s is dropped.
     */
    private suspend fun takeOver(uid: String, isGuest: Boolean) {
        val snapshot = _snapshot.value
        setSnapshot(if (snapshot.belongsTo(uid, isGuest)) snapshot.copy(owner = uid) else ProfileSnapshot())
        pending?.let { upload -> savePending(upload.copy(owner = uid).takeIf { ownedBy(upload.owner, uid, isGuest) }) }
    }

    private suspend fun onPatchSaved(sent: UpdateProfileRequest, saved: ProfileDto) {
        edit { if (it.patch == sent) it.copy(patch = null) else it }
        updateSnapshot {
            val profile = saved.copy(injuries = null).with(pending?.patch ?: UpdateProfileRequest())
            it.copy(
                profile = if (it.healthConsent.isCurrent) profile else profile.withoutHealthData(),
                onboardingDone = saved.onboardingCompletedAt != null || it.onboardingDone == true,
            )
        }
    }

    // The server says the consent isn't current (an older text, or withdrawn on another phone): keep the rest.
    private suspend fun onConsentRefused() {
        edit { it.copy(patch = it.patch?.let(ProfileRules::withoutHealthData)?.takeUnless(::isBlank)) }
        updateSnapshot {
            it.copy(
                profile = it.profile.withoutHealthData(),
                healthConsent = if (it.healthConsent.isCurrent) NEEDS_RECONSENT else it.healthConsent,
            )
        }
    }

    // Call after takeOver(uid): what still waits is uid's.
    private suspend fun applyServer(uid: String, me: MeResponse) {
        val local = pending?.takeIf { it.owner == uid }
        val decision = local?.healthDecision
        val consent = when {
            decision != null -> if (decision.granted) GRANTED else DECLINED

            !me.access.consentRequired -> GRANTED

            _snapshot.value.healthConsent.isCurrent -> NEEDS_RECONSENT

            // Not current: only the history (read next) tells "never asked" from a "no" or an older text. Until then
            // keep a known answer that "Not now" can't harm; never a cached "not asked" (a fresh install's default).
            _snapshot.value.healthConsent in safeWhileUnread -> _snapshot.value.healthConsent

            else -> HealthConsentState.UNKNOWN
        }
        val profile = me.profile.copy(injuries = null).with(local?.patch ?: UpdateProfileRequest())
        updateSnapshot {
            it.copy(
                owner = uid,
                profile = if (consent.isCurrent) profile else profile.withoutHealthData(),
                weightUnit = local?.units ?: me.user.units,
                healthConsent = consent,
                onboardingDone = me.profile.onboardingCompletedAt != null ||
                    local?.patch?.onboardingCompletedAt != null || it.onboardingDone == true,
            )
        }
    }

    private suspend fun applyConsents(consents: List<ConsentDto>) {
        // Optional switches: the server's, with the phone's choices not uploaded yet on top.
        val unsent = pending?.consents.orEmpty().filter { it.kind in OptionalConsents.KINDS }
        val optional = unsent.fold(OptionalConsents.granted(consents)) { on, item -> on.with(item.kind, item.granted) }
        updateSnapshot { it.copy(optionalConsents = optional) }
        if (pending?.healthDecision != null) return // the phone's newer answer wins until the server has it
        val state = HealthConsentState.from(consents)
        val age = consents.filter { it.kind == ConsentKinds.AGE_CONFIRMED }.maxByOrNull { it.createdAt }
        updateSnapshot {
            it.copy(
                healthConsent = state,
                ageConfirmed = it.ageConfirmed || (age?.granted == true && age.policyVersion == PolicyVersions.AGE),
                profile = if (state.isCurrent) it.profile else it.profile.withoutHealthData(),
            )
        }
    }

    private suspend fun queue(uid: String?, change: (PendingProfileUpload) -> PendingProfileUpload) {
        // uid null = a local guest: its changes wait without an owner. A save never adopts someone else's upload:
        // only takeOver() hands a local guest's to its own anonymous account.
        val current = pending?.takeIf { it.owner == uid } ?: PendingProfileUpload(owner = uid)
        savePending(change(current))
    }

    private suspend fun edit(change: (PendingProfileUpload) -> PendingProfileUpload) {
        pending?.let { savePending(change(it)) }
    }

    private suspend fun savePending(upload: PendingProfileUpload?) {
        pending = upload?.takeUnless { it.isEmpty }
        pending?.let { secureStore.write(PENDING_KEY, json.encodeToString(it)) } ?: secureStore.delete(PENDING_KEY)
    }

    private suspend fun updateSnapshot(change: (ProfileSnapshot) -> ProfileSnapshot) =
        setSnapshot(change(_snapshot.value))

    private suspend fun setSnapshot(snapshot: ProfileSnapshot) {
        _snapshot.value = snapshot
        secureStore.write(SNAPSHOT_KEY, json.encodeToString(snapshot))
    }

    private suspend fun ensureLoaded() {
        if (loaded) return
        loaded = true
        pending = secureStore.read(PENDING_KEY)?.let { decodeOrNull<PendingProfileUpload>(it) }
        secureStore.read(SNAPSHOT_KEY)?.let { decodeOrNull<ProfileSnapshot>(it) }?.let { _snapshot.value = it }
    }

    private inline fun <reified T> decodeOrNull(stored: String): T? = try {
        json.decodeFromString<T>(stored)
    } catch (ignored: SerializationException) {
        null // written by an older app version: start empty rather than crash
    }

    private companion object {
        val SNAPSHOT_KEY = SecureKeys.user("profile")
        val PENDING_KEY = SecureKeys.user("profile_pending")
        val GRANTED = HealthConsentState.GRANTED
        val DECLINED = HealthConsentState.DECLINED
        val NEEDS_RECONSENT = HealthConsentState.NEEDS_RECONSENT
        val safeWhileUnread = setOf(DECLINED, NEEDS_RECONSENT)
        val json = Json { ignoreUnknownKeys = true }

        fun isBlank(request: UpdateProfileRequest) = request == UpdateProfileRequest()
    }
}

/** [newer]'s set fields over this request's. */
internal fun UpdateProfileRequest.then(newer: UpdateProfileRequest) = UpdateProfileRequest(
    goal = newer.goal ?: goal,
    experience = newer.experience ?: experience,
    daysPerWeek = newer.daysPerWeek ?: daysPerWeek,
    sessionMinutes = newer.sessionMinutes ?: sessionMinutes,
    locationType = newer.locationType ?: locationType,
    trainingDays = newer.trainingDays ?: trainingDays,
    heightCm = newer.heightCm ?: heightCm,
    weightKg = newer.weightKg ?: weightKg,
    birthYear = newer.birthYear ?: birthYear,
    sex = newer.sex ?: sex,
    injuries = newer.injuries ?: injuries,
    onboardingCompletedAt = newer.onboardingCompletedAt ?: onboardingCompletedAt,
)

/** This profile with [patch]'s set fields applied. Injuries are never kept on the phone after upload. */
internal fun ProfileDto.with(patch: UpdateProfileRequest) = ProfileDto(
    goal = patch.goal ?: goal,
    experience = patch.experience ?: experience,
    daysPerWeek = patch.daysPerWeek ?: daysPerWeek,
    sessionMinutes = patch.sessionMinutes ?: sessionMinutes,
    locationType = patch.locationType ?: locationType,
    trainingDays = patch.trainingDays ?: trainingDays,
    heightCm = patch.heightCm ?: heightCm,
    weightKg = patch.weightKg ?: weightKg,
    birthYear = patch.birthYear ?: birthYear,
    sex = patch.sex ?: sex,
    onboardingCompletedAt = patch.onboardingCompletedAt ?: onboardingCompletedAt,
)

private fun Set<String>.with(kind: String, on: Boolean) = if (on) this + kind else this - kind

internal fun ProfileDto.withoutHealthData() = copy(heightCm = null, weightKg = null, birthYear = null, sex = null)

/** Names of the fields that are set, for error reports (never the values). */
internal fun UpdateProfileRequest.fieldNames(): List<String> = listOfNotNull(
    "goal".takeIf { goal != null },
    "experience".takeIf { experience != null },
    "daysPerWeek".takeIf { daysPerWeek != null },
    "sessionMinutes".takeIf { sessionMinutes != null },
    "locationType".takeIf { locationType != null },
    "trainingDays".takeIf { trainingDays != null },
    "heightCm".takeIf { heightCm != null },
    "weightKg".takeIf { weightKg != null },
    "birthYear".takeIf { birthYear != null },
    "sex".takeIf { sex != null },
    "injuries".takeIf { injuries != null },
    "onboardingCompletedAt".takeIf { onboardingCompletedAt != null },
)
