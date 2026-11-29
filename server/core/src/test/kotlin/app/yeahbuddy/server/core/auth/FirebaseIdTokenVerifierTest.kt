// Maps the Admin SDK's answers: caller token problems -> InvalidIdTokenException (401); our own failures
// (e.g. Google's public keys can't be fetched) are rethrown (500). The real SDK runs in FirebaseEmulatorIT.
package app.yeahbuddy.server.core.auth

import com.google.firebase.ErrorCode
import com.google.firebase.auth.AuthErrorCode
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseAuthException
import com.google.firebase.auth.FirebaseToken
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertSame

class FirebaseIdTokenVerifierTest {

    private val auth = mockk<FirebaseAuth>()
    private val verifier = FirebaseIdTokenVerifier(auth)

    private fun authError(code: AuthErrorCode?) =
        FirebaseAuthException(ErrorCode.INVALID_ARGUMENT, "nope", null, null, code)

    @Test
    fun validToken_becomesVerifiedUser_withProviderFromIdentities() = runTest {
        val token = mockk<FirebaseToken> {
            every { uid } returns "u1"
            every { email } returns "a@example.test"
            every { isEmailVerified } returns true
            every { claims } returns mapOf(
                "firebase" to
                    mapOf("sign_in_provider" to "anonymous", "identities" to mapOf("google.com" to listOf("g1"))),
                "auth_time" to java.math.BigDecimal(1_763_000_000), // the SDK parses JSON numbers as BigDecimal
            )
        }
        every { auth.verifyIdToken("t", true) } returns token

        assertEquals(
            VerifiedUser(
                "u1",
                "google",
                "a@example.test",
                true,
                signInProvider = "anonymous",
                authTime = Instant.ofEpochSecond(1_763_000_000),
            ),
            verifier.verify("t", checkRevoked = true),
        )
    }

    @Test
    fun callerTokenProblems_areInvalidIdToken() = runTest {
        listOf(
            AuthErrorCode.INVALID_ID_TOKEN,
            AuthErrorCode.EXPIRED_ID_TOKEN,
            AuthErrorCode.REVOKED_ID_TOKEN,
            AuthErrorCode.USER_DISABLED,
        ).forEach { code ->
            every { auth.verifyIdToken("t", false) } throws authError(code)
            assertFailsWith<InvalidIdTokenException>(code.name) { verifier.verify("t") }
        }
        every { auth.verifyIdToken("", false) } throws IllegalArgumentException("empty")
        assertFailsWith<InvalidIdTokenException> { verifier.verify("") }
    }

    @Test
    fun ourOwnFailures_areRethrown_notA401() = runTest {
        val keysDown = authError(AuthErrorCode.CERTIFICATE_FETCH_FAILED)
        every { auth.verifyIdToken("t", false) } throws keysDown

        assertSame(keysDown, assertFailsWith<FirebaseAuthException> { verifier.verify("t") })

        every { auth.verifyIdToken("t", false) } throws authError(null)
        assertFailsWith<FirebaseAuthException> { verifier.verify("t") }
    }
}
