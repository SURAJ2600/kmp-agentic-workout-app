// CSRF: a write with the admin's cookie but without BOTH proofs (our exact Origin and the session's token) is refused
// and changes nothing. Checked on sign-out (a session-only route) and on the code check (before the second step).
// Editor routes use the same gate; ExerciseEditorIT repeats one case there.
package app.yeahbuddy.server.admin

import io.ktor.client.request.forms.submitForm
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.parameters
import org.junit.jupiter.api.Test
import org.testcontainers.junit.jupiter.Testcontainers
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

@Testcontainers(disabledWithoutDocker = true)
class CsrfIT {

    private val h = AdminHarness()

    private fun stillSignedIn(session: TestSession) = h.sql { AdminSessionStore.find(session.cookie, h.now()) }

    @Test
    fun signOut_withBothProofs_works() = h.app { client ->
        val session = h.signedIn()

        val response = client.post("/logout") { write(session) }

        assertEquals("/login", response.headers[HttpHeaders.Location])
        assertNull(stillSignedIn(session))
    }

    @Test
    fun signOut_withoutTheToken_orWithAWrongOne_isBlocked() = h.app { client ->
        val session = h.signedIn()
        val other = h.signedIn(name = "other")

        listOf<Pair<String, io.ktor.client.request.HttpRequestBuilder.() -> Unit>>(
            "no token" to {
                session(session)
                header(HttpHeaders.Origin, TEST_ORIGIN)
            },
            "wrong token" to {
                session(session)
                header(HttpHeaders.Origin, TEST_ORIGIN)
                header(Csrf.HEADER, session.csrf.dropLast(1) + "x")
            },
            "another session's token" to {
                session(session)
                header(HttpHeaders.Origin, TEST_ORIGIN)
                header(Csrf.HEADER, other.csrf)
            },
        ).forEach { (case, setup) ->
            assertEquals(HttpStatusCode.Forbidden, client.post("/logout", setup).status, case)
            assertNotNull(stillSignedIn(session), case)
        }
    }

    @Test
    fun signOut_fromAnotherOrigin_orWithoutOrigin_isBlocked_evenWithTheToken() = h.app { client ->
        val session = h.signedIn()

        val evil = client.post("/logout") {
            session(session)
            header(Csrf.HEADER, session.csrf)
            header(HttpHeaders.Origin, "https://evil.example")
        }
        val none = client.post("/logout") {
            session(session)
            header(Csrf.HEADER, session.csrf)
        }

        assertEquals(HttpStatusCode.Forbidden, evil.status)
        assertEquals(HttpStatusCode.Forbidden, none.status)
        assertNotNull(stillSignedIn(session))
    }

    @Test
    fun codeCheck_withoutTheToken_isBlocked_andNotCountedAsAnAttempt() = h.app { client ->
        val secret = Totp.newSecret()
        val id = h.createAdmin(h.email("mfa"), totpSecret = secret)
        val session = h.session(id, mfa = false)

        val response = client.submitForm("/mfa", parameters { append("code", "000000") }) {
            session(session)
            header(HttpHeaders.Origin, TEST_ORIGIN)
        }

        assertEquals(HttpStatusCode.Forbidden, response.status)
        assertEquals(0.toShort(), h.adminRow(id)[AdminUsers.mfaFailedCount])
    }
}
