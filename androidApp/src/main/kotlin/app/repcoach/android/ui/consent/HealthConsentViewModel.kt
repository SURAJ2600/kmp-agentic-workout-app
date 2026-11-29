// Android ViewModel around the shared HealthConsentStore (s-consent). It also loads the privacy-policy link from
// GET /v1/config, like "One last step" does; without it (offline) the link is simply not shown.
package app.repcoach.android.ui.consent

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.repcoach.network.ApiResult
import app.repcoach.onboarding.OnboardingGate
import app.repcoach.profile.HealthConsentEvent
import app.repcoach.profile.HealthConsentStore
import app.repcoach.profile.HealthConsentUiState
import app.repcoach.profile.ProfileRepository
import app.repcoach.repository.ConfigRepository
import app.repcoach.session.SessionStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

class HealthConsentViewModel(
    session: SessionStore,
    profiles: ProfileRepository,
    gate: OnboardingGate,
    config: ConfigRepository,
) : ViewModel() {
    private val store = HealthConsentStore(session, profiles, gate, viewModelScope)

    val state: StateFlow<HealthConsentUiState> = store.state
    val events: Flow<HealthConsentEvent> = store.events

    private val _privacyUrl = MutableStateFlow<String?>(null)

    /** Null until /v1/config answered. */
    val privacyUrl: StateFlow<String?> = _privacyUrl.asStateFlow()

    init {
        viewModelScope.launch {
            (config.fetchConfig() as? ApiResult.Ok)?.value?.config?.links?.privacy?.let { _privacyUrl.value = it }
        }
    }

    fun onAgeConfirmedChange(checked: Boolean) = store.onAgeConfirmedChange(checked)

    fun agree() = store.agree()

    fun notNow() = store.notNow()
}
