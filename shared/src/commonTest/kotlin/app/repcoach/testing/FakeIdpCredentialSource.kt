// Test double for IdpCredentialSource: hands out [next], or a fake emulator-style token for the provider.
package app.repcoach.testing

import app.repcoach.auth.IdpCredential
import app.repcoach.auth.IdpCredentialSource
import app.repcoach.auth.IdpProvider
import app.repcoach.auth.IdpResult

class FakeIdpCredentialSource(var next: IdpResult? = null) : IdpCredentialSource {
    val asked = mutableListOf<IdpProvider>()

    override suspend fun credential(provider: IdpProvider): IdpResult {
        asked += provider
        return next ?: IdpResult.Ok(IdpCredential(provider, idToken = "fake-${provider.name.lowercase()}"))
    }
}
