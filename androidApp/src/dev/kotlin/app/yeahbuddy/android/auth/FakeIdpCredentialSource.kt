// DEV BUILDS ONLY (src/dev): stands in for the real Google and Apple sign-in sheets, which need OAuth client IDs
// and an Apple team (M19). It asks for an email in the "Emulator account" dialog and makes the fake ID token the
// Auth emulator accepts: plain JSON {"sub","email","email_verified"}. The same email gives the same account.
package app.yeahbuddy.android.auth

import app.yeahbuddy.auth.IdpCredential
import app.yeahbuddy.auth.IdpCredentialSource
import app.yeahbuddy.auth.IdpProvider
import app.yeahbuddy.auth.IdpResult
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject
import java.security.MessageDigest

class FakeIdpCredentialSource : IdpCredentialSource {

    /** A sign-in waiting for the dialog. The dialog shows while this is set and calls [answer]. */
    class Request internal constructor(val provider: IdpProvider) {
        internal val email = CompletableDeferred<String?>()
    }

    private val _pending = MutableStateFlow<Request?>(null)
    val pending: StateFlow<Request?> = _pending.asStateFlow()

    override suspend fun credential(provider: IdpProvider): IdpResult {
        val request = Request(provider)
        _pending.value = request
        return try {
            val email = request.email.await()?.trim()
            if (email.isNullOrEmpty()) {
                IdpResult.Cancelled
            } else {
                IdpResult.Ok(IdpCredential(provider = provider, idToken = fakeIdToken(provider, email)))
            }
        } finally {
            _pending.compareAndSet(request, null) // also when the caller is cancelled
        }
    }

    /** The dialog's answer: an email, or null when the user cancelled. */
    fun answer(email: String?) {
        _pending.value?.email?.complete(email)
    }
}

/** The emulator's fake IdP token. `sub` is the provider's user id: stable per provider + email. */
internal fun fakeIdToken(provider: IdpProvider, email: String): String {
    val normalized = email.trim().lowercase()
    val digest = MessageDigest.getInstance("SHA-256").digest(normalized.toByteArray())
    val sub = "${provider.name.lowercase()}-" + digest.take(SUB_BYTES).joinToString("") { "%02x".format(it) }
    return JSONObject()
        .put("sub", sub)
        .put("email", normalized)
        .put("email_verified", true)
        .toString()
}

private const val SUB_BYTES = 10
