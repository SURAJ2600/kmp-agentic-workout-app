// POST /session: each sign-in rule on its own. Every rejected case uses a token that passes ALL the other rules, so
// a test fails if (and only if) its rule is removed. Each rejection must also leave a `sign_in.failed` audit row.
package app.yeahbuddy.server.admin

import io.ktor.client.HttpClient
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.junit.jupiter.api.Test
import org.testcontainers.junit.jupiter.Testcontainers
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

@Testcontainers(disabledWithoutDocker = true)
class AdminAuthIT {

    private val h = AdminHarness()
    private val email = h.email("lena")

    private suspend fun HttpClient.signIn(token: String, origin: String? = TEST_ORIGIN): HttpResponse =
        post("/session") {
            origin?.let { header(HttpHeaders.Origin, it) }
            contentType(ContentType.Application.Json)
            setBody("""{"idToken":"$token"}""")
        }

    /** Signs in with a token that breaks one rule; expects [status] and a sign_in.failed row with [reason]. */
    private fun rejected(status: HttpStatusCode, reason: String, token: () -> Unit) = h.app { client ->
        token()
        val response = client.signIn("t")

        assertEquals(status, response.status)
        assertTrue(response.headers.getAll(HttpHeaders.SetCookie).isNullOrEmpty(), "no session cookie")
        assertEquals(listOf("sign_in.failed" to reason), h.audit(email))
        assertEquals(0L, h.sql { AdminSessions.selectAll().where { AdminSessions.adminId eq adminIdOrNull() }.count() })
    }

    private fun adminIdOrNull() = h.sql {
        AdminUsers.selectAll().where { AdminUsers.email eq email }.firstOrNull()?.get(AdminUsers.id)
    } ?: newId()

    @Test
    fun googleSignIn_ofActiveAdmin_startsSessionWithoutSecondStep_andAudits() = h.app { client ->
        val id = h.createAdmin(email)
        h.tokens["t"] = h.googleToken(email)

        val response = client.signIn("t")

        assertEquals(HttpStatusCode.OK, response.status)
        assertContains(response.bodyAsText(), "/mfa/setup") // not enrolled yet
        val cookie = assertNotNull(response.headers[HttpHeaders.SetCookie])
        assertTrue(cookie.startsWith("${AdminSessionStore.COOKIE}="), cookie)
        listOf("Secure", "HttpOnly", "SameSite=Strict", "Path=/").forEach { assertContains(cookie, it) }
        assertFalse(cookie.contains("Domain="), "__Host- cookies have no Domain")

        val value = cookie.substringAfter("=").substringBefore(";")
        val principal = assertNotNull(h.sql { AdminSessionStore.find(value, h.now()) })
        assertEquals(null, principal.mfaVerifiedAt, "second step still to do")
        val stored = h.sql { AdminSessions.selectAll().where { AdminSessions.adminId eq id }.single() }
        assertFalse(stored[AdminSessions.idHash].contentEquals(value.toByteArray()), "only the hash is stored")
        assertEquals("uid-$email", h.adminRow(id)[AdminUsers.firebaseUid])
        assertEquals(listOf("sign_in.success" to null), h.audit(id.toString()))
    }

    @Test
    fun enrolledAdmin_isSentToTheCodePage() = h.app { client ->
        h.createAdmin(email, totpSecret = Totp.newSecret())
        h.tokens["t"] = h.googleToken(email)

        assertContains(client.signIn("t").bodyAsText(), "\"/mfa\"")
    }

    @Test
    fun wrongProvider_isRejected() = rejected(HttpStatusCode.Forbidden, "google_only") {
        h.createAdmin(email)
        h.tokens["t"] = h.googleToken(email).copy(signInProvider = "password", provider = "password")
    }

    @Test
    fun unverifiedEmail_isRejected() = rejected(HttpStatusCode.Forbidden, "email_unverified") {
        h.createAdmin(email)
        h.tokens["t"] = h.googleToken(email).copy(emailVerified = false)
    }

    @Test
    fun staleAuthTime_isRejected() = rejected(HttpStatusCode.Unauthorized, "stale_sign_in") {
        h.createAdmin(email)
        h.tokens["t"] = h.googleToken(email, ageSeconds = 6 * 60) // a token refreshed long after the sign-in
    }

    @Test
    fun missingAuthTime_isRejected() = rejected(HttpStatusCode.Unauthorized, "stale_sign_in") {
        h.createAdmin(email)
        h.tokens["t"] = h.googleToken(email).copy(authTime = null)
    }

    @Test
    fun unknownEmail_isRejected() = rejected(HttpStatusCode.Forbidden, "not_admin") {
        h.tokens["t"] = h.googleToken(email)
    }

    @Test
    fun suspendedAdmin_isRejected() = rejected(HttpStatusCode.Forbidden, "suspended") {
        h.createAdmin(email, status = AdminStatus.SUSPENDED)
        h.tokens["t"] = h.googleToken(email)
    }

    @Test
    fun anotherFirebaseAccountWithTheSameEmail_isRejected() = rejected(HttpStatusCode.Forbidden, "account_mismatch") {
        val id = h.createAdmin(email)
        h.setAdmin(id) { it[AdminUsers.firebaseUid] = "the-original-uid" }
        h.tokens["t"] = h.googleToken(email, uid = "someone-else")
    }

    @Test
    fun invalidToken_isRejected_andAudited() = h.app { client ->
        val response = client.signIn("not-a-known-token")

        assertEquals(HttpStatusCode.Unauthorized, response.status)
        val rows = h.sql {
            AuditLog.selectAll().where { AuditLog.reason eq "invalid_token" }.count()
        }
        assertTrue(rows >= 1)
    }

    @Test
    fun signIn_11thAttemptInAMinuteFromOneIp_is429_andWritesNoMoreAuditRows() = h.app { client ->
        h.tokens["t"] = h.googleToken(email) // not an admin: every attempt is rejected and audited

        repeat(h.config.signInPerMinute) {
            assertEquals(HttpStatusCode.Forbidden, client.signIn("t").status, "attempt ${it + 1}")
        }
        val limited = client.signIn("t")

        assertEquals(HttpStatusCode.TooManyRequests, limited.status)
        assertContains(limited.bodyAsText(), "rate_limited")
        assertNotNull(limited.headers[HttpHeaders.RetryAfter])
        assertEquals(h.config.signInPerMinute, h.audit(email).size, "the limited attempt is not audited")
    }

    @Test
    fun signIn_fromAnotherOrigin_isBlocked_beforeTheTokenIsLookedAt() = h.app { client ->
        h.createAdmin(email)
        h.tokens["t"] = h.googleToken(email)

        assertEquals(HttpStatusCode.Forbidden, client.signIn("t", origin = "https://evil.example").status)
        assertEquals(HttpStatusCode.Forbidden, client.signIn("t", origin = null).status)
        assertEquals(emptyList(), h.audit(email))
    }
}
