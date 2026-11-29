// Android ViewModel around the shared ConsentStore ("One last step"). The store loads the Terms/Privacy links from
// GET /v1/config and records the ticks through the session; viewModelScope cancels its work when the screen leaves.
package app.repcoach.android.ui.auth

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.repcoach.auth.ConsentStore
import app.repcoach.auth.ConsentUiState
import app.repcoach.repository.ConfigRepository
import app.repcoach.session.SessionStore
import kotlinx.coroutines.flow.StateFlow

class ConsentViewModel(session: SessionStore, config: ConfigRepository) : ViewModel() {
    private val store = ConsentStore(session, config, viewModelScope)

    val state: StateFlow<ConsentUiState> = store.state

    fun onAgeConfirmedChange(checked: Boolean) = store.onAgeConfirmedChange(checked)

    fun onTermsAcceptedChange(checked: Boolean) = store.onTermsAcceptedChange(checked)

    fun onMarketingOptInChange(checked: Boolean) = store.onMarketingOptInChange(checked)

    fun accept() = store.accept()
}
