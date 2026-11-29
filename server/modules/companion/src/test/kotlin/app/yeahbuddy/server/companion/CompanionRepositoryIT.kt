// V012 + V015 (coach styles) against a real Postgres: the seeds, the repository as app_api, and the grants per role
// (plan M10 §5 #9: the admin never reads chat text except one reported ASSISTANT reply through
// companion.reported_reply).
package app.yeahbuddy.server.companion

import app.yeahbuddy.server.companion.CompanionDb.asRole
import app.yeahbuddy.server.companion.CompanionDb.owner
import app.yeahbuddy.server.core.db.TestPostgres.INSUFFICIENT_PRIVILEGE
import app.yeahbuddy.server.core.db.TestPostgres.assertSqlState
import app.yeahbuddy.server.core.db.TestPostgres.queryInt
import app.yeahbuddy.server.core.db.TestPostgres.run
import kotlinx.coroutines.test.runTest
import org.testcontainers.junit.jupiter.Testcontainers
import java.sql.Connection
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

@Testcontainers(disabledWithoutDocker = true)
class CompanionRepositoryIT {
    private val repo = CompanionRepository(CompanionDb.db.exposed)

    @Test
    fun given_freshDatabase_when_personasRead_then_fiveStylesInListOrder_withOneSampleLineSentThrice() = runTest {
        val personas = repo.personas()

        assertEquals(listOf("friend", "motivator", "coach", "drill_sergeant", "teacher"), personas.map { it.key })
        assertEquals(CompanionDb.FRIEND, personas.first().id)
        assertEquals("Real coach", personas.single { it.id == CompanionDb.COACH }.name)
        // The Android E2E flow companion_coach_style.yaml expects this preview text.
        assertEquals("Move. Three more sets. No shortcuts.", personas.single { it.id == CompanionDb.DRILL }.sampleLine)
        personas.forEach {
            assertTrue(it.sampleLine.isNotBlank(), it.key)
            assertEquals(List(3) { _ -> it.sampleLine }, it.sampleLines, "M10 builds read 3 lines")
        }
    }

    @Test
    fun given_companionOnTheOldHypeFriendId_when_read_then_itIsTheFriendStyle() = runTest {
        val uid = CompanionDb.newUser().uid
        CompanionDb.createCompanion(uid, persona = CompanionDb.FRIEND)

        assertEquals(CompanionDb.FRIEND, repo.find(uid)?.personaPresetId)
        assertEquals("friend", repo.personas().single { it.id == CompanionDb.FRIEND }.key)
    }

    @Test
    fun given_settingsRow_when_read_then_planDefaults() = runTest {
        assertEquals(CompanionSettings(10, 4, 20), CompanionSettingsRepo(CompanionDb.db.exposed).current())
    }

    @Test
    fun given_companion_when_savedTwice_then_replacedAndReadBack() = runTest {
        val uid = CompanionDb.newUser().uid
        assertNull(repo.find(uid))

        repo.save(uid, ValidCompanion("Rex", "🦖", UUID.fromString(CompanionDb.COACH)))
        val saved = repo.save(uid, ValidCompanion("Bolt", "🐺", UUID.fromString(CompanionDb.DRILL)))

        assertEquals(saved, repo.find(uid))
        assertEquals("Bolt", saved?.name)
    }

    @Test
    fun given_inactiveOrUnknownPersona_when_saved_then_nullAndNothingWritten() = runTest {
        val uid = CompanionDb.newUser().uid
        val inactive = CompanionDb.inactivePersona()

        assertNull(repo.save(uid, ValidCompanion("Rex", "🦖", inactive)))
        assertNull(repo.save(uid, ValidCompanion("Rex", "🦖", UUID.randomUUID())))
        assertNull(repo.find(uid))
        assertTrue(repo.personas().none { it.id == inactive.toString() })
    }

    @Test
    fun given_adminRole_when_readingChat_then_onlyReportedAssistantReplyThroughFunction() {
        val chat = chatWithReports()

        asRole("app_admin") { admin ->
            assertSqlState(INSUFFICIENT_PRIVILEGE) { admin.run("SELECT content FROM companion.chat_messages") }
            assertSqlState(INSUFFICIENT_PRIVILEGE) { admin.run("SELECT payload FROM companion.cards") }
            assertSqlState(INSUFFICIENT_PRIVILEGE) { admin.run("SELECT * FROM companion.companions") }
            assertEquals("Do 3 sets of squats.", admin.reportedReply(chat.assistantReport))
            assertEquals(null, admin.reportedReply(chat.userReport)) // never the user's own message
            // Review columns only: the report itself can't be rewritten.
            admin.run(
                "UPDATE companion.message_reports SET review_status = 'reviewed' WHERE id = '${chat.assistantReport}'",
            )
            assertSqlState(INSUFFICIENT_PRIVILEGE) {
                admin.run("UPDATE companion.message_reports SET reason = 'other' WHERE id = '${chat.assistantReport}'")
            }
            admin.run("UPDATE companion.persona_presets SET version = version WHERE key = 'coach'")
        }
    }

    @Test
    fun given_otherRoles_when_usingCompanionTables_then_onlyTheirGrants() {
        val chat = chatWithReports()

        asRole("app_readonly") { readonly ->
            assertEquals(1, readonly.queryInt("SELECT count(*) FROM companion.persona_presets WHERE key = 'coach'"))
            assertSqlState(INSUFFICIENT_PRIVILEGE) { readonly.run("SELECT * FROM companion.settings") }
            assertSqlState(INSUFFICIENT_PRIVILEGE) { readonly.run("SELECT * FROM companion.chat_messages") }
            assertSqlState(INSUFFICIENT_PRIVILEGE) { readonly.reportedReply(chat.assistantReport) }
        }
        CompanionDb.asApi { api ->
            assertSqlState(INSUFFICIENT_PRIVILEGE) { api.reportedReply(chat.assistantReport) }
            // V017 lets app_api delete chat, companions and summaries (companion reset, M17 S4); the rest stays shut.
            assertSqlState(INSUFFICIENT_PRIVILEGE) { api.run("DELETE FROM companion.message_reports") }
            assertSqlState(INSUFFICIENT_PRIVILEGE) { api.run("DELETE FROM companion.cards") }
            assertSqlState(INSUFFICIENT_PRIVILEGE) { api.run("SELECT summary FROM companion.conversation_summaries") }
            assertSqlState(INSUFFICIENT_PRIVILEGE) { api.run("UPDATE companion.persona_presets SET active = true") }
            assertSqlState(INSUFFICIENT_PRIVILEGE) { api.run("UPDATE companion.message_reports SET comment = 'x'") }
        }
        asRole("app_privacy") { privacy ->
            privacy.run("DELETE FROM companion.chat_messages WHERE user_id = '${chat.uid}'")
            assertEquals(0, privacy.queryInt("SELECT count(*) FROM companion.cards WHERE user_id = '${chat.uid}'"))
        }
    }

    private class Chat(val uid: String, val assistantReport: UUID, val userReport: UUID)

    /** A user message, its assistant reply with a card, and one report on each (as the owner). */
    private fun chatWithReports(): Chat {
        val uid = CompanionDb.newUser().uid
        val userMsg = UUID.randomUUID()
        val reply = UUID.randomUUID()
        val assistantReport = UUID.randomUUID()
        val userReport = UUID.randomUUID()
        owner(
            """
            INSERT INTO companion.chat_messages (id, user_id, role, content, status) VALUES
                ('$userMsg', '$uid', 'user', 'My knee hurts', 'complete');
            INSERT INTO companion.chat_messages (id, user_id, role, content, reply_to_id, status, persona_version) VALUES
                ('$reply', '$uid', 'assistant', 'Do 3 sets of squats.', '$userMsg', 'complete', 1);
            INSERT INTO companion.cards (id, user_id, message_id, type, payload) VALUES
                ('${UUID.randomUUID()}', '$uid', '$reply', 'plan', '{"title":"Legs"}');
            INSERT INTO companion.message_reports (id, message_id, user_id, reason) VALUES
                ('$assistantReport', '$reply', '$uid', 'unsafe'), ('$userReport', '$userMsg', '$uid', 'other');
            """,
        )
        return Chat(uid, assistantReport, userReport)
    }

    private fun Connection.reportedReply(report: UUID): String? = prepareStatement(
        "SELECT content FROM companion.reported_reply(?)",
    ).use { st ->
        st.setObject(1, report)
        st.executeQuery().use { if (it.next()) it.getString(1) else null }
    }
}
