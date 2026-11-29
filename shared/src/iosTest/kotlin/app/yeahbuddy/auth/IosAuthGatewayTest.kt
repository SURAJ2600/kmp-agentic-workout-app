// IosAuthGateway turns the Swift callback bridge into suspend functions. A Kotlin fake plays the Swift side.
package app.yeahbuddy.auth

import app.yeahbuddy.model.account.AuthProvider
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class IosAuthGatewayTest {

    private class FakeBridge :
        IosAuthBridge,
        IosIdpBridge {
        var user: AuthUser? = null
        var outcome: AuthOutcome = AuthOutcome.Success(AuthUser("u1", AuthProvider.ANONYMOUS))
        var token = IosIdToken(token = "t1")
        val calls = mutableListOf<String>()

        /** When true, completions are kept here instead of being called (to finish them later). */
        var hold = false
        val held = mutableListOf<() -> Unit>()

        private fun <T> answer(completion: (T) -> Unit, value: T) {
            if (hold) held += { completion(value) } else completion(value)
        }

        override fun currentUser() = user

        override fun signInAnonymously(completion: (AuthOutcome) -> Unit) {
            calls += "anonymous"
            answer(completion, outcome)
        }

        override fun linkWithEmail(email: String, password: String, completion: (AuthOutcome) -> Unit) {
            calls += "linkEmail($email)"
            answer(completion, outcome)
        }

        override fun signInWithEmail(email: String, password: String, completion: (AuthOutcome) -> Unit) {
            calls += "signInEmail($email)"
            answer(completion, outcome)
        }

        override fun linkWithIdp(credential: IdpCredential, completion: (AuthOutcome) -> Unit) {
            calls += "linkIdp(${credential.provider})"
            answer(completion, outcome)
        }

        override fun signInWithIdp(credential: IdpCredential, completion: (AuthOutcome) -> Unit) {
            calls += "signInIdp(${credential.provider})"
            answer(completion, outcome)
        }

        override fun idToken(forceRefresh: Boolean, completion: (IosIdToken) -> Unit) {
            calls += "idToken($forceRefresh)"
            answer(completion, token)
        }

        override fun signOut() {
            calls += "signOut"
        }

        override fun credential(provider: IdpProvider, completion: (IdpResult) -> Unit) {
            calls += "credential($provider)"
            answer(completion, IdpResult.Ok(IdpCredential(provider, idToken = "apple-token")))
        }
    }

    private val bridge = FakeBridge()
    private val gateway = IosAuthGateway(bridge)

    @Test
    fun given_bridgeOutcomes_when_called_then_passedThrough() = runTest {
        val credential = IdpCredential(IdpProvider.APPLE, idToken = "x")

        assertEquals(bridge.outcome, gateway.signInAnonymously())
        bridge.outcome = AuthOutcome.EmailInUse
        assertEquals(AuthOutcome.EmailInUse, gateway.linkWithEmail("a@b.c", "password1"))
        bridge.outcome = AuthOutcome.InvalidCredentials
        assertEquals(AuthOutcome.InvalidCredentials, gateway.signInWithEmail("a@b.c", "x"))
        bridge.outcome = AuthOutcome.CredentialInUse(credential)
        assertEquals(AuthOutcome.CredentialInUse(credential), gateway.linkWithIdp(credential))
        bridge.outcome = AuthOutcome.Cancelled
        assertEquals(AuthOutcome.Cancelled, gateway.signInWithIdp(credential))
        gateway.signOut()

        assertEquals(
            listOf(
                "anonymous",
                "linkEmail(a@b.c)",
                "signInEmail(a@b.c)",
                "linkIdp(APPLE)",
                "signInIdp(APPLE)",
                "signOut",
            ),
            bridge.calls,
        )
    }

    @Test
    fun given_token_when_idToken_then_returned_andForceFlagPassed() = runTest {
        assertEquals("t1", gateway.idToken(forceRefresh = true))
        bridge.token = IosIdToken(token = null)
        assertNull(gateway.idToken(forceRefresh = false))
        assertEquals(listOf("idToken(true)", "idToken(false)"), bridge.calls)
    }

    @Test
    fun given_offline_when_idToken_then_ioException_soApiClientReportsOffline() = runTest {
        bridge.token = IosIdToken(token = null, isOffline = true)

        assertFailsWith<IOException> { gateway.idToken(forceRefresh = true) }
    }

    @Test
    fun given_currentUser_when_asked_then_fromBridge() = runTest {
        bridge.user = AuthUser("u9", AuthProvider.GOOGLE, "e@x.test")

        assertEquals(bridge.user, gateway.currentUser())
    }

    @Test
    fun given_callCancelled_when_lateCallbackArrives_then_ignored() = runTest {
        bridge.hold = true
        val call = async { gateway.signInAnonymously() }
        runCurrent()

        call.cancel()
        runCurrent()
        bridge.held.single().invoke() // Firebase answers after the screen went away: must not crash

        assertTrue(call.isCancelled)
    }

    @Test
    fun given_idpBridge_when_credential_then_resultPassedThrough() = runTest {
        val result = IosIdpCredentialSource(bridge).credential(IdpProvider.APPLE)

        assertEquals(IdpResult.Ok(IdpCredential(IdpProvider.APPLE, idToken = "apple-token")), result)
    }
}
