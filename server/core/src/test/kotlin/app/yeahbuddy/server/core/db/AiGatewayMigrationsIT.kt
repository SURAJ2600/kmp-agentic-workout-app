// M09 migration against a REAL Postgres: V011 (ai schema). Checks least privilege per role (the API/worker log calls
// and move the spend counters but never edit config or rewrite a call; the admin edits config but never logs a call),
// the append-only trigger on ai_calls with its privacy-job exception, the CHECKs that keep free text (prompts) out of
// ai_calls, and the seed rows. Rows use unique ids; ai_calls is never truncated (the trigger rejects it, and a test
// that tries does so in a rolled-back transaction). Skipped automatically when Docker isn't running.
package app.yeahbuddy.server.core.db

import app.yeahbuddy.server.core.db.TestPostgres.CHECK_VIOLATION
import app.yeahbuddy.server.core.db.TestPostgres.INSUFFICIENT_PRIVILEGE
import app.yeahbuddy.server.core.db.TestPostgres.UNIQUE_VIOLATION
import app.yeahbuddy.server.core.db.TestPostgres.api
import app.yeahbuddy.server.core.db.TestPostgres.assertSqlState
import app.yeahbuddy.server.core.db.TestPostgres.connectAs
import app.yeahbuddy.server.core.db.TestPostgres.owner
import app.yeahbuddy.server.core.db.TestPostgres.queryInt
import app.yeahbuddy.server.core.db.TestPostgres.run
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.BeforeAll
import org.testcontainers.junit.jupiter.Container
import org.testcontainers.junit.jupiter.Testcontainers
import org.testcontainers.postgresql.PostgreSQLContainer
import java.sql.Connection
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals

@Testcontainers(disabledWithoutDocker = true)
class AiGatewayMigrationsIT {

    companion object {
        @Container
        @JvmStatic
        val postgres: PostgreSQLContainer = TestPostgres.container()

        private lateinit var db: Database

        @BeforeAll
        @JvmStatic
        fun migrateOnce() {
            db = Database.connect(app = postgres.api(), migrate = postgres.owner())
        }

        @AfterAll
        @JvmStatic
        fun close() = db.close()

        /** What the append-only trigger raises (plpgsql RAISE EXCEPTION without an explicit code). */
        private const val RAISE_EXCEPTION = "P0001"

        private val CONFIG_TABLES = listOf("model_prices", "model_routes", "kill_switches", "spend_settings")
    }

    private fun <T> asOwner(block: (Connection) -> T) = postgres.connectAs(postgres.username, postgres.password, block)

    private fun <T> asApi(block: (Connection) -> T) = postgres.connectAs("app_api", TestPostgres.API_PASSWORD, block)

    private fun <T> asRole(role: String, block: (Connection) -> T) =
        postgres.connectAs(role, TestPostgres.ROLE_PASSWORD, block)

    private fun Connection.insertCall(
        id: UUID = UUID.randomUUID(),
        userId: String? = "u-$id",
        billedTo: String = "user",
        status: String = "ok",
        errorCode: String? = null,
    ): UUID {
        val user = userId?.let { "'$it'" } ?: "NULL"
        val error = errorCode?.let { "'$it'" } ?: "NULL"
        run(
            "INSERT INTO ai.ai_calls (id, user_id, task, model, billed_to, status, error_code) " +
                "VALUES ('$id', $user, 'chat', 'google/gemini-3-flash', '$billedTo', '$status', $error)",
        )
        return id
    }

    private fun Connection.insertPrice(model: String = "test/m-${UUID.randomUUID()}"): String {
        run(
            "INSERT INTO ai.model_prices (model, input_micros_per_mtok, output_micros_per_mtok, source) " +
                "VALUES ('$model', 300000, 2500000, 'manual')",
        )
        return model
    }

    @Test
    fun appApi_andAppWorker_logCallsAndMoveSpend_butNeverRewriteACallOrEditConfig() {
        listOf<((Connection) -> Unit) -> Unit>(
            { block -> asApi(block) },
            { block -> asRole("app_worker", block) },
        ).forEach { connect ->
            connect { conn ->
                // INSERT ... RETURNING (what Exposed sends) needs SELECT too.
                conn.run(
                    "INSERT INTO ai.ai_calls (id, task, model, billed_to, status) " +
                        "VALUES (gen_random_uuid(), 'memory_upkeep', 'google/gemini-3-flash', 'system', 'ok') " +
                        "RETURNING id",
                )
                val id = conn.insertCall()
                conn.run(
                    "INSERT INTO ai.spend_days (day, reserved_micros) VALUES ('2031-01-01', 10) " +
                        "ON CONFLICT (day) DO UPDATE SET reserved_micros = ai.spend_days.reserved_micros + 10",
                )
                CONFIG_TABLES.forEach { table -> conn.queryInt("SELECT count(*) FROM ai.$table") }

                assertSqlState(INSUFFICIENT_PRIVILEGE) {
                    conn.run("UPDATE ai.ai_calls SET cost_micros = 0 WHERE id = '$id'")
                }
                assertSqlState(INSUFFICIENT_PRIVILEGE) { conn.run("DELETE FROM ai.ai_calls WHERE id = '$id'") }
                assertSqlState(INSUFFICIENT_PRIVILEGE) { conn.insertPrice() }
                assertSqlState(INSUFFICIENT_PRIVILEGE) { conn.run("UPDATE ai.model_routes SET enabled = false") }
                assertSqlState(INSUFFICIENT_PRIVILEGE) { conn.run("UPDATE ai.kill_switches SET is_off = true") }
                assertSqlState(INSUFFICIENT_PRIVILEGE) {
                    conn.run("UPDATE ai.spend_settings SET soft_limit_micros = 1")
                }
            }
        }
    }

    @Test
    fun appAdmin_editsConfig_readsCallsAndSpend_butNeverLogsACall() {
        asRole("app_admin") { conn ->
            val primary = conn.insertPrice()
            val fallback = conn.insertPrice()
            conn.run("UPDATE ai.model_prices SET output_micros_per_mtok = 3000000 WHERE model = '$primary'")
            conn.run(
                "INSERT INTO ai.model_routes (task, primary_model, fallback_model, max_output_tokens, " +
                    "max_cost_micros) VALUES ('report_summary', '$primary', '$fallback', 800, 10000)",
            )
            conn.run("UPDATE ai.model_routes SET enabled = false WHERE task = 'report_summary'")
            conn.run("INSERT INTO ai.kill_switches (key) VALUES ('model:$primary')")
            conn.run("UPDATE ai.kill_switches SET is_off = true, reason = 'test' WHERE key = 'model:$primary'")
            conn.run("UPDATE ai.spend_settings SET hard_limit_micros = 4000000")
            conn.queryInt("SELECT count(*) FROM ai.ai_calls")
            conn.queryInt("SELECT count(*) FROM ai.spend_days")

            assertSqlState(INSUFFICIENT_PRIVILEGE) { conn.insertCall() }
            assertSqlState(INSUFFICIENT_PRIVILEGE) { conn.run("INSERT INTO ai.spend_days (day) VALUES ('2032-01-01')") }
            assertSqlState(INSUFFICIENT_PRIVILEGE) { conn.run("DELETE FROM ai.model_routes WHERE task = 'chat'") }
        }
    }

    @Test
    fun appReadonly_readsConfig_butNotCalls() {
        asRole("app_readonly") { conn ->
            CONFIG_TABLES.forEach { table -> conn.queryInt("SELECT count(*) FROM ai.$table") }
            conn.queryInt("SELECT count(*) FROM ai.spend_days")
            assertSqlState(INSUFFICIENT_PRIVILEGE) { conn.queryInt("SELECT count(*) FROM ai.ai_calls") }
        }
    }

    @Test
    fun aiCalls_trigger_rejectsChanges_evenByTheOwner() {
        asOwner { conn ->
            val id = conn.insertCall()
            assertSqlState(RAISE_EXCEPTION) { conn.run("UPDATE ai.ai_calls SET cost_micros = 1 WHERE id = '$id'") }
            assertSqlState(RAISE_EXCEPTION) { conn.run("DELETE FROM ai.ai_calls WHERE id = '$id'") }
            // In a transaction that is rolled back either way, so a broken trigger can't wipe the table.
            conn.autoCommit = false
            try {
                assertSqlState(RAISE_EXCEPTION) { conn.run("TRUNCATE ai.ai_calls") }
            } finally {
                conn.rollback()
                conn.autoCommit = true
            }
            assertEquals(1, conn.queryInt("SELECT count(*) FROM ai.ai_calls WHERE id = '$id'"))
        }
    }

    @Test
    fun privacyJob_mayAnonymizeUserId_andNothingElse() {
        val id = asOwner { it.insertCall() }

        asRole("app_privacy") { conn ->
            // Without the job flag the trigger still says no.
            assertSqlState(RAISE_EXCEPTION) { conn.run("UPDATE ai.ai_calls SET user_id = 'anon-1' WHERE id = '$id'") }
            conn.run("SET app.privacy_job = 'on'")
            conn.run("UPDATE ai.ai_calls SET user_id = 'anon-1' WHERE id = '$id'")
            assertEquals(1, conn.queryInt("SELECT count(*) FROM ai.ai_calls WHERE id = '$id' AND user_id = 'anon-1'"))
            // Column-level grant: only user_id; and never a delete.
            assertSqlState(INSUFFICIENT_PRIVILEGE) {
                conn.run("UPDATE ai.ai_calls SET cost_micros = 0 WHERE id = '$id'")
            }
            assertSqlState(INSUFFICIENT_PRIVILEGE) { conn.run("DELETE FROM ai.ai_calls WHERE id = '$id'") }
        }
        // Even a role allowed to update every column can't change anything but user_id under the job flag.
        asOwner { conn ->
            conn.run("SET app.privacy_job = 'on'")
            assertSqlState(RAISE_EXCEPTION) {
                conn.run("UPDATE ai.ai_calls SET user_id = 'anon-2', cost_micros = 5 WHERE id = '$id'")
            }
        }
    }

    @Test
    fun checks_rejectFreeTextAndBadValues() {
        val model = asOwner { it.insertPrice() }
        val route = "INSERT INTO ai.model_routes (task, primary_model, fallback_model, max_output_tokens, " +
            "max_cost_micros) VALUES "
        val badStatements = listOf<(Connection) -> Unit>(
            { it.insertCall(status = "error", errorCode = "Prompt was: hi") }, // free text never fits error_code
            { it.insertCall(status = "ok", errorCode = "rate_limited") }, // ok must have no error code
            { it.insertCall(status = "error", errorCode = null) }, // and a failure must have one
            { it.insertCall(userId = null, billedTo = "user") }, // a user-billed call names the user
            { it.run(route + "('photo', '$model', '$model', 100, 100)") }, // fallback = primary
            { it.run(route + "('photo', '$model', NULL, 100, 2000000)") }, // over $1 per call
            { it.run(route + "('coach', '$model', NULL, 100, 100)") }, // unknown task
            { it.run("INSERT INTO ai.kill_switches (key) VALUES ('model:Bad Model')") },
            { it.run("INSERT INTO ai.kill_switches (key) VALUES ('task:coach')") },
            { it.run("UPDATE ai.spend_settings SET soft_limit_micros = 5000000, hard_limit_micros = 4000000") },
            { it.insertPrice(model = "no-slash") },
        )

        asOwner { conn -> badStatements.forEach { sql -> assertSqlState(CHECK_VIOLATION) { sql(conn) } } }
        // A system call needs no user, and an empty hard limit means chat never stops.
        asOwner { conn ->
            conn.insertCall(userId = null, billedTo = "system", status = "timeout", errorCode = "provider_timeout")
            conn.run("UPDATE ai.spend_settings SET hard_limit_micros = NULL")
            conn.run("UPDATE ai.spend_settings SET hard_limit_micros = 4000000")
        }
    }

    @Test
    fun seeds_sevenSwitchesOn_andTheD2SpendLimits() {
        asOwner { conn ->
            val seeded = "('all', 'companion', 'task:chat', 'task:photo', 'task:memory_upkeep', 'task:proactive', " +
                "'task:report_summary')"
            assertEquals(7, conn.queryInt("SELECT count(*) FROM ai.kill_switches WHERE key IN $seeded AND NOT is_off"))
            assertEquals(1, conn.queryInt("SELECT count(*) FROM ai.spend_settings"))
            assertEquals(2_000_000, conn.queryInt("SELECT soft_limit_micros FROM ai.spend_settings"))
            // One settings row only: its primary key is the constant true.
            assertSqlState(UNIQUE_VIOLATION) {
                conn.run("INSERT INTO ai.spend_settings (soft_limit_micros) VALUES (1)")
            }
        }
    }
}
