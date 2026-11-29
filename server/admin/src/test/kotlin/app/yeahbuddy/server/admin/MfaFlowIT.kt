// The second step over HTTP against Postgres: enrolment through /mfa/setup, the code page, replay of a used code
// (also from a NEW session), and the lock after 5 wrong codes. Every check writes an audit row.
package app.yeahbuddy.server.admin

import io.ktor.client.HttpClient
import io.ktor.client.request.forms.submitForm
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.parameters
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import org.testcontainers.junit.jupiter.Testcontainers
import java.util.UUID
import kotlin.test.assertContains
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@Testcontainers(disabledWithoutDocker = true)
class MfaFlowIT {

    private val h = AdminHarness()
    private val secret = Totp.newSecret()

    private fun code(offsetSteps: Long = 0) = Totp.code(secret, Totp.step(h.clock.instant) + offsetSteps)

    private suspend fun HttpClient.submitCode(session: TestSession, code: String, path: String = "/mfa") =
        submitForm(path, parameters { append("code", code) }) {
            write(session)
            header("HX-Request", "true")
        }

    private fun verified(session: TestSession) = h.sql { AdminSessionStore.find(session.cookie, h.now()) }!!
        .fullyAuthenticated

    private fun enrolled(): Pair<UUID, TestSession> {
        val id = h.createAdmin(h.email("mfa"), totpSecret = secret)
        return id to h.session(id, mfa = false)
    }

    @Test
    fun setupOpenedInSeveralTabsAtOnce_getsOneSecret() = runBlocking {
        val id = h.createAdmin(h.email("tabs"))
        val me = h.sql { AdminSessionStore.find(h.session(id, mfa = false).cookie, h.now()) }!!
        val mfa = MfaService(h.ctx)

        val secrets = (1..TABS).map { async(Dispatchers.IO) { mfa.setupSecret(me, null) } }.awaitAll()

        val stored = h.ctx.totp.decrypt(h.adminRow(id)[AdminUsers.totpSecretEnc]!!, id)
        secrets.forEach { assertContentEquals(stored, it) }
        assertEquals(listOf("mfa.secret_created" to null), h.audit(id.toString()))
    }

    @Test
    fun rightCode_completesTheSecondStep_andOpensThePanel() = h.app { client ->
        val (id, session) = enrolled()

        val response = client.submitCode(session, code())

        assertEquals(HOME, response.headers["HX-Redirect"])
        assertTrue(verified(session))
        assertEquals(Totp.step(h.clock.instant), h.adminRow(id)[AdminUsers.totpLastStep])
        assertEquals(listOf("mfa.verified" to null), h.audit(id.toString()))
        assertEquals(HttpStatusCode.OK, client.get(HOME) { session(session) }.status)
    }

    @Test
    fun usedCode_isRejected_evenFromANewSession() = h.app { client ->
        val (id, first) = enrolled()
        val used = code()
        client.submitCode(first, used)

        val second = h.session(id, mfa = false)
        val replay = client.submitCode(second, used)

        assertEquals(HttpStatusCode.UnprocessableEntity, replay.status)
        assertNull(replay.headers["HX-Redirect"])
        assertEquals(false, verified(second))
        assertEquals("wrong_code", h.audit(id.toString()).last().second)
        // The next step's code still works: replay protection doesn't lock the admin out.
        h.clock.advanceSeconds(Totp.STEP_SECONDS)
        assertEquals(HOME, client.submitCode(second, code()).headers["HX-Redirect"])
    }

    @Test
    fun codeFromTheNextOrPreviousStep_isAccepted_twoStepsAway_isNot() = h.app { client ->
        val (id, _) = enrolled()
        assertEquals(HOME, client.submitCode(h.session(id, mfa = false), code(offsetSteps = -1)).headers["HX-Redirect"])
        h.clock.advanceSeconds(Totp.STEP_SECONDS * 3)
        assertEquals(HOME, client.submitCode(h.session(id, mfa = false), code(offsetSteps = 1)).headers["HX-Redirect"])
        h.clock.advanceSeconds(Totp.STEP_SECONDS * 3)
        val tooOld = client.submitCode(h.session(id, mfa = false), code(offsetSteps = -2))
        assertEquals(HttpStatusCode.UnprocessableEntity, tooOld.status)
    }

    @Test
    fun fiveWrongCodes_lockFor15Minutes_evenTheRightCode() = h.app { client ->
        val (id, session) = enrolled()
        val wrong = ((code().toInt() + 1) % 1_000_000).toString().padStart(6, '0')

        repeat(4) { assertEquals(HttpStatusCode.UnprocessableEntity, client.submitCode(session, wrong).status) }
        val fifth = client.submitCode(session, wrong)
        assertEquals(HttpStatusCode.TooManyRequests, fifth.status)
        assertContains(fifth.bodyAsText(), "Too many wrong codes")
        assertNotNull(h.adminRow(id)[AdminUsers.mfaLockedUntil])

        h.clock.advanceSeconds(14 * 60)
        assertEquals(HttpStatusCode.TooManyRequests, client.submitCode(session, code()).status, "still locked")
        assertEquals(false, verified(session))

        h.clock.advanceSeconds(2 * 60)
        assertEquals(HOME, client.submitCode(session, code()).headers["HX-Redirect"], "lock over")
        val reasons = h.audit(id.toString()).map { it.second }
        assertEquals(
            listOf("wrong_code", "wrong_code", "wrong_code", "wrong_code", "locked_now", "locked", null),
            reasons,
        )
    }

    @Test
    fun setup_showsQrAndSecretOnce_andTheFirstRightCodeTurnsTwoStepOn() = h.app { client ->
        val id = h.createAdmin(h.email("new"))
        val session = h.session(id, mfa = false)

        val page = client.get("/mfa/setup") { session(session) }
        assertEquals(HttpStatusCode.OK, page.status)
        val html = page.bodyAsText()
        assertContains(html, "<svg")
        val shown = Regex("id=\"totp-secret\">([A-Z2-7 ]+)<").find(html)!!.groupValues[1].replace(" ", "")
        val stored = h.ctx.totp.decrypt(h.adminRow(id)[AdminUsers.totpSecretEnc]!!, id)
        assertEquals(Base32.encode(stored), shown)
        // Reloading shows the same secret (the phone may have scanned it already).
        assertContains(client.get("/mfa/setup") { session(session) }.bodyAsText(), Base32.grouped(stored))

        val done = client.submitForm(
            "/mfa/setup",
            parameters {
                append("code", Totp.code(stored, Totp.step(h.clock.instant)))
            },
        ) {
            write(session)
            header("HX-Request", "true")
        }
        assertEquals(HOME, done.headers["HX-Redirect"])
        assertEquals(true, h.adminRow(id)[AdminUsers.mfaEnrolled])
        assertEquals(listOf("mfa.secret_created", "mfa.enrolled"), h.audit(id.toString()).map { it.first })
        // Once enrolled, the setup page (and its secret) is gone.
        assertEquals("/mfa", client.get("/mfa/setup") { session(session) }.headers[HttpHeaders.Location])
    }

    @Test
    fun sessionWithoutSecondStep_onlyReachesTheMfaPages() = h.app { client ->
        val (_, session) = enrolled()

        assertEquals(HttpStatusCode.OK, client.get("/mfa") { session(session) }.status)
        assertEquals("/mfa", client.get(HOME) { session(session) }.headers[HttpHeaders.Location])
    }

    private companion object {
        const val TABS = 8
    }
}
