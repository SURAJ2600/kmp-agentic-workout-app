// Migration 2 → 3 (M05): a phone on the M03 schema must end up with exactly the tables a fresh install gets, keep its
// catalog, and lose only the never-used placeholder workout table. Also checks the CHECK constraints guard bad values.
package app.yeahbuddy.db

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import app.yeahbuddy.db.TrainingRows.set
import app.yeahbuddy.db.TrainingRows.workout
import app.yeahbuddy.db.TrainingRows.workoutExercise
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

class TrainingMigrationTest {

    /** A phone on schema v2: the M03 catalog (migrated from v1, as real installs were) with one exercise in it. */
    private fun v2Phone() = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY).apply {
        execute(
            null,
            "CREATE TABLE workout (id TEXT NOT NULL PRIMARY KEY, name TEXT NOT NULL, " +
                "started_at INTEGER NOT NULL, finished_at INTEGER)",
            0,
        )
        execute(null, "INSERT INTO workout VALUES ('w1', 'Push day', 1000, NULL)", 0)
        YeahBuddyDatabase.Schema.migrate(this, oldVersion = 1, newVersion = 2)
        execute(
            null,
            "INSERT INTO catalog_exercise(id, slug, name, search_text, body_part, primary_muscles, " +
                "secondary_muscles, equipment, level, category, default_rest_seconds, instructions, " +
                "contraindications, alternative_ids) " +
                "VALUES ('bench', 'bench', 'Bench press', 'bench press', 'chest', '[]', '[]', 'barbell', " +
                "'beginner', 'strength', 90, '[]', '[]', '[]')",
            0,
        )
        execute(null, "INSERT INTO catalog_state(id, version, etag) VALUES (1, 4, NULL)", 0)
    }

    @Test
    fun given_v2Phone_when_migratedToLatest_then_schemaEqualsFreshInstall() {
        val migrated = v2Phone()

        YeahBuddyDatabase.Schema.migrate(migrated, oldVersion = 2, newVersion = YeahBuddyDatabase.Schema.version)

        assertEquals(freshDriver().schema(), migrated.schema())
    }

    @Test
    fun given_v2Phone_when_migratedToV3_then_catalogKept_andWorkoutTablesUsable() {
        val driver = v2Phone()

        YeahBuddyDatabase.Schema.migrate(driver, oldVersion = 2, newVersion = 3)

        val db = YeahBuddyDatabase(driver)
        assertEquals("Bench press", db.catalogQueries.visibleExercise("bench").executeAsOne().name)
        assertEquals(4L, db.catalogQueries.state().executeAsOne().version)
        assertNull(db.workoutQueries.activeWorkout().executeAsOneOrNull()) // the placeholder row is gone
        db.workoutQueries.upsertWorkout(workout("w2", endedAt = null))
        db.trainingQueries.saveActiveSession("w2", null, null, null, null)
        assertEquals("w2", db.workoutQueries.activeWorkout().executeAsOne().id)
    }

    // ---- CHECK constraints (same values the server allows) ----

    private val db = YeahBuddyDatabase(freshDriver())

    @Test
    fun given_unknownSource_when_workoutSaved_then_rejected() {
        assertFailsWith<Exception> { db.workoutQueries.upsertWorkout(workout("w1", source = "today_card_x")) }
    }

    @Test
    fun given_unknownSetKind_when_saved_then_rejected() {
        assertFailsWith<Exception> { db.workoutQueries.upsertSet(set("s1", "we1", kind = "superset")) }
    }

    @Test
    fun given_outOfRangeRepsOrWeight_when_saved_then_rejected() {
        assertFailsWith<Exception> { db.workoutQueries.upsertSet(set("s1", "we1", reps = 1_001)) }
        assertFailsWith<Exception> { db.workoutQueries.upsertSet(set("s2", "we1", reps = -1)) }
        assertFailsWith<Exception> { db.workoutQueries.upsertSet(set("s3", "we1", weightKg = -0.5)) }
        assertFailsWith<Exception> { db.workoutQueries.upsertSet(set("s4", "we1", weightKg = 10_000.0)) }
    }

    @Test
    fun given_boundaryRepsAndWeight_when_saved_then_accepted() {
        db.workoutQueries.upsertWorkoutExercise(workoutExercise("we1", "w1"))

        db.workoutQueries.upsertSet(set("s1", "we1", position = 0, reps = 0, weightKg = 0.0))
        db.workoutQueries.upsertSet(set("s2", "we1", position = 1, reps = 1_000, weightKg = 9_999.99))

        assertEquals(listOf(0L, 1_000L), db.workoutQueries.setsOf("w1").executeAsList().map { it.reps })
    }

    @Test
    fun given_unknownOutboxOpOrTable_when_inserted_then_rejected() {
        val q = db.trainingQueries
        assertFailsWith<Exception> { q.insertOutbox("c1", "workout", "w1", "patch", 0) }
        assertFailsWith<Exception> { q.insertOutbox("c2", "catalog_exercise", "e1", "upsert", 0) }
        q.insertOutbox("c3", "workout_set", "s1", "delete", 0)
        assertEquals(1L, q.countOutbox().executeAsOne())
    }

    @Test
    fun given_unknownRecordKind_when_saved_then_rejected() {
        assertFailsWith<Exception> {
            db.trainingQueries.upsertRecord(
                Personal_record("r1", "bench", "max_volume", 1.0, null, 0, 0, 0, 0, false),
            )
        }
    }
}
