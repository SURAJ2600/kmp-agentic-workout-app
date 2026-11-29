// M06 migration against a REAL Postgres: V009 (training + sync schemas). Checks the server_version trigger (run as
// app_api, so the API's own sequence rights are proven), the CHECKs and the settings UNIQUE, least privilege (the API
// never deletes training rows: tombstones only; only the worker purges; admin and readonly see nothing), the cascade on
// account deletion, and that sync.purge raises the full-resync watermark.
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
import java.time.OffsetDateTime
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@Testcontainers(disabledWithoutDocker = true)
class TrainingSyncMigrationsIT {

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

        private val TRAINING_TABLES =
            listOf("workouts", "workout_exercises", "sets", "personal_records", "user_exercise_settings")
    }

    /** The ids of one user's row in each synced table, created through app_api. */
    private data class Rows(
        val uid: String,
        val exercise: UUID,
        val workout: UUID,
        val workoutExercise: UUID,
        val set: UUID,
        val pr: UUID,
        val setting: UUID,
    ) {
        fun idOf(table: String) = when (table) {
            "workouts" -> workout
            "workout_exercises" -> workoutExercise
            "sets" -> set
            "personal_records" -> pr
            else -> setting
        }
    }

    private fun <T> asOwner(block: (Connection) -> T) = postgres.connectAs(postgres.username, postgres.password, block)

    private fun <T> asApi(block: (Connection) -> T) = postgres.connectAs("app_api", TestPostgres.API_PASSWORD, block)

    private fun <T> asRole(role: String, block: (Connection) -> T) =
        postgres.connectAs(role, TestPostgres.ROLE_PASSWORD, block)

    private fun newUser(id: String = "uid-${UUID.randomUUID()}"): String {
        asOwner { it.run("INSERT INTO identity.users (id) VALUES ('$id')") }
        return id
    }

    private fun newExercise(id: UUID = UUID.randomUUID()): UUID {
        asOwner {
            it.run(
                "INSERT INTO catalog.exercises (id, slug, name, body_part, equipment, level, category) " +
                    "VALUES ('$id', 'ex-$id', 'Row $id', 'back', 'barbell', 'beginner', 'strength')",
            )
        }
        return id
    }

    private fun insertWorkout(uid: String, id: UUID = UUID.randomUUID(), source: String = "empty") =
        "INSERT INTO training.workouts (id, user_id, started_at, source) VALUES ('$id', '$uid', now(), '$source')"

    /** One row in every synced table for a new user, written the way the API will write them. */
    private fun seedRows(): Rows {
        val rows = Rows(
            uid = newUser(),
            exercise = newExercise(),
            workout = UUID.randomUUID(),
            workoutExercise = UUID.randomUUID(),
            set = UUID.randomUUID(),
            pr = UUID.randomUUID(),
            setting = UUID.randomUUID(),
        )
        asApi { conn ->
            with(rows) {
                conn.run(insertWorkout(uid, workout))
                conn.run(
                    "INSERT INTO training.workout_exercises (id, workout_id, user_id, exercise_id, position) " +
                        "VALUES ('$workoutExercise', '$workout', '$uid', '$exercise', 0)",
                )
                conn.run(
                    "INSERT INTO training.sets (id, workout_exercise_id, user_id, position, reps, weight_kg) " +
                        "VALUES ('$set', '$workoutExercise', '$uid', 0, 12, 60)",
                )
                conn.run(
                    "INSERT INTO training.personal_records (id, user_id, exercise_id, kind, value, set_id, " +
                        "achieved_at) VALUES ('$pr', '$uid', '$exercise', 'e1rm', 84, '$set', now())",
                )
                conn.run(
                    "INSERT INTO training.user_exercise_settings (id, user_id, exercise_id, rest_seconds) " +
                        "VALUES ('$setting', '$uid', '$exercise', 120)",
                )
            }
        }
        return rows
    }

    private fun Connection.versionAndSyncedAt(table: String, id: UUID): Pair<Long, OffsetDateTime> =
        createStatement().use { st ->
            st.executeQuery("SELECT server_version, synced_at FROM training.$table WHERE id = '$id'").use {
                it.next()
                it.getLong(1) to it.getObject(2, OffsetDateTime::class.java)
            }
        }

    private fun Connection.queryLong(sql: String): Long = createStatement().use { st ->
        st.executeQuery(sql).use {
            it.next()
            it.getLong(1)
        }
    }

    @Test
    fun trigger_stampsARisingVersionAndSyncedAt_onInsertAndUpdate_runAsAppApi() {
        val rows = seedRows()

        asApi { conn ->
            TRAINING_TABLES.forEach { table ->
                val id = rows.idOf(table)
                val (insertVersion, insertSyncedAt) = conn.versionAndSyncedAt(table, id)
                // The client can't choose a version or a sync time: the trigger overwrites both.
                conn.run(
                    "UPDATE training.$table SET server_version = 999999999, synced_at = '2001-01-01Z' " +
                        "WHERE id = '$id'",
                )
                val (updateVersion, updateSyncedAt) = conn.versionAndSyncedAt(table, id)

                assertTrue(insertVersion > 0, table)
                assertTrue(updateVersion > insertVersion, "$table: $updateVersion > $insertVersion")
                assertTrue(updateVersion < 999999999, table)
                assertTrue(updateSyncedAt > insertSyncedAt, "$table: $updateSyncedAt > $insertSyncedAt")
            }
            // The API reads the sequence's last value to spot a cursor from another database.
            assertTrue(conn.queryLong("SELECT last_value FROM sync.server_version_seq") > 0)
        }
    }

    @Test
    fun workoutSource_acceptsExercise_andTheChecksRejectBadValues() {
        val uid = newUser()

        asApi { conn ->
            listOf("empty", "program", "today_card", "companion", "repeat", "import", "exercise").forEach {
                conn.run(insertWorkout(uid, source = it))
            }
            assertSqlState(CHECK_VIOLATION) { conn.run(insertWorkout(uid, source = "guess")) }

            val id = UUID.randomUUID()
            conn.run(insertWorkout(uid, id))
            fun set(assignment: String) = "UPDATE training.workouts SET $assignment WHERE id = '$id'"
            conn.run(set("title = repeat('t', 80), notes = repeat('n', 2000)"))
            assertSqlState(CHECK_VIOLATION) { conn.run(set("title = repeat('t', 81)")) }
            assertSqlState(CHECK_VIOLATION) { conn.run(set("notes = repeat('n', 2001)")) }
        }
    }

    @Test
    fun setAndExerciseChecks_rejectOneStepOutside() {
        val rows = seedRows()

        asApi { conn ->
            fun setUpdate(assignment: String) = "UPDATE training.sets SET $assignment WHERE id = '${rows.set}'"
            conn.run(setUpdate("reps = 1000, weight_kg = 0, kind = 'failure'"))
            listOf("reps = 1001", "reps = -1", "weight_kg = -0.01", "kind = 'heavy'", "duration_seconds = -1")
                .forEach { assertSqlState(CHECK_VIOLATION) { conn.run(setUpdate(it)) } }

            val exerciseNotes = "UPDATE training.workout_exercises SET notes = repeat('n', %d) " +
                "WHERE id = '${rows.workoutExercise}'"
            conn.run(exerciseNotes.format(500))
            assertSqlState(CHECK_VIOLATION) { conn.run(exerciseNotes.format(501)) }
            assertSqlState(CHECK_VIOLATION) {
                conn.run("UPDATE training.personal_records SET kind = 'fastest' WHERE id = '${rows.pr}'")
            }
        }
    }

    @Test
    fun exerciseSettings_areUniquePerUserAndExercise() {
        val rows = seedRows()

        asApi { conn ->
            assertSqlState(UNIQUE_VIOLATION) {
                conn.run(
                    "INSERT INTO training.user_exercise_settings (id, user_id, exercise_id) " +
                        "VALUES (gen_random_uuid(), '${rows.uid}', '${rows.exercise}')",
                )
            }
            // Another user may have a setting for the same exercise.
            val other = newUser()
            conn.run(
                "INSERT INTO training.user_exercise_settings (id, user_id, exercise_id) " +
                    "VALUES (gen_random_uuid(), '$other', '${rows.exercise}')",
            )
        }
    }

    @Test
    fun appApi_neverDeletesTrainingRows_tombstonesOnly() {
        val rows = seedRows()

        asApi { conn ->
            TRAINING_TABLES.forEach { table ->
                val id = rows.idOf(table)
                assertSqlState(INSUFFICIENT_PRIVILEGE) { conn.run("DELETE FROM training.$table WHERE id = '$id'") }
                conn.run("UPDATE training.$table SET deleted = true WHERE id = '$id'")
            }
        }

        asOwner { conn ->
            TRAINING_TABLES.forEach { table ->
                val tombstones = "SELECT count(*) FROM training.$table WHERE id = '${rows.idOf(table)}' AND deleted"
                assertEquals(1, conn.queryInt(tombstones), table)
            }
        }
    }

    @Test
    fun syncTables_appApiRecordsChanges_butCannotDeleteThemPurgeOrMoveTheWatermark() {
        val uid = newUser()
        val changeId = UUID.randomUUID()

        asApi { conn ->
            conn.run("INSERT INTO sync.applied_changes (user_id, change_id) VALUES ('$uid', '$changeId')")
            // A retried change is caught by the primary key.
            assertSqlState(UNIQUE_VIOLATION) {
                conn.run("INSERT INTO sync.applied_changes (user_id, change_id) VALUES ('$uid', '$changeId')")
            }
            assertEquals(1, conn.queryInt("SELECT count(*) FROM sync.purge_state"))

            assertSqlState(INSUFFICIENT_PRIVILEGE) { conn.run("DELETE FROM sync.applied_changes") }
            assertSqlState(INSUFFICIENT_PRIVILEGE) { conn.run("UPDATE sync.purge_state SET min_valid_version = 0") }
            assertSqlState(INSUFFICIENT_PRIVILEGE) { conn.run("SELECT sync.purge()") }
        }
        // Not just blocked by the table rights inside it: only the worker may call the purge at all.
        asOwner { conn ->
            listOf("app_api" to 0, "app_admin" to 0, "app_privacy" to 0, "app_readonly" to 0, "app_worker" to 1)
                .forEach { (role, expected) ->
                    val canExecute = "SELECT has_function_privilege('$role', 'sync.purge(int, int)', 'EXECUTE')::int"
                    assertEquals(expected, conn.queryInt(canExecute), role)
                }
        }
    }

    @Test
    fun trainingAndSync_areClosedToAdminAndReadonly() {
        listOf("app_admin", "app_readonly").forEach { role ->
            asRole(role) { conn ->
                (TRAINING_TABLES.map { "training.$it" } + listOf("sync.applied_changes", "sync.purge_state"))
                    .forEach { table ->
                        assertSqlState(INSUFFICIENT_PRIVILEGE) { conn.queryInt("SELECT count(*) FROM $table") }
                    }
            }
        }
    }

    @Test
    fun deletingAUser_deletesItsTrainingRowsAndAppliedChanges() {
        val rows = seedRows()
        asApi {
            it.run("INSERT INTO sync.applied_changes (user_id, change_id) VALUES ('${rows.uid}', gen_random_uuid())")
        }

        asRole("app_privacy") { it.run("DELETE FROM identity.users WHERE id = '${rows.uid}'") }

        asOwner { conn ->
            (TRAINING_TABLES.map { "training.$it" } + "sync.applied_changes").forEach { table ->
                assertEquals(0, conn.queryInt("SELECT count(*) FROM $table WHERE user_id = '${rows.uid}'"), table)
            }
        }
    }

    @Test
    fun purge_deletesOldTombstonesAndAppliedChanges_andRaisesTheWatermark() {
        val kept = seedRows()
        val purged = seedRows()
        asApi { conn ->
            conn.run("UPDATE training.sets SET deleted = true WHERE id = '${purged.set}'")
            conn.run("UPDATE training.workouts SET deleted = true WHERE id = '${purged.workout}'")
            conn.run(
                "INSERT INTO sync.applied_changes (user_id, change_id) VALUES ('${purged.uid}', gen_random_uuid())",
            )
        }
        val newestTombstone = asOwner {
            it.queryLong("SELECT server_version FROM training.workouts WHERE id = '${purged.workout}'")
        }

        asRole("app_worker") { conn ->
            // Default ages: nothing here is 90 / 30 days old yet.
            assertEquals(0L, conn.queryLong("SELECT sync.purge()"))
            assertTrue(conn.queryLong("SELECT min_valid_version FROM sync.purge_state") < newestTombstone)

            // Age 0: every tombstone and applied change written before this statement goes.
            assertTrue(conn.queryLong("SELECT sync.purge(0, 0)") >= 3)
            assertTrue(conn.queryLong("SELECT min_valid_version FROM sync.purge_state") >= newestTombstone)
        }

        asOwner { conn ->
            fun count(table: String, uid: String) = conn.queryInt("SELECT count(*) FROM $table WHERE user_id = '$uid'")
            // The workout's tombstone went, and with it (cascade) its exercise; live rows stay.
            assertEquals(0, count("training.workouts", purged.uid))
            assertEquals(0, count("training.workout_exercises", purged.uid))
            assertEquals(0, count("training.sets", purged.uid))
            assertEquals(1, count("training.personal_records", purged.uid))
            assertEquals(0, count("sync.applied_changes", purged.uid))
            TRAINING_TABLES.forEach { assertEquals(1, count("training.$it", kept.uid), it) }
        }
    }
}
