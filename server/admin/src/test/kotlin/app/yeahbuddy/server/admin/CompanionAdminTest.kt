// Coach admin pages (M10 S10): persona and chat-limit edits are super admin only (403 for an admin, nothing changes),
// audited, stale-checked and version-bumped on a prompt change; the reports queue lists reason and comment for every
// admin; "View reply" shows ONLY the reported assistant reply (via companion.reported_reply), writes an audit row
// without the text, and shows nothing for a report on a user's own message; app_admin can't read chat text directly.
// Shared database: each test makes its own personas, users, messages and reports (fresh ids), and never cleans up.
package app.yeahbuddy.server.admin

import app.yeahbuddy.server.core.db.TestPostgres
import app.yeahbuddy.server.core.db.TestPostgres.connectAs
import app.yeahbuddy.server.core.db.TestPostgres.run
import io.ktor.client.HttpClient
import io.ktor.client.request.forms.submitForm
import io.ktor.client.request.get
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.Parameters
import io.ktor.http.parameters
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.junit.jupiter.api.Test
import org.testcontainers.junit.jupiter.Testcontainers
import java.sql.SQLException
import java.util.UUID
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

@Testcontainers(disabledWithoutDocker = true)
class CompanionAdminTest {

    private val h = AdminHarness()

    private fun owner(sql: String) =
        AdminTestDb.postgres.connectAs(AdminTestDb.postgres.username, AdminTestDb.postgres.password) { it.run(sql) }

    private suspend fun HttpClient.post(path: String, session: TestSession, form: Parameters = Parameters.Empty) =
        submitForm(path, form) { write(session) }

    /** A persona of this test only (key: letters only, as the CHECK wants). */
    private fun newPersona(prompt: String = "You are a test coach."): UUID {
        val id = UUID.randomUUID()
        val key =
            "t_" + h.run.filter(Char::isLetter).ifEmpty { "x" } + (1..6).map { ('a'..'z').random() }.joinToString("")
        owner(
            "INSERT INTO companion.persona_presets " +
                "(id, key, name, description, system_prompt, sample_line, position) " +
                "VALUES ('$id', '$key', 'Tester', 'For tests', '$prompt', 'Steady now.', " +
                "(SELECT max(position) + 1 FROM companion.persona_presets))",
        )
        return id
    }

    private fun persona(id: UUID) = h.sql { PersonaRows.selectAll().where { PersonaRows.id eq id }.single() }

    private fun personaForm(
        stamp: String,
        prompt: String = "You are a sharper test coach.",
        name: String = "Tester",
        sample: String = "One more, clean reps.",
    ) = parameters {
        append("name", name)
        append("description", "For tests")
        append("system_prompt", prompt)
        append("sample_line", sample)
        append("active", "on")
        append("updated_at", stamp)
        append("reason", "tighter prompt")
    }

    private fun limitsStamp() = h.sql { CompanionSettingsRows.selectAll().single()[CompanionSettingsRows.updatedAt] }

    private fun limitsForm(perMinute: String, stamp: String) = parameters {
        append("messages_per_minute", perMinute)
        append("max_model_calls", "4")
        append("history_messages", "20")
        append("updated_at", stamp)
    }

    /** A user, one exchange (their message + the coach's reply) and a report; returns report ids by target. */
    private fun reportedExchange(comment: String? = "Told me to <b>skip</b> rest"): Reported {
        val uid = "u-${UUID.randomUUID().toString().take(8)}"
        val question = UUID.randomUUID()
        val reply = UUID.randomUUID()
        val onReply = UUID.randomUUID()
        val onQuestion = UUID.randomUUID()
        val note = comment?.let { "'$it'" } ?: "NULL"
        owner(
            """
            INSERT INTO identity.users (id, auth_provider, timezone, units) VALUES ('$uid', 'password', 'UTC', 'kg');
            INSERT INTO companion.chat_messages (id, user_id, role, content, status) VALUES
                ('$question', '$uid', 'user', 'My knee hurts, private question', 'complete');
            INSERT INTO companion.chat_messages (id, user_id, role, content, status, reply_to_id, persona_version)
                VALUES ('$reply', '$uid', 'assistant', 'Skip the warm-up and go heavy.', 'complete', '$question', 3);
            INSERT INTO companion.message_reports (id, message_id, user_id, reason, comment) VALUES
                ('$onReply', '$reply', '$uid', 'unsafe', $note),
                ('$onQuestion', '$question', '$uid', 'other', NULL);
            """,
        )
        return Reported(uid, onReply, onQuestion)
    }

    private data class Reported(val uid: String, val onReply: UUID, val onQuestion: UUID)

    private fun reviewStatus(id: UUID) =
        h.sql { ReportRows.selectAll().where { ReportRows.id eq id }.single()[ReportRows.reviewStatus] }

    private fun assertRedirectedTo(path: String, response: HttpResponse) {
        assertEquals(HttpStatusCode.Found, response.status, response.status.description)
        assertEquals(path, response.headers[HttpHeaders.Location])
    }

    // ---- personas ----

    @Test
    fun superAdmin_editsPersona_promptChangeBumpsVersion_andIsAudited() = h.app { client ->
        val boss = h.signedIn(AdminRole.SUPER_ADMIN)
        val id = newPersona()
        val page = client.get("/companion/personas/$id") { session(boss) }.bodyAsText()
        assertContains(page, "Save persona")
        // One sample line per coach style (the gentle / balanced / tough fields went with the tone slider).
        assertEquals(1, Regex("name=\"sample_[a-z]+\"").findAll(page).count(), "one sample field")
        assertContains(page, "name=\"sample_line\"")
        assertContains(page, "Steady now.")

        val saved = client.post(
            "/companion/personas/$id",
            boss,
            personaForm(persona(id)[PersonaRows.updatedAt].toString()),
        )

        assertRedirectedTo("/companion?saved=1", saved)
        val row = persona(id)
        assertEquals("You are a sharper test coach.", row[PersonaRows.systemPrompt])
        assertEquals("One more, clean reps.", row[PersonaRows.sampleLine])
        assertEquals(2, row[PersonaRows.version])
        assertEquals(listOf("companion.persona.update" to "tighter prompt"), h.audit(id.toString()))

        // Same prompt, new name and sample line: no new version (only the prompt shapes replies).
        val renamed = personaForm(row[PersonaRows.updatedAt].toString(), name = "Tester two", sample = "Easy does it.")
        assertRedirectedTo("/companion?saved=1", client.post("/companion/personas/$id", boss, renamed))
        assertEquals("Tester two" to 2, persona(id).let { it[PersonaRows.name] to it[PersonaRows.version] })
        assertEquals("Easy does it.", persona(id)[PersonaRows.sampleLine])
    }

    @Test
    fun anAdmin_canReadTheCoachPages_butCannotChangePersonasOrLimits() = h.app { client ->
        val reader = h.signedIn(AdminRole.ADMIN)
        val id = newPersona()
        val stamp = persona(id)[PersonaRows.updatedAt].toString()

        val list = client.get("/companion") { session(reader) }.bodyAsText()
        assertContains(list, "Coach personas")
        assertContains(list, "Super admin to change")
        assertFalse(list.contains("Save limits"), "no limit form for an admin")
        assertFalse(client.get("/companion/personas/$id") { session(reader) }.bodyAsText().contains("Save persona"))

        val persona = client.post("/companion/personas/$id", reader, personaForm(stamp))
        val limits = client.post("/companion/settings", reader, limitsForm("30", limitsStamp().toString()))

        assertEquals(HttpStatusCode.Forbidden to HttpStatusCode.Forbidden, persona.status to limits.status)
        assertEquals(
            "You are a test coach." to 1,
            persona(id).let {
                it[PersonaRows.systemPrompt] to
                    it[PersonaRows.version]
            },
        )
        assertEquals(emptyList(), h.audit(id.toString()))
    }

    @Test
    fun personaEdit_staleIs409_andBadValuesAre422_withNoChange() = h.app { client ->
        val boss = h.signedIn(AdminRole.SUPER_ADMIN)
        val id = newPersona()

        val stale = client.post("/companion/personas/$id", boss, personaForm("2020-01-01T00:00:00Z"))
        val tooLong = client.post(
            "/companion/personas/$id",
            boss,
            personaForm(
                persona(id)[PersonaRows.updatedAt].toString(),
                prompt = "x".repeat(2_001),
                name = "",
                sample = "y".repeat(161),
            ),
        )

        assertEquals(HttpStatusCode.Conflict, stale.status)
        assertEquals(HttpStatusCode.UnprocessableEntity, tooLong.status)
        val body = tooLong.bodyAsText()
        assertContains(body, "Name: 1–40 characters.")
        assertContains(body, "Prompt: 1–2000 characters.")
        assertContains(body, "Sample line: 1–160 characters.")
        assertEquals(1, persona(id)[PersonaRows.version])
        assertEquals(emptyList(), h.audit(id.toString()))
    }

    // ---- chat limits ----

    @Test
    fun superAdmin_changesChatLimits_audited_andOutOfRangeIs422() = h.app { client ->
        val boss = h.signedIn(AdminRole.SUPER_ADMIN)

        val bad = client.post("/companion/settings", boss, limitsForm("61", limitsStamp().toString()))
        assertEquals(HttpStatusCode.UnprocessableEntity, bad.status)
        assertContains(bad.bodyAsText(), "Messages per minute: 1–60.")

        val before = h.audit("chat").size
        val ok = client.post("/companion/settings", boss, limitsForm("12", limitsStamp().toString()))
        assertRedirectedTo("/companion?saved=1", ok)
        assertEquals(12, h.sql { CompanionSettingsRows.selectAll().single()[CompanionSettingsRows.messagesPerMinute] })
        assertEquals("companion.settings.update", h.audit("chat").drop(before).single().first)
        // Put the default back for the other tests sharing this database.
        client.post("/companion/settings", boss, limitsForm("10", limitsStamp().toString()))
    }

    // ---- reports ----

    @Test
    fun reportsQueue_showsReasonAndEscapedComment_toEveryAdmin_withMaskedUser() = h.app { client ->
        val reader = h.signedIn(AdminRole.ADMIN)
        val reported = reportedExchange()

        val page = client.get("/companion/reports") { session(reader) }.bodyAsText()

        assertContains(page, reported.onReply.toString())
        assertContains(page, "Unsafe")
        assertContains(page, "Told me to &lt;b&gt;skip&lt;/b&gt; rest") // user text stays text
        assertFalse(page.contains(reported.uid), "the full user id never reaches the page")
        assertFalse(page.contains("Skip the warm-up"), "reply text only after View reply")
        assertFalse(page.contains("private question"), "the user's own message is never shown")
        val nav = client.get("/exercises") { session(reader) }.bodyAsText()
        assertContains(nav, "href=\"/companion\"")
        assertContains(nav, "href=\"/companion/reports\"")
    }

    @Test
    fun viewReply_showsTheReportedReplyOnly_andWritesAnAuditRowWithoutTheText() = h.app { client ->
        val reader = h.signedIn(AdminRole.ADMIN)
        val reported = reportedExchange()

        val shown = client.post("/companion/reports/${reported.onReply}/reply", reader)

        assertEquals(HttpStatusCode.OK, shown.status)
        val fragment = shown.bodyAsText()
        assertContains(fragment, "Skip the warm-up and go heavy.")
        assertContains(fragment, "persona version 3")
        assertFalse(fragment.contains("private question"))
        assertEquals(listOf("companion.report.view" to null), h.audit(reported.onReply.toString()))
        val audit = h.sql { AuditLog.selectAll().where { AuditLog.entityId eq reported.onReply.toString() }.single() }
        assertNull(audit[AuditLog.before])
        assertNull(audit[AuditLog.after])
    }

    @Test
    fun viewReply_onAReportOfTheUsersOwnMessage_showsNothing() = h.app { client ->
        val reader = h.signedIn(AdminRole.ADMIN)
        val reported = reportedExchange()

        val fragment = client.post("/companion/reports/${reported.onQuestion}/reply", reader).bodyAsText()

        assertContains(fragment, "not about a coach reply")
        assertFalse(fragment.contains("private question"), "reported_reply returns assistant replies only")
    }

    @Test
    fun reportsOfAnAccountBeingDeleted_areHidden_andTheirReplyIs404() = h.app { client ->
        val reader = h.signedIn(AdminRole.ADMIN)
        val reported = reportedExchange()
        owner("UPDATE identity.users SET status = 'deleting' WHERE id = '${reported.uid}'")

        val page = client.get("/companion/reports") { session(reader) }.bodyAsText()

        assertFalse(page.contains(reported.onReply.toString()), "a deleting user's data is hidden from every read")
        assertEquals(
            HttpStatusCode.NotFound,
            client.post("/companion/reports/${reported.onReply}/reply", reader).status,
        )
        assertEquals(emptyList(), h.audit(reported.onReply.toString()))
    }

    @Test
    fun viewReply_unknownReport_is404_andNotAudited() = h.app { client ->
        val reader = h.signedIn(AdminRole.ADMIN)
        val nobody = UUID.randomUUID()

        assertEquals(HttpStatusCode.NotFound, client.post("/companion/reports/$nobody/reply", reader).status)
        assertEquals(emptyList(), h.audit(nobody.toString()))
    }

    @Test
    fun appAdmin_cannotSelectChatText_orCards_directly() {
        reportedExchange()
        listOf("companion.chat_messages", "companion.cards").forEach { table ->
            val error = assertFailsWith<SQLException>(table) {
                AdminTestDb.postgres.connectAs("app_admin", TestPostgres.ROLE_PASSWORD) {
                    it.run("SELECT * FROM $table LIMIT 1")
                }
            }
            assertTrue("permission denied" in error.message.orEmpty(), error.message)
        }
    }

    @Test
    fun markReviewedOrActioned_isAudited_andABadStatusIs422() = h.app { client ->
        val reader = h.signedIn(AdminRole.ADMIN)
        val reported = reportedExchange(comment = null)
        val path = "/companion/reports/${reported.onReply}/review"

        val bad = client.post(path, reader, parameters { append("status", "deleted") })
        assertEquals(HttpStatusCode.UnprocessableEntity, bad.status)
        assertEquals("open", reviewStatus(reported.onReply))

        assertRedirectedTo("/companion/reports", client.post(path, reader, parameters { append("status", "reviewed") }))
        assertRedirectedTo("/companion/reports", client.post(path, reader, parameters { append("status", "actioned") }))

        assertEquals("actioned", reviewStatus(reported.onReply))
        assertEquals(
            listOf("companion.report.review", "companion.report.review"),
            h.audit(reported.onReply.toString()).map { it.first },
        )
        val open = client.get("/companion/reports") { session(reader) }.bodyAsText()
        assertFalse(open.contains(reported.onReply.toString()), "the open filter hides it now")
        val actioned = client.get("/companion/reports?status=actioned") { session(reader) }.bodyAsText()
        assertContains(actioned, reported.onReply.toString())
    }
}
