// Firebase Android SDK exceptions → the shared AuthOutcome, so the shared AuthStore decides what the user sees.
// Order matters: the weak-password exception is a kind of invalid-credentials exception, so it is checked first.
package app.yeahbuddy.android.auth

import app.yeahbuddy.auth.AuthOutcome
import app.yeahbuddy.auth.IdpCredential
import app.yeahbuddy.auth.IdpProvider
import com.google.firebase.FirebaseNetworkException
import com.google.firebase.auth.FirebaseAuthException
import com.google.firebase.auth.FirebaseAuthInvalidCredentialsException
import com.google.firebase.auth.FirebaseAuthInvalidUserException
import com.google.firebase.auth.FirebaseAuthUserCollisionException
import com.google.firebase.auth.FirebaseAuthWeakPasswordException

/** [idp] is the Google/Apple provider of the attempt, or null for guest and email calls. */
internal fun Exception.toAuthOutcome(idp: IdpProvider?): AuthOutcome = when (this) {
    is FirebaseAuthUserCollisionException -> collision(idp)

    is FirebaseAuthWeakPasswordException -> AuthOutcome.WeakPassword

    // Wrong password, unknown email (enumeration protection makes them look the same) or a disabled user.
    // For Google/Apple it means the provider's token was rejected: not the user's typing, so a generic failure.
    is FirebaseAuthInvalidCredentialsException, is FirebaseAuthInvalidUserException ->
        if (idp == null) AuthOutcome.InvalidCredentials else AuthOutcome.Failed(errorCodeOf(this))

    is FirebaseNetworkException -> AuthOutcome.Offline

    else -> AuthOutcome.Failed(errorCodeOf(this))
}

private fun FirebaseAuthUserCollisionException.collision(idp: IdpProvider?): AuthOutcome {
    // That Google/Apple account already has its own user: offer to switch, signing in with the SDK's credential.
    val updated = updatedCredential
    val provider = updated?.let { credential ->
        IdpProvider.entries.firstOrNull { it.firebaseId == credential.provider }
    }
    return when {
        updated != null && provider != null ->
            AuthOutcome.CredentialInUse(IdpCredential(provider = provider, platformCredential = updated))

        errorCode == ERROR_ACCOUNT_EXISTS_WITH_DIFFERENT_CREDENTIAL -> AuthOutcome.AccountExistsWithDifferentCredential

        // Linking email: that email has an account, so Sign in. Linking Google/Apple: the email belongs to an
        // account made with another method, so point to it rather than to an email form the user never filled.
        errorCode == ERROR_EMAIL_ALREADY_IN_USE ->
            if (idp == null) AuthOutcome.EmailInUse else AuthOutcome.AccountExistsWithDifferentCredential

        else -> AuthOutcome.Failed(errorCode)
    }
}

/** Logs only (never shown): the SDK's error code, or the exception's class name. */
private fun errorCodeOf(e: Exception): String = (e as? FirebaseAuthException)?.errorCode ?: e.javaClass.simpleName

private const val ERROR_EMAIL_ALREADY_IN_USE = "ERROR_EMAIL_ALREADY_IN_USE"
private const val ERROR_ACCOUNT_EXISTS_WITH_DIFFERENT_CREDENTIAL = "ERROR_ACCOUNT_EXISTS_WITH_DIFFERENT_CREDENTIAL"
