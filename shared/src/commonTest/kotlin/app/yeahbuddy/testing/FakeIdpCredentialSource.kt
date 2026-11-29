// Test double for IdpCredentialSource: hands out [next], or a fake emulator-style token for the provider.
package app.yeahbuddy.testing

import app.yeahbuddy.auth.IdpCredential
import app.yeahbuddy.auth.IdpCredentialSource
import app.yeahbuddy.auth.IdpProvider
import app.yeahbuddy.auth.IdpResult

class FakeIdpCredentialSource(var next: IdpResult? = null) : IdpCredentialSource {
    val asked = mutableListOf<IdpProvider>()

    override suspend fun credential(provider: IdpProvider): IdpResult {
        asked += provider
        return next ?: IdpResult.Ok(IdpCredential(provider, idToken = "fake-${provider.name.lowercase()}"))
    }
}
