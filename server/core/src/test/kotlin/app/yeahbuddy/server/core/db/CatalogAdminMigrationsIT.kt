// M03 migrations against a REAL Postgres: V006 (catalog schema) and V007 (admin schema). Checks least privilege per
// role (the API only reads the catalog and never sees admin; the admin service writes the catalog but never deletes an
// exercise; audit_log is insert-only), the append-only trigger, and the CHECK constraints.
// Skipped automatically when Docker isn't running.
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
class CatalogAdminMigrationsIT {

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

        private val CATALOG_TABLES =
            listOf("exercises", "exercise_media", "programs", "program_items", "catalog_versions")
        private val ADMIN_TABLES = listOf("admin_users", "admin_sessions", "audit_log")
    }

    private fun <T> asOwner(block: (Connection) -> T) = postgres.connectAs(postgres.username, postgres.password, block)

    private fun <T> asApi(block: (Connection) -> T) = postgres.connectAs("app_api", TestPostgres.API_PASSWORD, block)

    private fun <T> asRole(role: String, block: (Connection) -> T) =
        postgres.connectAs(role, TestPostgres.ROLE_PASSWORD, block)

    private fun Connection.insertExercise(id: UUID = UUID.randomUUID()): UUID {
        run(
            "INSERT INTO catalog.exercises (id, slug, name, body_part, equipment, level, category) " +
                "VALUES ('$id', 'ex-$id', 'Row $id', 'back', 'barbell', 'beginner', 'strength')",
        )
        return id
    }

    private fun Connection.insertProgram(id: UUID = UUID.randomUUID()): UUID {
        run(
            "INSERT INTO catalog.programs (id, slug, name, split, level, location_type) " +
                "VALUES ('$id', 'prog-$id', 'Pull', 'pull', 'beginner', 'full_gym')",
        )
        return id
    }

    private fun Connection.insertAudit() = run(
        "INSERT INTO admin.audit_log (action, entity_type, entity_id) VALUES ('exercise.update', 'exercise', 'x')",
    )

    @Test
    fun appApi_readsTheCatalog_butCannotWriteIt() {
        val exerciseId = asOwner { it.insertExercise() }

        asApi { conn ->
            CATALOG_TABLES.forEach { table -> conn.queryInt("SELECT count(*) FROM catalog.$table") }
            assertSqlState(INSUFFICIENT_PRIVILEGE) { conn.insertExercise() }
            assertSqlState(INSUFFICIENT_PRIVILEGE) {
                conn.run("UPDATE catalog.exercises SET name = 'x' WHERE id = '$exerciseId'")
            }
            assertSqlState(INSUFFICIENT_PRIVILEGE) {
                conn.run("DELETE FROM catalog.exercises WHERE id = '$exerciseId'")
            }
            assertSqlState(INSUFFICIENT_PRIVILEGE) { conn.run("INSERT INTO catalog.catalog_versions DEFAULT VALUES") }
        }
    }

    @Test
    fun appApi_appWorker_andAppReadonly_cannotSeeTheAdminSchema() {
        listOf<((Connection) -> Unit) -> Unit>(
            { block -> asApi(block) },
            { block -> asRole("app_worker", block) },
            { block -> asRole("app_readonly", block) },
        ).forEach { connect ->
            connect { conn ->
                ADMIN_TABLES.forEach { table ->
                    assertSqlState(INSUFFICIENT_PRIVILEGE) { conn.queryInt("SELECT count(*) FROM admin.$table") }
                }
            }
        }
    }

    @Test
    fun appWorker_andAppReadonly_readTheCatalog() {
        listOf("app_worker", "app_readonly").forEach { role ->
            asRole(role) { conn ->
                CATALOG_TABLES.forEach { table -> conn.queryInt("SELECT count(*) FROM catalog.$table") }
                assertSqlState(INSUFFICIENT_PRIVILEGE) { conn.insertExercise() }
            }
        }
    }

    @Test
    fun appAdmin_writesTheCatalog_butNeverDeletesAnExercise() {
        asRole("app_admin") { conn ->
            val exerciseId = conn.insertExercise()
            conn.run("UPDATE catalog.exercises SET pending = '{\"name\": \"Bent-over row\"}' WHERE id = '$exerciseId'")
            conn.run(
                "INSERT INTO catalog.exercise_media (id, exercise_id, object_path, position) " +
                    "VALUES (gen_random_uuid(), '$exerciseId', 'exercises/row/0.jpg', 0)",
            )
            conn.run("DELETE FROM catalog.exercise_media WHERE exercise_id = '$exerciseId'")
            val programId = conn.insertProgram()
            conn.run(
                "INSERT INTO catalog.program_items (id, program_id, exercise_id, position, sets, rep_min, rep_max) " +
                    "VALUES (gen_random_uuid(), '$programId', '$exerciseId', 0, 3, 8, 12)",
            )
            conn.run("DELETE FROM catalog.programs WHERE id = '$programId'") // a draft program may go; items cascade
            conn.run("INSERT INTO catalog.catalog_versions (published_by, note) VALUES (gen_random_uuid(), 'v')")

            assertSqlState(INSUFFICIENT_PRIVILEGE) {
                conn.run("DELETE FROM catalog.exercises WHERE id = '$exerciseId'")
            }
        }
    }

    @Test
    fun appAdmin_managesAdminsAndSessions() {
        asRole("app_admin") { conn ->
            val adminId = UUID.randomUUID()
            conn.run(
                "INSERT INTO admin.admin_users (id, email, role) " +
                    "VALUES ('$adminId', 'Boss@Example.test', 'super_admin')",
            )
            conn.run("UPDATE admin.admin_users SET status = 'suspended' WHERE id = '$adminId'")
            conn.run(
                "INSERT INTO admin.admin_sessions (id_hash, admin_id, csrf_secret, expires_at) " +
                    "VALUES (sha256('cookie'::bytea), '$adminId', 'secret'::bytea, now() + interval '8 hours')",
            )
            conn.run("DELETE FROM admin.admin_sessions WHERE admin_id = '$adminId'")
            assertSqlState(UNIQUE_VIOLATION) {
                conn.run(
                    "INSERT INTO admin.admin_users (id, email, role) " +
                        "VALUES (gen_random_uuid(), 'boss@example.test', 'admin')",
                )
            }
            assertSqlState(INSUFFICIENT_PRIVILEGE) { conn.run("DELETE FROM admin.admin_users WHERE id = '$adminId'") }
        }
    }

    @Test
    fun auditLog_isInsertAndSelectOnly_forAppAdmin() {
        asRole("app_admin") { conn ->
            conn.insertAudit()
            assertEquals(true, conn.queryInt("SELECT count(*) FROM admin.audit_log") >= 1)
            assertSqlState(INSUFFICIENT_PRIVILEGE) { conn.run("UPDATE admin.audit_log SET reason = 'edited'") }
            assertSqlState(INSUFFICIENT_PRIVILEGE) { conn.run("DELETE FROM admin.audit_log") }
        }
    }

    @Test
    fun auditLog_trigger_rejectsChanges_evenByTheOwner() {
        asOwner { conn ->
            conn.insertAudit()
            assertSqlState(RAISE_EXCEPTION) { conn.run("UPDATE admin.audit_log SET reason = 'edited'") }
            assertSqlState(RAISE_EXCEPTION) { conn.run("DELETE FROM admin.audit_log") }
            assertSqlState(RAISE_EXCEPTION) { conn.run("TRUNCATE admin.audit_log") }
            assertEquals(true, conn.queryInt("SELECT count(*) FROM admin.audit_log") >= 1)
        }
    }

    @Test
    fun checks_rejectUnknownValues() {
        val exerciseId = asOwner { it.insertExercise() }
        val programId = asOwner { it.insertProgram() }
        val item =
            "INSERT INTO catalog.program_items (id, program_id, exercise_id, position, sets, rep_min, rep_max) " +
                "VALUES (gen_random_uuid(), '$programId', '$exerciseId', "
        val badStatements = listOf(
            "UPDATE catalog.exercises SET status = 'archived' WHERE id = '$exerciseId'",
            "UPDATE catalog.exercises SET level = 'elite' WHERE id = '$exerciseId'",
            "UPDATE catalog.exercises SET body_part = 'neck' WHERE id = '$exerciseId'",
            "UPDATE catalog.exercises SET ppl_tag = 'upper' WHERE id = '$exerciseId'",
            "UPDATE catalog.exercises SET instructions = '{\"step\": 1}' WHERE id = '$exerciseId'",
            "UPDATE catalog.exercises SET pending = '[]' WHERE id = '$exerciseId'",
            // Published needs a real version; a draft never has one.
            "UPDATE catalog.exercises SET status = 'published' WHERE id = '$exerciseId'",
            "UPDATE catalog.exercises SET catalog_version = 5 WHERE id = '$exerciseId'",
            "UPDATE catalog.programs SET split = 'arms' WHERE id = '$programId'",
            "UPDATE catalog.programs SET level = 'expert' WHERE id = '$programId'",
            item + "0, 3, 12, 8)", // rep_max < rep_min
            item + "1, 11, 8, 12)", // more than 10 sets
            item + "2, 0, 8, 12)",
            "INSERT INTO catalog.exercise_media (id, exercise_id, kind, object_path, position) " +
                "VALUES (gen_random_uuid(), '$exerciseId', 'gif', 'a.gif', 0)",
            "INSERT INTO admin.admin_users (id, email, role) VALUES (gen_random_uuid(), 'a@example.test', 'owner')",
            "INSERT INTO admin.admin_users (id, email, role, status) " +
                "VALUES (gen_random_uuid(), 'b@example.test', 'admin', 'banned')",
        )

        asOwner { conn -> badStatements.forEach { sql -> assertSqlState(CHECK_VIOLATION) { conn.run(sql) } } }
        // A published row with its version is fine.
        asOwner {
            it.run("UPDATE catalog.exercises SET status = 'published', catalog_version = 1 WHERE id = '$exerciseId'")
        }
    }

    @Test
    fun mediaPositions_canBeSwappedInOneTransaction_butNeverEndDuplicated() {
        asRole("app_admin") { conn ->
            val exerciseId = conn.insertExercise()
            val media = "INSERT INTO catalog.exercise_media (id, exercise_id, object_path, position) " +
                "VALUES (gen_random_uuid(), '$exerciseId', "
            conn.run(media + "'a.jpg', 0), (gen_random_uuid(), '$exerciseId', 'b.jpg', 1)")

            // Swap 0 <-> 1 in one statement: the unique check waits for the commit.
            conn.run(
                "UPDATE catalog.exercise_media SET position = 1 - position WHERE exercise_id = '$exerciseId'",
            )
            assertEquals(
                0,
                conn.queryInt(
                    "SELECT position FROM catalog.exercise_media WHERE exercise_id = '$exerciseId' " +
                        "AND object_path = 'b.jpg'",
                ),
            )
            assertSqlState(UNIQUE_VIOLATION) { conn.run(media + "'c.jpg', 0)") }
        }
    }

    @Test
    fun newCatalogTables_getTheSameRights() {
        asOwner { it.run("CREATE TABLE catalog.it_default_privs (id int PRIMARY KEY)") }
        try {
            asRole("app_admin") { it.run("INSERT INTO catalog.it_default_privs VALUES (1)") }
            asApi { conn ->
                assertEquals(1, conn.queryInt("SELECT count(*) FROM catalog.it_default_privs"))
                assertSqlState(INSUFFICIENT_PRIVILEGE) { conn.run("INSERT INTO catalog.it_default_privs VALUES (2)") }
            }
        } finally {
            asOwner { it.run("DROP TABLE catalog.it_default_privs") }
        }
    }
}
