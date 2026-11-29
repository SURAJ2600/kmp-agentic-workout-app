// What a sign-in, link or sign-up attempt ended with. Platform gateways map their SDK's errors to these, so the
// shared AuthStore decides what the user sees (and tests can drive every case with a fake gateway).
package app.yeahbuddy.auth

sealed interface AuthOutcome {
    data class Success(val user: AuthUser) : AuthOutcome

    /**
     * Linking failed because that Google/Apple account already belongs to another user. [credential] is the
     * SDK's "updated credential": signing in with it switches to that account (the guest's data stays behind).
     */
    data class CredentialInUse(val credential: IdpCredential) : AuthOutcome

    /** Linking email failed: an account with this email exists. The app offers Sign in instead. */
    data object EmailInUse : AuthOutcome

    /** Wrong email or password (with email-enumeration protection Firebase can't say which). */
    data object InvalidCredentials : AuthOutcome

    data object WeakPassword : AuthOutcome

    /** The email exists with another sign-in method (e.g. Google). The only time we may say "use that button". */
    data object AccountExistsWithDifferentCredential : AuthOutcome

    data object Offline : AuthOutcome

    /** The user closed the Google/Apple sheet. Not an error: show nothing. */
    data object Cancelled : AuthOutcome

    /** This build can't sign in (e.g. staging/prod before their Firebase projects exist, M19). */
    data object Unavailable : AuthOutcome

    /** Anything else. [reason] is for logs only, never shown to the user. */
    data class Failed(val reason: String) : AuthOutcome
}
