// The Sync.sq queries against an in-memory SQLite DB: pulled rows land through UPDATE, then INSERT OR IGNORE (new row
// added, existing row updated in place with phone-only columns kept), a setting is re-keyed to the server's id, and
// sign-out wipes every workout row while the catalog stays.
package app.yeahbuddy.db

import app.yeahbuddy.db.TrainingRows.set
import app.yeahbuddy.db.TrainingRows.workout
import app.yeahbuddy.db.TrainingRows.workoutExercise
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull

class SyncQueriesTest {

    private val driver = freshDriver()
    private val db = YeahBuddyDatabase(driver)
    private val sync = db.syncQueries

    private fun count(table: String) = driver.rows("SELECT count(*) FROM $table", 1).single().toLong()

    private fun applyWorkout(id: String, title: String?, serverVersion: Long, createdAt: Long = 7_000) {
        sync.updatePulledWorkout(
            startedAt = 1_000, endedAt = 2_000, source = "today_card", programId = null, title = title, notes = null,
            caloriesEst = 150, updatedAt = 2_000, serverVersion = serverVersion, deleted = false, id = id,
        )
        sync.insertPulledWorkout(
            id = id, startedAt = 1_000, endedAt = 2_000, source = "today_card", programId = null, title = title,
            notes = null, caloriesEst = 150, createdAt = createdAt, updatedAt = 2_000, serverVersion = serverVersion,
            deleted = false,
        )
    }

    private fun applySetting(id: String, restSeconds: Long?, serverVersion: Long) {
        sync.rekeySetting(id = id, exerciseId = "bench")
        sync.updatePulledSetting(
            exerciseId = "bench", restSeconds = restSeconds, repMin = 8, repMax = 12, incrementKg = 2.5,
            updatedAt = 3_000, serverVersion = serverVersion, deleted = false, id = id,
        )
        sync.insertPulledSetting(
            id = id, exerciseId = "bench", restSeconds = restSeconds, repMin = 8, repMax = 12, incrementKg = 2.5,
            createdAt = 3_000, updatedAt = 3_000, serverVersion = serverVersion, deleted = false,
        )
    }

    @Test
    fun given_unknownRow_when_pulled_then_inserted() {
        applyWorkout("w1", title = "Pull", serverVersion = 10)

        val row = db.workoutQueries.workoutById("w1").executeAsOne()
        assertEquals("Pull", row.title)
        assertEquals("today_card", row.source)
        assertEquals(10L, row.server_version)
        assertEquals(7_000L, row.created_at)
    }

    @Test
    fun given_knownRow_when_pulledAgain_then_updatedInPlace_andCreatedAtKept() {
        applyWorkout("w1", title = "Pull", serverVersion = 10, createdAt = 7_000)

        applyWorkout("w1", title = "Pull day", serverVersion = 11, createdAt = 99_000)

        val row = db.workoutQueries.workoutById("w1").executeAsOne()
        assertEquals("Pull day", row.title)
        assertEquals(11L, row.server_version)
        assertEquals(7_000L, row.created_at)
        assertEquals(1L, count("workout"))
    }

    @Test
    fun given_localExerciseWithAPlan_when_pulled_then_planColumnsKept() {
        db.workoutQueries.upsertWorkoutExercise(
            workoutExercise("we1", "w1").copy(rep_min = 8, rep_max = 12, rest_seconds = 90),
        )

        sync.updatePulledWorkoutExercise(
            workoutId = "w1", exerciseId = "bench", exerciseName = "Barbell Bench Press", position = 1, notes = "wide",
            updatedAt = 5_000, serverVersion = 20, deleted = false, id = "we1",
        )
        sync.insertPulledWorkoutExercise(
            id = "we1", workoutId = "w1", exerciseId = "bench", exerciseName = "Barbell Bench Press", position = 1,
            notes = "wide", createdAt = 5_000, updatedAt = 5_000, serverVersion = 20, deleted = false,
        )

        val row = db.workoutQueries.exercisesOf("w1").executeAsOne()
        assertEquals("Barbell Bench Press", row.exercise_name)
        assertEquals("wide", row.notes)
        assertEquals(listOf(8L, 12L, 90L), listOf(row.rep_min, row.rep_max, row.rest_seconds))
    }

    @Test
    fun given_pulledSetAndRecord_when_applied_then_bothLand_andATombstoneHidesTheSet() {
        db.workoutQueries.upsertWorkout(workout("w1"))
        db.workoutQueries.upsertWorkoutExercise(workoutExercise("we1", "w1"))
        db.workoutQueries.upsertSet(set("s1", "we1", reps = 5))

        sync.updatePulledSet(
            workoutExerciseId = "we1", position = 0, kind = "working", reps = 6, weightKg = 62.5,
            durationSeconds = null, distanceM = null, completedAt = 2_000, isPr = true, updatedAt = 3_000,
            serverVersion = 30, deleted = true, id = "s1",
        )
        sync.updatePulledRecord(
            exerciseId = "bench", kind = "e1rm", value = 70.0, setId = "s1", achievedAt = 2_000, updatedAt = 3_000,
            serverVersion = 31, deleted = false, id = "r1",
        )
        sync.insertPulledRecord(
            id = "r1", exerciseId = "bench", kind = "e1rm", value = 70.0, setId = "s1", achievedAt = 2_000,
            createdAt = 3_000, updatedAt = 3_000, serverVersion = 31, deleted = false,
        )

        assertEquals(emptyList(), db.workoutQueries.setsOf("w1").executeAsList())
        assertEquals(listOf("s1|6|62.5|1"), driver.rows("SELECT id, reps, weight_kg, is_pr FROM workout_set", 4))
        assertEquals(70.0, db.trainingQueries.recordsOf("bench").executeAsOne().value_)
    }

    @Test
    fun given_localSettingUnderAnotherId_when_serverSettingForTheSameExercisePulled_then_reKeyedToTheServerId() {
        db.trainingQueries.upsertSetting(User_exercise_setting("local", "bench", 60, null, null, null, 0, 0, 0, false))

        applySetting("server", restSeconds = 150, serverVersion = 40)

        assertEquals(
            listOf("server|bench|150|40"),
            driver.rows("SELECT id, exercise_id, rest_seconds, server_version FROM user_exercise_setting", 4),
        )
    }

    @Test
    fun given_noLocalSetting_when_pulled_then_inserted_andPullingAgainUpdatesIt() {
        applySetting("server", restSeconds = 150, serverVersion = 40)

        applySetting("server", restSeconds = null, serverVersion = 41)

        val row = db.trainingQueries.settingOf("bench").executeAsOne()
        assertEquals("server", row.id)
        assertNull(row.rest_seconds)
        assertEquals(41L, row.server_version)
    }

    @Test
    fun given_outboxRows_when_pendingIdsAsked_then_eachRowOfThatTableOnce() {
        val t = db.trainingQueries
        t.insertOutbox("c1", "workout", "w1", "upsert", 1)
        t.insertOutbox("c2", "workout", "w1", "upsert", 2)
        t.insertOutbox("c3", "workout", "w2", "delete", 3)
        t.insertOutbox("c4", "workout_set", "s1", "upsert", 4)

        assertEquals(setOf("w1", "w2"), sync.pendingRowIds("workout").executeAsList().toSet())
        assertEquals(2, sync.pendingRowIds("workout").executeAsList().size)
        assertEquals(listOf("s1"), sync.pendingRowIds("workout_set").executeAsList())
    }

    @Test
    fun given_ownerAndCursor_when_saved_then_stateHasThem_andLegacyFlagCleared() {
        driver.execute(null, "UPDATE sync_state SET legacy_unowned = 1", 0)

        sync.setOwner("uid-a")
        sync.saveCursor(cursor = 10_512, lastSuccessAt = 9_000)

        val state = sync.state().executeAsOne()
        assertEquals("uid-a", state.owner_uid)
        assertFalse(state.legacy_unowned)
        assertEquals(10_512L, state.cursor)
        assertEquals(9_000L, state.last_success_at)
    }

    @Test
    fun given_dataAndAnOwner_when_wiped_then_everyWorkoutTableEmpty_stateReset_andCatalogKept() {
        TrainingRows.run { db.logSession("w1", startedAt = 1_000, sets = listOf(60.0 to 8L)) }
        db.trainingQueries.upsertRecord(Personal_record("r1", "bench", "e1rm", 80.0, null, 0, 0, 0, 0, false))
        db.trainingQueries.upsertSetting(User_exercise_setting("u1", "bench", 60, null, null, null, 0, 0, 0, false))
        db.trainingQueries.insertOutbox("c1", "workout", "w1", "upsert", 1)
        db.trainingQueries.saveActiveSession("w1", null, null, null, null)
        db.catalogQueries.saveState(version = 4, etag = null)
        sync.setOwner("uid-a")
        sync.saveCursor(cursor = 50, lastSuccessAt = 9_000)

        sync.wipe()

        TABLES.forEach { assertEquals(0L, count(it), it) }
        val state = sync.state().executeAsOne()
        assertNull(state.owner_uid)
        assertEquals(0L, state.cursor)
        assertNull(state.last_success_at)
        assertEquals(1L, count("catalog_state"))
    }

    private companion object {
        val TABLES = listOf(
            "workout",
            "workout_exercise",
            "workout_set",
            "personal_record",
            "user_exercise_setting",
            "outbox",
            "active_session",
        )
    }
}
