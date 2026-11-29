// FirebaseAuthGateway.idToken against a MockK FirebaseAuth: a user the server side disabled, deleted or signed out
// everywhere (FirebaseAuthInvalidUserException) has no token, like on iOS, so the session ends as "Please sign in
// again" instead of crashing; no connection stays an IOException (TokenProvider's "offline").
package app.yeahbuddy.android.auth

import com.google.android.gms.tasks.Tasks
import com.google.firebase.FirebaseNetworkException
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseAuthInvalidUserException
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.auth.GetTokenResult
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

@RunWith(RobolectricTestRunner::class)
class FirebaseAuthGatewayTest {

    private val user = mockk<FirebaseUser>()
    private val gateway = FirebaseAuthGateway(mockk<FirebaseAuth> { every { currentUser } returns user })

    private fun tokenFails(e: Exception) = every { user.getIdToken(true) } returns Tasks.forException(e)

    @Test
    fun given_userDisabledOrDeletedOrRevoked_when_idToken_then_null() = runTest {
        listOf("ERROR_USER_DISABLED", "ERROR_USER_NOT_FOUND", "ERROR_USER_TOKEN_EXPIRED").forEach { code ->
            tokenFails(FirebaseAuthInvalidUserException(code, "gone"))

            assertNull(gateway.idToken(forceRefresh = true), code)
        }
    }

    @Test
    fun given_noConnection_when_idToken_then_ioException() = runTest {
        tokenFails(FirebaseNetworkException("offline"))

        assertFailsWith<IOException> { gateway.idToken(forceRefresh = true) }
    }

    @Test
    fun given_validUser_when_idToken_then_token() = runTest {
        every { user.getIdToken(true) } returns Tasks.forResult(mockk<GetTokenResult> { every { token } returns "t" })

        assertEquals("t", gateway.idToken(forceRefresh = true))
    }
}
