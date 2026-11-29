// State holder for the "One last step" consent screen (both apps), shown while the session is NeedsConsent:
// after every new account (Google, Apple or email, from Create account or the save-progress sheet) and whenever
// the required policy versions changed. Two required ticks (16 or older; Terms and Privacy) and an optional
// marketing tick, never pre-ticked; Continue records them through SessionStore.acceptConsents. No cancel.
package app.yeahbuddy.auth

import app.yeahbuddy.network.ApiResult
import app.yeahbuddy.repository.ConfigRepository
import app.yeahbuddy.session.SessionStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Where "Terms" and "Privacy Policy" link to, from GET /v1/config. */
data class PolicyLinks(val terms: String, val privacy: String)

data class ConsentUiState(
    val ageConfirmed: Boolean = false,
    val termsAccepted: Boolean = false,
    /** Off by default (never pre-ticked, never bundled with the Terms). */
    val marketingOptIn: Boolean = false,
    val busy: Boolean = false,
    /** Null until /v1/config answered (or offline): the words show without links. */
    val links: PolicyLinks? = null,
) {
    /** Continue needs both required ticks; the button stays disabled until then. */
    val canContinue: Boolean get() = ageConfirmed && termsAccepted && !busy
}

class ConsentStore(
    private val session: SessionStore,
    private val config: ConfigRepository,
    private val scope: CoroutineScope = MainScope(), // Android passes viewModelScope; iOS calls close()
) {
    private val _state = MutableStateFlow(ConsentUiState())
    val state: StateFlow<ConsentUiState> = _state.asStateFlow()

    init {
        scope.launch {
            (config.fetchConfig() as? ApiResult.Ok)?.value?.config?.links?.let { links ->
                _state.update { it.copy(links = PolicyLinks(terms = links.terms, privacy = links.privacy)) }
            }
        }
    }

    fun onAgeConfirmedChange(checked: Boolean) = _state.update { it.copy(ageConfirmed = checked) }

    fun onTermsAcceptedChange(checked: Boolean) = _state.update { it.copy(termsAccepted = checked) }

    fun onMarketingOptInChange(checked: Boolean) = _state.update { it.copy(marketingOptIn = checked) }

    /** "Continue": the session records the choices (queued, so offline works) and opens the app. */
    fun accept() {
        val form = _state.value
        if (!form.canContinue) return // also ignores a double tap while the first one runs
        _state.update { it.copy(busy = true) }
        scope.launch {
            try {
                session.acceptConsents(marketingEmail = form.marketingOptIn)
            } finally {
                _state.update { it.copy(busy = false) }
            }
        }
    }

    /** iOS calls this when the screen goes away (Android's viewModelScope cancels itself). */
    fun close() = scope.cancel()
}
