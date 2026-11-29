// Migration 3 → 4 (M06): a phone with M05 workout data must end up with exactly the tables a fresh install gets, keep
// every row (the workout table is rebuilt to widen its `source` CHECK), and flag that data as "from before sync" so the
// first account adopts it. A phone without workout data is not flagged.
package app.yeahbuddy.db

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import app.yeahbuddy.db.TrainingRows.set
import app.yeahbuddy.db.TrainingRows.workout
import app.yeahbuddy.db.TrainingRows.workoutExercise
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SyncMigrationTest {

    /** A phone on schema v3 (M05), migrated from v1 as real installs were. */
    private fun v3Phone() = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY).apply {
        execute(
            null,
            "CREATE TABLE workout (id TEXT NOT NULL PRIMARY KEY, name TEXT NOT NULL, " +
                "started_at INTEGER NOT NULL, finished_at INTEGER)",
            0,
        )
        YeahBuddyDatabase.Schema.migrate(this, oldVersion = 1, newVersion = 3)
    }

    /** M05 data: a finished and an open workout (with its session), a PR, a setting and unsent outbox rows. */
    private fun JdbcSqliteDriver.logM05Data() = YeahBuddyDatabase(this).apply {
        workoutQueries.upsertWorkout(workout("done", startedAt = 1_000, source = "program"))
        workoutQueries.upsertWorkout(workout("open", startedAt = 5_000, endedAt = null, source = "exercise"))
        workoutQueries.upsertWorkoutExercise(workoutExercise("we1", "done"))
        workoutQueries.upsertSet(set("s1", "we1"))
        trainingQueries.upsertRecord(Personal_record("r1", "bench", "e1rm", 80.0, "s1", 2_000, 2_000, 2_000, 0, false))
        trainingQueries.upsertSetting(setting("u1"))
        trainingQueries.insertOutbox("c1", "workout", "open", "upsert", 5_000)
        trainingQueries.saveActiveSession("open", null, null, null, null)
    }

    private fun migrate(driver: JdbcSqliteDriver) =
        YeahBuddyDatabase.Schema.migrate(driver, oldVersion = 3, newVersion = 4)

    @Test
    fun given_v3PhoneWithData_when_migratedToV4_then_schemaEqualsFreshInstall() {
        val migrated = v3Phone().apply { logM05Data() }

        migrate(migrated)

        assertEquals(4L, YeahBuddyDatabase.Schema.version)
        assertEquals(freshDriver().schema(), migrated.schema())
    }

    @Test
    fun given_v3PhoneWithData_when_migrated_then_everyRowKept_andTheOpenWorkoutIsStillActive() {
        val driver = v3Phone().apply { logM05Data() }

        migrate(driver)

        val db = YeahBuddyDatabase(driver)
        assertEquals(
            listOf("done|1000|3601000|program", "open|5000||exercise"),
            driver.rows("SELECT id, started_at, ended_at, source FROM workout ORDER BY id", 4),
        )
        assertEquals(listOf("s1"), db.workoutQueries.setsOf("done").executeAsList().map { it.id })
        assertEquals(80.0, db.trainingQueries.recordsOf("bench").executeAsOne().value_)
        assertEquals(120L, db.trainingQueries.settingOf("bench").executeAsOne().rest_seconds)
        assertEquals(1L, db.trainingQueries.countOutbox().executeAsOne())
        assertEquals("open", db.workoutQueries.activeWorkout().executeAsOne().id)
    }

    @Test
    fun given_v3PhoneWithData_when_migrated_then_itIsFlaggedLegacyUnowned_withNoOwnerOrCursor() {
        val driver = v3Phone().apply { logM05Data() }

        migrate(driver)

        val state = YeahBuddyDatabase(driver).syncQueries.state().executeAsOne()
        assertTrue(state.legacy_unowned)
        assertNull(state.owner_uid)
        assertEquals(0L, state.cursor)
        assertNull(state.last_success_at)
    }

    @Test
    fun given_v3PhoneWithOnlyASetting_when_migrated_then_itIsFlaggedLegacyUnowned() {
        val driver = v3Phone().apply { YeahBuddyDatabase(this).trainingQueries.upsertSetting(setting("u1")) }

        migrate(driver)

        assertTrue(YeahBuddyDatabase(driver).syncQueries.state().executeAsOne().legacy_unowned)
    }

    @Test
    fun given_v3PhoneWithoutWorkoutData_when_migrated_then_notFlagged() {
        val driver = v3Phone()

        migrate(driver)

        assertFalse(YeahBuddyDatabase(driver).syncQueries.state().executeAsOne().legacy_unowned)
    }

    @Test
    fun given_freshInstall_when_stateRead_then_oneUnflaggedRowWithDefaults() {
        val state = YeahBuddyDatabase(freshDriver()).syncQueries.state().executeAsOne()

        assertFalse(state.legacy_unowned)
        assertNull(state.owner_uid)
        assertEquals(0L, state.cursor)
    }

    @Test
    fun given_migratedPhone_when_workoutsFromEverySourceSaved_then_accepted_andAnUnknownOneRejected() {
        val driver = v3Phone().also { migrate(it) }
        val q = YeahBuddyDatabase(driver).workoutQueries

        SOURCES.forEach { q.upsertWorkout(workout("w-$it", source = it)) }

        assertEquals(SOURCES.size.toLong(), driver.rows("SELECT count(*) FROM workout", 1).single().toLong())
        assertFailsWith<Exception> { q.upsertWorkout(workout("bad", source = "wearable")) }
    }

    private fun setting(id: String) = User_exercise_setting(id, "bench", 120, null, null, null, 0, 0, 0, false)

    private companion object {
        val SOURCES = listOf("empty", "program", "exercise", "today_card", "companion", "repeat", "import")
    }
}
