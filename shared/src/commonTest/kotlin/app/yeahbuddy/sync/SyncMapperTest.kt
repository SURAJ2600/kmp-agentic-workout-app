// Phone row ↔ sync DTO: epoch millis ↔ ISO instants, weights rounded to 2 decimals, phone-only columns kept off the
// wire, and pulled enum values the phone can't store named (field only, never the value).
package app.yeahbuddy.sync

import app.yeahbuddy.db.Personal_record
import app.yeahbuddy.db.User_exercise_setting
import app.yeahbuddy.db.Workout
import app.yeahbuddy.db.Workout_exercise
import app.yeahbuddy.db.Workout_set
import app.yeahbuddy.model.sync.PersonalRecordDto
import app.yeahbuddy.model.sync.UserExerciseSettingDto
import app.yeahbuddy.model.sync.WorkoutDto
import app.yeahbuddy.model.sync.WorkoutExerciseDto
import app.yeahbuddy.model.sync.WorkoutSetDto
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.time.Instant

class SyncMapperTest {

    @Test
    fun given_epochMillis_when_mapped_then_sameInstantAsIso_andBack() {
        val instant = SyncMapper.instant(MS)

        assertEquals(Instant.parse("2026-11-24T10:02:11.123Z"), instant)
        assertEquals(MS, SyncMapper.millis(instant))
    }

    @Test
    fun given_weights_when_rounded_then_twoDecimals() {
        assertEquals(60.0, SyncMapper.kg(60.004))
        assertEquals(62.56, SyncMapper.kg(62.555))
        assertEquals(84.33, SyncMapper.kg(84.333333))
        assertEquals(0.0, SyncMapper.kg(0.0))
    }

    @Test
    fun given_workoutRow_when_mapped_then_everyFieldOnTheWire() {
        val row = Workout("w1", MS, MS + 60_000, "exercise", "p1", "Pull", "ok", 212, 1, MS + 60_000, 7, true)

        assertEquals(
            WorkoutDto(
                id = "w1", startedAt = Instant.parse("2026-11-24T10:02:11.123Z"),
                endedAt = Instant.parse("2026-11-24T10:03:11.123Z"), source = "exercise", programId = "p1",
                title = "Pull", notes = "ok", caloriesEst = 212, updatedAt = Instant.parse("2026-11-24T10:03:11.123Z"),
                deleted = true,
            ),
            SyncMapper.toDto(row),
        )
    }

    @Test
    fun given_exerciseRowWithAPlan_when_mapped_then_planAndNameStayOnThePhone() {
        val row = Workout_exercise("e1", "w1", "x1", "Bench", 2, null, 8, 12, 90, 0, MS, 0, false)

        val dto = SyncMapper.toDto(row)

        assertEquals(WorkoutExerciseDto("e1", "w1", "x1", 2, null, SyncMapper.instant(MS), false), dto)
        assertNull(dto.exerciseName)
    }

    @Test
    fun given_setRowWithLongWeight_when_mapped_then_weightRounded_andNullsKept() {
        val row = Workout_set("s1", "e1", 0, "drop", 12, 60.004999, null, null, null, true, 0, MS, 0, false)

        val dto = SyncMapper.toDto(row)

        assertEquals(60.0, dto.weightKg)
        assertEquals(12, dto.reps)
        assertNull(dto.completedAt)
        assertEquals("drop", dto.kind)
        assertEquals(true, dto.isPr)
    }

    @Test
    fun given_recordAndSettingRows_when_mapped_then_valuesRounded() {
        val record = Personal_record("r1", "x1", "e1rm", 84.33333, "s1", MS, 0, MS, 0, false)
        val setting = User_exercise_setting("u1", "x1", 120, null, 10, 1.256, 0, MS, 0, false)

        assertEquals(84.33, SyncMapper.toDto(record).value)
        val dto = SyncMapper.toDto(setting)
        assertEquals(1.26, dto.incrementKg)
        assertEquals(120, dto.restSeconds)
        assertNull(dto.repMin)
    }

    @Test
    fun given_pulledRowsWithUnknownEnums_when_checked_then_fieldNamed() {
        val now = SyncMapper.instant(MS)
        val workout = WorkoutDto("w1", now, null, "watch", null, null, null, null, now, false)
        val set = WorkoutSetDto("s1", "e1", 0, "cluster", 1, 1.0, null, null, null, false, now, false)
        val record = PersonalRecordDto("r1", "x1", "max_volume", 1.0, null, now, now, false)

        assertEquals("workout.source", SyncMapper.unknownValueIn(workout))
        assertEquals("set.kind", SyncMapper.unknownValueIn(set))
        assertEquals("personal_record.kind", SyncMapper.unknownValueIn(record))
    }

    @Test
    fun given_pulledRowsWithKnownValues_when_checked_then_nothingNamed() {
        val now = SyncMapper.instant(MS)

        SyncMapper.WORKOUT_SOURCES.forEach {
            assertNull(SyncMapper.unknownValueIn(WorkoutDto("w1", now, null, it, null, null, null, null, now, false)))
        }
        assertNull(
            SyncMapper.unknownValueIn(UserExerciseSettingDto("u1", "x1", null, null, null, null, now, false)),
        )
        assertNull(SyncMapper.unknownValueIn(WorkoutExerciseDto("e1", "w1", "x1", 0, null, now, false)))
    }

    private companion object {
        const val MS = 1_795_514_531_123L // 2026-11-24T10:02:11.123Z
    }
}
