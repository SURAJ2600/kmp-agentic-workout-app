// Android ViewModel around the shared AuthStore (save-progress sheet, Create account, Sign in). All the logic is
// in :shared; viewModelScope cancels the store's work when the screen leaves.
package app.yeahbuddy.android.ui.auth

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.yeahbuddy.auth.AuthGateway
import app.yeahbuddy.auth.AuthStore
import app.yeahbuddy.auth.AuthUiState
import app.yeahbuddy.auth.IdpCredentialSource
import app.yeahbuddy.auth.IdpProvider
import app.yeahbuddy.session.SessionStore
import kotlinx.coroutines.flow.StateFlow

class AuthViewModel(auth: AuthGateway, idp: IdpCredentialSource, session: SessionStore) : ViewModel() {
    private val store = AuthStore(auth, idp, session, viewModelScope)

    val state: StateFlow<AuthUiState> = store.state

    fun onEmailChange(email: String) = store.onEmailChange(email)

    fun onPasswordChange(password: String) = store.onPasswordChange(password)

    fun createAccount() = store.createAccount()

    fun signInWithEmail() = store.signInWithEmail()

    /** Save progress / Create account: link Google or Apple to the guest. */
    fun continueWith(provider: IdpProvider) = store.continueWith(provider)

    /** Sign in: sign in with Google or Apple. */
    fun signInWith(provider: IdpProvider) = store.signInWith(provider)

    fun confirmSwitch() = store.confirmSwitch()

    fun cancelSwitch() = store.cancelSwitch()

    fun navigationHandled() = store.navigationHandled()
}
