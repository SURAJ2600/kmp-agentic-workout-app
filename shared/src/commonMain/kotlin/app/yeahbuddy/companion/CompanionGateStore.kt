// What the Companion tab shows first (M10): the save-progress sheet for a guest, the health consent, the setup screen,
// a "paused"/"not available"/"offline" notice, or the chat. Re-decided whenever the session or the consent changes,
// and on refresh() (after setup saved, or the user came back to the tab), and when the companion was reset (M17).
package app.yeahbuddy.companion

import app.yeahbuddy.model.companion.StreamErrorCode
import app.yeahbuddy.network.ApiResult
import app.yeahbuddy.network.AppError
import app.yeahbuddy.profile.HealthConsentState
import app.yeahbuddy.session.SessionState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch

sealed interface CompanionGate {
    data object Loading : CompanionGate

    /** Not an account: the existing save-progress sheet (M10 D4). */
    data object Guest : CompanionGate

    /** No current health_ai consent: the consent gate (CompanionText.CONSENT_DECLINED_*), then s-consent. */
    data object NeedsConsent : CompanionGate

    /** No companion yet: the setup screen. */
    data object NeedsSetup : CompanionGate

    /** The kill switch or spend guard is on, or the server failed: [text], try later. */
    data class Paused(val text: String) : CompanionGate

    /** Not on this build or server yet (402 before M08, or a server without M10): [text]. */
    data class Unavailable(val text: String) : CompanionGate

    /** No connection and nothing cached: [text]. */
    data class Offline(val text: String) : CompanionGate

    data object Ready : CompanionGate
}

class CompanionGateStore(
    private val repo: CompanionRepository,
    session: Flow<SessionState>,
    consent: Flow<HealthConsentState>,
    /** Sends a consent the phone still queues (given offline) and re-reads it; called once on a server 403. */
    private val consentFlush: suspend () -> Unit = {},
    private val scope: CoroutineScope = MainScope(), // Android passes viewModelScope; iOS calls close()
) {
    private val _state = MutableStateFlow<CompanionGate>(CompanionGate.Loading)
    val state: StateFlow<CompanionGate> = _state.asStateFlow()

    private var inputs: Pair<SessionState, HealthConsentState>? = null
    private var job: Job? = null

    init {
        scope.launch {
            combine(session, consent) { s, c -> s to c }.distinctUntilChanged().collect {
                inputs = it
                refresh()
            }
        }
        scope.launch { repo.resets.drop(1).collect { refresh() } }
    }

    /** Decides again (after setup saved, consent given, or the tab came back). */
    fun refresh() {
        val (session, consent) = inputs ?: return
        job?.cancel()
        job = scope.launch { _state.value = decide(session, consent) }
    }

    /** iOS calls this when the tab goes away (Android's viewModelScope cancels itself). */
    fun close() = scope.cancel()

    private suspend fun decide(session: SessionState, consent: HealthConsentState): CompanionGate = when {
        session !is SessionState.Ready -> CompanionGate.Loading
        session.isGuest || session.uid == null -> CompanionGate.Guest
        !consent.isCurrent -> CompanionGate.NeedsConsent
        else -> fromServer(retriedConsent = false)
    }

    private suspend fun fromServer(retriedConsent: Boolean): CompanionGate = when (val result = repo.companion()) {
        is ApiResult.Ok -> if (result.value != null) CompanionGate.Ready else setupOrUnavailable()

        is ApiResult.Failure -> {
            val code = (result.error as? AppError.Api)?.code
            if (code == CompanionErrorCode.CONSENT_REQUIRED && !retriedConsent) {
                consentFlush() // a consent given offline may still be queued
                fromServer(retriedConsent = true)
            } else {
                fromFailure(result.error)
            }
        }
    }

    /** A 404 for the companion is "none yet" on an M10 server, or no M10 at all: the personas tell them apart. */
    private suspend fun setupOrUnavailable(): CompanionGate = when (val personas = repo.personas()) {
        is ApiResult.Ok -> CompanionGate.NeedsSetup
        is ApiResult.Failure -> fromFailure(personas.error)
    }

    private fun fromFailure(error: AppError): CompanionGate {
        val name = repo.cachedCompanion()?.name ?: CompanionText.DEFAULT_NAME
        return when (gateOf(error)) {
            GateFailure.GUEST -> CompanionGate.Guest

            GateFailure.CONSENT -> CompanionGate.NeedsConsent

            GateFailure.UNAVAILABLE -> CompanionGate.Unavailable(CompanionText.UNAVAILABLE)

            // Offline with a companion cached: the chat opens (its banner says offline when sending fails).
            GateFailure.OFFLINE -> if (repo.cachedCompanion() != null) {
                CompanionGate.Ready
            } else {
                CompanionGate.Offline(CompanionText.offline(name))
            }

            GateFailure.PAUSED -> CompanionGate.Paused(CompanionText.paused(name))
        }
    }

    private enum class GateFailure { GUEST, CONSENT, UNAVAILABLE, OFFLINE, PAUSED }

    private fun gateOf(error: AppError): GateFailure = when {
        error == AppError.Offline -> GateFailure.OFFLINE
        error !is AppError.Api -> GateFailure.PAUSED
        error.code == CompanionErrorCode.ACCOUNT_REQUIRED -> GateFailure.GUEST
        error.code == CompanionErrorCode.CONSENT_REQUIRED -> GateFailure.CONSENT
        error.code in UNAVAILABLE_CODES || error.httpStatus == NOT_FOUND -> GateFailure.UNAVAILABLE
        else -> GateFailure.PAUSED // companion_paused, model_unavailable, 5xx: try again later
    }

    private companion object {
        const val NOT_FOUND = 404
        val UNAVAILABLE_CODES = setOf(StreamErrorCode.SUBSCRIPTION_REQUIRED, StreamErrorCode.CREDITS_EXHAUSTED)
    }
}
