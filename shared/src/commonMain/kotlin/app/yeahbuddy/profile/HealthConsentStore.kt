// State holder for the health-data consent screen (s-consent): in onboarding before the injury and body questions,
// from Profile before body stats, and as the re-consent prompt after the text changed. Two equal buttons, nothing
// pre-ticked. Users without a recorded "I'm 16 or older" see an unticked box that "I agree" waits for.
package app.yeahbuddy.profile

import app.yeahbuddy.onboarding.OnboardingGate
import app.yeahbuddy.session.SessionState
import app.yeahbuddy.session.SessionStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class HealthConsentUiState(
    /** Show the unticked "I'm 16 or older" box (the owner's answer 1). */
    val showAgeCheck: Boolean = false,
    val ageConfirmed: Boolean = false,
    /** The user agreed to an older text: "Not now" keeps their data unused and records nothing. */
    val isReconsent: Boolean = false,
    val busy: Boolean = false,
) {
    val canAgree: Boolean get() = (!showAgeCheck || ageConfirmed) && !busy
}

sealed interface HealthConsentEvent {
    /** Recorded: continue to the injury questions / body stats. */
    data object Agreed : HealthConsentEvent

    /** Close the screen (onboarding skips the injury and body questions). */
    data object NotNow : HealthConsentEvent
}

class HealthConsentStore(
    private val session: SessionStore,
    private val profiles: ProfileRepository,
    private val gate: OnboardingGate,
    private val scope: CoroutineScope = MainScope(), // Android passes viewModelScope; iOS calls close()
) {
    private val _state = MutableStateFlow(
        HealthConsentUiState(
            showAgeCheck = profiles.needsAgeCheck(uid()),
            isReconsent = profiles.snapshot.value.healthConsent == HealthConsentState.NEEDS_RECONSENT,
        ),
    )
    val state: StateFlow<HealthConsentUiState> = _state.asStateFlow()

    private val _events = Channel<HealthConsentEvent>(Channel.BUFFERED)
    val events: Flow<HealthConsentEvent> = _events.receiveAsFlow()

    fun onAgeConfirmedChange(checked: Boolean) = _state.update { it.copy(ageConfirmed = checked) }

    /** "I agree": records health_ai (+ age_confirmed when the box was shown) at the current versions. */
    fun agree() {
        val form = _state.value
        if (!form.canAgree) return // also ignores a double tap
        _state.update { it.copy(busy = true) }
        scope.launch {
            try {
                profiles.recordHealthConsent(uid(), granted = true, confirmAge = form.showAgeCheck)
                _events.send(HealthConsentEvent.Agreed)
            } finally {
                _state.update { it.copy(busy = false) }
            }
        }
    }

    /**
     * "Not now". The first time it is asked this records a "no" (health_ai=false); on a re-consent prompt it records
     * nothing and wipes nothing, it just isn't asked again until the next app open; after an earlier "no", or while
     * the history is unknown (it might hold data the server keeps), nothing.
     */
    fun notNow() {
        if (_state.value.busy) return
        _state.update { it.copy(busy = true) }
        scope.launch {
            try {
                when (profiles.snapshot.value.healthConsent) {
                    HealthConsentState.NOT_ASKED -> profiles.recordHealthConsent(
                        uid(),
                        granted = false,
                        confirmAge = false,
                    )

                    HealthConsentState.NEEDS_RECONSENT -> gate.dismissReconsent()

                    HealthConsentState.GRANTED, HealthConsentState.DECLINED, HealthConsentState.UNKNOWN -> Unit
                }
                _events.send(HealthConsentEvent.NotNow)
            } finally {
                _state.update { it.copy(busy = false) }
            }
        }
    }

    /** iOS calls this when the screen goes away (Android's viewModelScope cancels itself). */
    fun close() = scope.cancel()

    private fun uid(): String? = (session.state.value as? SessionState.Ready)?.uid
}
