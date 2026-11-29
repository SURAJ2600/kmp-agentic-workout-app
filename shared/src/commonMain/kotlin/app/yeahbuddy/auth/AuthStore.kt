// State holder for the save-progress sheet, Create account and Sign in screens (both apps). Holds the form,
// validates it, runs the Firebase call through AuthGateway and turns the outcome into what the screen shows.
// Every action ignores taps while one is running, so a double tap can't link twice.
package app.yeahbuddy.auth

import app.yeahbuddy.session.SessionStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** A problem with one form field, shown under it. */
enum class FieldError { REQUIRED, INVALID_EMAIL, PASSWORD_TOO_SHORT }

/** A message for the whole form (banner/snackbar). Each app maps it to its localized text. */
enum class AuthMessage {
    /** "Wrong email or password. If you signed up with Google or Apple, use that button." (decision 2) */
    WRONG_EMAIL_OR_PASSWORD,

    /** The SDK said this email signed up with another method: "You signed up with Google or Apple…". */
    USE_OTHER_SIGN_IN_METHOD,
    WEAK_PASSWORD,

    /** "Signing in needs a connection." */
    NO_CONNECTION,

    /** This build can't sign in yet (staging/prod until M19). */
    SIGN_IN_UNAVAILABLE,
    SOMETHING_WENT_WRONG,
}

/** Where the screen should go next; the screen calls [AuthStore.navigationHandled] after acting on it. */
sealed interface AuthNavigation {
    /** Signed in or linked: close the auth screens. */
    data object Done : AuthNavigation

    /** Linking email failed because the email has an account: open Sign in with it filled in. */
    data class GoToSignIn(val email: String) : AuthNavigation
}

data class AuthUiState(
    val email: String = "",
    val password: String = "",
    val emailError: FieldError? = null,
    val passwordError: FieldError? = null,
    val busy: Boolean = false,
    val message: AuthMessage? = null,
    /** "That account already exists. Switch to it? You can add this phone's workouts next." (M06, D2) */
    val switchAccountPrompt: IdpProvider? = null,
    val navigation: AuthNavigation? = null,
) {
    /**
     * Create account is enabled once both fields are filled; the email and password rules are checked on tap, so
     * the user sees which one is wrong. The consents come after, on the consent step (SessionState.NeedsConsent).
     */
    val canCreateAccount: Boolean get() = email.isNotBlank() && password.isNotEmpty() && !busy
}

@Suppress("TooManyFunctions") // one public function per user intent (each field, tick and button), like a ViewModel
class AuthStore(
    private val auth: AuthGateway,
    private val idp: IdpCredentialSource,
    private val session: SessionStore,
    private val scope: CoroutineScope = MainScope(), // Android passes viewModelScope; iOS calls close()
) {
    private val _state = MutableStateFlow(AuthUiState())
    val state: StateFlow<AuthUiState> = _state.asStateFlow()

    // The collision's "updated credential", kept here (not in the UI state) until the user confirms the switch.
    private var pendingSwitch: IdpCredential? = null

    fun onEmailChange(email: String) = _state.update { it.copy(email = email, emailError = null, message = null) }

    fun onPasswordChange(password: String) =
        _state.update { it.copy(password = password, passwordError = null, message = null) }

    /** Create account: link email + password to the guest (same UID); the consent step follows. */
    fun createAccount() {
        val form = _state.value
        if (!form.canCreateAccount) return
        val emailError = emailError(form.email)
        val passwordError = if (form.password.length < MIN_PASSWORD_LENGTH) FieldError.PASSWORD_TOO_SHORT else null
        if (emailError != null || passwordError != null) {
            _state.update { it.copy(emailError = emailError, passwordError = passwordError) }
            return
        }
        runBusy {
            if (ensureGuest()) handle(auth.linkWithEmail(form.email.trim(), form.password))
        }
    }

    /** Sign in with email + password (replaces the guest on this phone). */
    fun signInWithEmail() {
        val form = _state.value
        val emailError = if (form.email.isBlank()) FieldError.REQUIRED else emailError(form.email)
        val passwordError = if (form.password.isEmpty()) FieldError.REQUIRED else null
        if (emailError != null || passwordError != null) {
            _state.update { it.copy(emailError = emailError, passwordError = passwordError) }
            return
        }
        runBusy { handle(session.whileSyncPaused { auth.signInWithEmail(form.email.trim(), form.password) }) }
    }

    /**
     * "Continue with Google/Apple" on the save-progress sheet or Create account: link it to the guest. Records no
     * consent: a new account gets the consent step from the session (SessionState.NeedsConsent).
     */
    fun continueWith(provider: IdpProvider) = runBusy {
        val credential = credential(provider) ?: return@runBusy
        if (ensureGuest()) handle(auth.linkWithIdp(credential))
    }

    /** "Continue with Google/Apple" on Sign in. */
    fun signInWith(provider: IdpProvider) = runBusy {
        val credential = credential(provider) ?: return@runBusy
        handle(session.whileSyncPaused { auth.signInWithIdp(credential) })
    }

    /** "Switch to that account": sign in with the collision's credential. */
    fun confirmSwitch() {
        val credential = pendingSwitch ?: return
        runBusy {
            pendingSwitch = null
            _state.update { it.copy(switchAccountPrompt = null) }
            handle(session.whileSyncPaused { auth.signInWithIdp(credential) })
        }
    }

    fun cancelSwitch() {
        pendingSwitch = null
        _state.update { it.copy(switchAccountPrompt = null) }
    }

    fun messageShown() = _state.update { it.copy(message = null) }

    fun navigationHandled() = _state.update { it.copy(navigation = null) }

    /** iOS calls this when the screen goes away (Android's viewModelScope cancels itself). */
    fun close() = scope.cancel()

    // An exception the platform mapping missed ends as "Something went wrong", never as a crash: the scope is
    // viewModelScope on Android, and an uncaught exception there would kill the app.
    @Suppress("TooGenericExceptionCaught")
    private fun runBusy(block: suspend () -> Unit) {
        if (_state.value.busy) return // double tap while the first one runs
        _state.update { it.copy(busy = true, message = null) }
        scope.launch {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (ignored: Exception) {
                show(AuthMessage.SOMETHING_WENT_WRONG)
            } finally {
                _state.update { it.copy(busy = false) }
            }
        }
    }

    private suspend fun credential(provider: IdpProvider): IdpCredential? =
        when (val result = idp.credential(provider)) {
            is IdpResult.Ok -> result.credential
            IdpResult.Cancelled -> null
            IdpResult.Unavailable -> null.also { show(AuthMessage.SIGN_IN_UNAVAILABLE) }
            is IdpResult.Failed -> null.also { show(AuthMessage.SOMETHING_WENT_WRONG) }
        }

    /** Linking needs a Firebase guest; a local (offline) guest gets one first. False if that failed. */
    private suspend fun ensureGuest(): Boolean {
        if (auth.currentUser() != null) return true
        val outcome = auth.signInAnonymously()
        if (outcome !is AuthOutcome.Success) handle(outcome)
        return outcome is AuthOutcome.Success
    }

    private suspend fun handle(outcome: AuthOutcome) {
        when (outcome) {
            is AuthOutcome.Success -> finish(outcome.user)

            is AuthOutcome.CredentialInUse -> {
                pendingSwitch = outcome.credential
                _state.update { it.copy(switchAccountPrompt = outcome.credential.provider) }
            }

            AuthOutcome.EmailInUse ->
                _state.update { it.copy(navigation = AuthNavigation.GoToSignIn(it.email.trim()), password = "") }

            AuthOutcome.InvalidCredentials -> show(AuthMessage.WRONG_EMAIL_OR_PASSWORD)

            AuthOutcome.AccountExistsWithDifferentCredential -> show(AuthMessage.USE_OTHER_SIGN_IN_METHOD)

            AuthOutcome.WeakPassword -> show(AuthMessage.WEAK_PASSWORD)

            AuthOutcome.Offline -> show(AuthMessage.NO_CONNECTION)

            AuthOutcome.Unavailable -> show(AuthMessage.SIGN_IN_UNAVAILABLE)

            is AuthOutcome.Failed -> show(AuthMessage.SOMETHING_WENT_WRONG)

            AuthOutcome.Cancelled -> Unit
        }
    }

    private suspend fun finish(user: AuthUser) {
        // Fresh token → POST /v1/me → device → the session shows the app or the consent step. If the POST failed
        // (offline), the link still stands.
        session.onSignedIn(user)
        _state.update { it.copy(navigation = AuthNavigation.Done, password = "") }
    }

    private fun show(message: AuthMessage) = _state.update { it.copy(message = message) }

    private fun emailError(email: String): FieldError? =
        if (EMAIL.matches(email.trim())) null else FieldError.INVALID_EMAIL

    private companion object {
        const val MIN_PASSWORD_LENGTH = 8

        // Deliberately loose: something@something.tld. Firebase is the real judge.
        val EMAIL = Regex("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$")
    }
}
