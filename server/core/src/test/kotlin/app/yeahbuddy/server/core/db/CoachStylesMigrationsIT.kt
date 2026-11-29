// M10 follow-up migration against a REAL Postgres: V015 (coach styles). An existing database is migrated in two
// halves (up to V014, then V015), like production: presets keep their ids and get the new keys, names, sample lines
// and list order; a prompt the admin edited survives (no version bump), a seed prompt is replaced (+1); motivator is
// added; companions keep their preset; a test preset from a local database is put after the five. Then the new
// columns' CHECKs, and the legacy columns (tone gets a default, sample_lines is optional). Skipped without Docker.
package app.yeahbuddy.server.core.db

import app.yeahbuddy.server.core.db.TestPostgres.CHECK_VIOLATION
import app.yeahbuddy.server.core.db.TestPostgres.UNIQUE_VIOLATION
import app.yeahbuddy.server.core.db.TestPostgres.assertSqlState
import app.yeahbuddy.server.core.db.TestPostgres.queryInt
import app.yeahbuddy.server.core.db.TestPostgres.run
import org.flywaydb.core.Flyway
import org.testcontainers.junit.jupiter.Container
import org.testcontainers.junit.jupiter.Testcontainers
import org.testcontainers.postgresql.PostgreSQLContainer
import java.sql.Connection
import java.sql.DriverManager
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@Testcontainers(disabledWithoutDocker = true)
class CoachStylesMigrationsIT {

    companion object {
        @Container
        @JvmStatic
        val postgres: PostgreSQLContainer = TestPostgres.container()

        private const val ID = "0193a000-0000-7000-8000-00000000000"
        private const val ADMIN_PROMPT = "You are a calm mentor. Edited by the admin."
        private const val TEST_PRESET = "0193a000-0000-7000-8000-0000000000aa"
    }

    private data class Preset(
        val key: String,
        val name: String,
        val sampleLine: String,
        val position: Int,
        val prompt: String,
        val version: Int,
    )

    /** A new database in the container, migrated up to [first] (Flyway target), then [beforeRest], then the rest. */
    private fun migrated(name: String, first: String, beforeRest: (Connection) -> Unit = {}): String {
        DriverManager.getConnection(postgres.jdbcUrl, postgres.username, postgres.password).use {
            it.run("CREATE DATABASE $name")
        }
        val url = "jdbc:postgresql://${postgres.host}:${postgres.firstMappedPort}/$name"
        fun migrate(target: String) = Flyway.configure()
            .dataSource(url, postgres.username, postgres.password)
            .locations("classpath:db/migration")
            .target(target)
            .load()
            .migrate()
        migrate(first)
        connect(url, beforeRest)
        migrate("latest")
        return url
    }

    private fun <T> connect(url: String, block: (Connection) -> T): T =
        DriverManager.getConnection(url, postgres.username, postgres.password).use(block)

    private fun Connection.presets(): Map<String, Preset> = createStatement().use { st ->
        st.executeQuery(
            "SELECT id, key, name, sample_line, position, system_prompt, version FROM companion.persona_presets",
        ).use { rs ->
            buildMap {
                while (rs.next()) {
                    put(
                        rs.getString(1),
                        Preset(
                            key = rs.getString(2),
                            name = rs.getString(3),
                            sampleLine = rs.getString(4),
                            position = rs.getInt(5),
                            prompt = rs.getString(6),
                            version = rs.getInt(7),
                        ),
                    )
                }
            }
        }
    }

    private fun Connection.queryString(sql: String): String? = createStatement().use { st ->
        st.executeQuery(sql).use { if (it.next()) it.getString(1) else null }
    }

    @Test
    fun existingDatabase_keepsIdsAndCompanions_renamesKeys_andKeepsAnAdminEditedPrompt() {
        val url = migrated("upgrade_v015", first = "14") { conn ->
            // The admin edited calm_mentor's prompt (version 2) before the deploy.
            conn.run(
                "UPDATE companion.persona_presets SET system_prompt = '$ADMIN_PROMPT', version = 2 WHERE id = '${ID}3'",
            )
            // A hype_friend user, and a preset an earlier admin E2E run left in a local database.
            conn.run("INSERT INTO identity.users (id, auth_provider) VALUES ('old-user', 'password')")
            conn.run(
                "INSERT INTO companion.companions (user_id, name, emoji, persona_preset_id, tone) " +
                    "VALUES ('old-user', 'Rex', '🦖', '${ID}2', 80)",
            )
            conn.run(
                "INSERT INTO companion.persona_presets (id, key, name, description, system_prompt, sample_lines) " +
                    "VALUES ('$TEST_PRESET', 'e_e_test', 'E2E', 'Made by a test', 'You are a test coach.', " +
                    "'[\"soft\",\"mid\",\"hard\"]')",
            )
        }

        connect(url) { conn ->
            val presets = conn.presets()
            assertEquals(
                listOf("friend", "motivator", "coach", "drill_sergeant", "teacher", "e_e_test"),
                presets.values.sortedBy { it.position }.map { it.key },
            )
            assertEquals(listOf(1, 2, 3, 4, 5, 101), presets.values.map { it.position }.sorted())
            val friend = presets.getValue("${ID}2")
            assertEquals("Friend" to "Look at you go! Every rep counts.", friend.name to friend.sampleLine)
            assertTrue(friend.prompt.startsWith("You are a warm, fun gym friend."), friend.prompt)
            assertEquals(2, friend.version, "a replaced seed prompt is a new version")
            assertEquals("Real coach" to 2, presets.getValue("${ID}1").let { it.name to it.version })

            val teacher = presets.getValue("${ID}3")
            assertEquals("teacher" to "Teacher", teacher.key to teacher.name)
            assertEquals(ADMIN_PROMPT to 2, teacher.prompt to teacher.version, "the admin's prompt survives")
            assertEquals("Slow down the lowering part — that's where you grow.", teacher.sampleLine)

            val drill = presets.getValue("${ID}4")
            assertEquals("Move. Three more sets. No shortcuts.", drill.sampleLine) // the Android E2E expects it
            assertEquals(1, drill.version, "drill sergeant's prompt is unchanged")
            val motivator = presets.getValue("${ID}5")
            assertEquals(
                "motivator" to "You're stronger than you think. One more!",
                motivator.key to motivator.sampleLine,
            )
            assertEquals(1, motivator.version)
            assertEquals("mid", presets.getValue(TEST_PRESET).sampleLine, "a test preset keeps its middle line")

            assertEquals(
                "friend",
                conn.queryString(
                    "SELECT p.key FROM companion.companions c JOIN companion.persona_presets p " +
                        "ON p.id = c.persona_preset_id WHERE c.user_id = 'old-user'",
                ),
            )
        }
    }

    @Test
    fun afterV015_newColumnsAreChecked_andTheLegacyOnesAreOptional() {
        val url = migrated("fresh_v015", first = "latest")

        connect(url) { conn ->
            assertSqlState(CHECK_VIOLATION) {
                conn.run("UPDATE companion.persona_presets SET sample_line = '' WHERE key = 'friend'")
            }
            assertSqlState(CHECK_VIOLATION) {
                conn.run("UPDATE companion.persona_presets SET sample_line = repeat('x', 161) WHERE key = 'friend'")
            }
            conn.run("UPDATE companion.persona_presets SET sample_line = repeat('x', 160) WHERE key = 'friend'")
            assertSqlState(UNIQUE_VIOLATION) {
                conn.run("UPDATE companion.persona_presets SET position = 1 WHERE key = 'teacher'")
            }
            val withoutOldLines = "SELECT count(*) FROM companion.persona_presets WHERE sample_lines IS NULL"
            assertEquals(1, conn.queryInt(withoutOldLines), "motivator has no M10 sample lines")

            // A coach-styles server writes no tone: the column's default keeps old builds' "tone" at 50.
            conn.run("INSERT INTO identity.users (id, auth_provider) VALUES ('new-user', 'password')")
            conn.run(
                "INSERT INTO companion.companions (user_id, name, emoji, persona_preset_id) " +
                    "VALUES ('new-user', 'Rex', '🦖', '${ID}5')",
            )
            assertEquals(50, conn.queryInt("SELECT tone FROM companion.companions WHERE user_id = 'new-user'"))
            val deprecated = conn.queryInt(
                "SELECT count(*) FROM pg_description d " +
                    "JOIN pg_attribute a ON a.attrelid = d.objoid AND a.attnum = d.objsubid " +
                    "WHERE (d.objoid, a.attname) IN (('companion.persona_presets'::regclass, 'sample_lines'), " +
                    "('companion.companions'::regclass, 'tone')) AND d.description LIKE 'Deprecated (V015)%'",
            )
            assertEquals(2, deprecated, "both legacy columns say they are kept for M10 builds")
        }
    }
}
