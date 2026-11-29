// The /v1/sync input checks on their own (no HTTP, no DB): a bad batch is a 400/413, a bad record is a per-change
// `validation_failed` rejection, and limits match the V009 CHECKs.
package app.yeahbuddy.server.training

import app.yeahbuddy.model.sync.PersonalRecordDto
import app.yeahbuddy.model.sync.PushRequest
import app.yeahbuddy.model.sync.SyncChange
import app.yeahbuddy.model.sync.SyncEntity
import app.yeahbuddy.model.sync.UserExerciseSettingDto
import app.yeahbuddy.model.sync.WorkoutDto
import app.yeahbuddy.model.sync.WorkoutExerciseDto
import app.yeahbuddy.model.sync.WorkoutSetDto
import app.yeahbuddy.server.core.http.ApiException
import io.ktor.http.HttpStatusCode
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.math.BigDecimal
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.time.Instant

class SyncValidationTest {

    private val now = Instant.parse("2026-11-24T10:00:00Z")
    private fun uuid() = UUID.randomUUID().toString()

    private val workout = WorkoutDto(
        id = uuid(), startedAt = now, endedAt = null, source = "exercise", programId = null, title = "Push",
        notes = null, caloriesEst = 200, updatedAt = now, deleted = false,
    )
    private val exercise = WorkoutExerciseDto(
        id = uuid(),
        workoutId = workout.id,
        exerciseId = uuid(),
        position = 0,
        notes = null,
        updatedAt = now,
        deleted = false,
    )
    private val set = WorkoutSetDto(
        id = uuid(), workoutExerciseId = exercise.id, position = 0, kind = "working", reps = 12, weightKg = 60.0,
        durationSeconds = null, distanceM = null, completedAt = now, isPr = false, updatedAt = now, deleted = false,
    )
    private val record = PersonalRecordDto(
        id = uuid(),
        exerciseId = uuid(),
        kind = "e1rm",
        value = 84.0,
        setId = set.id,
        achievedAt = now,
        updatedAt = now,
        deleted = false,
    )
    private val setting = UserExerciseSettingDto(
        id = uuid(),
        exerciseId = uuid(),
        restSeconds = 120,
        repMin = 8,
        repMax = 12,
        incrementKg = 2.5,
        updatedAt = now,
        deleted = false,
    )

    private fun change(record: app.yeahbuddy.model.sync.SyncRecord) = SyncChange.of(uuid(), record)

    private fun assertRejected(record: app.yeahbuddy.model.sync.SyncRecord): ChangeRejected {
        val error = assertFailsWith<ChangeRejected> { SyncValidation.record(change(record)) }
        assertEquals("validation_failed", error.code)
        return error
    }

    private fun assertBadRequest(status: HttpStatusCode = HttpStatusCode.BadRequest, block: () -> Unit) {
        val error = assertFailsWith<ApiException> { block() }
        assertEquals(status, error.status)
        assertEquals(if (status == HttpStatusCode.BadRequest) "validation_failed" else "payload_too_large", error.code)
    }

    // ---- The batch ----

    @Test
    fun given_batchSizes_when_validated_then_emptyIs400_500Ok_501Is413() {
        assertBadRequest { SyncValidation.request(PushRequest(emptyList())) }
        SyncValidation.request(PushRequest(List(500) { change(workout) }))
        assertBadRequest(HttpStatusCode.PayloadTooLarge) {
            SyncValidation.request(PushRequest(List(501) { change(workout) }))
        }
    }

    @Test
    fun given_duplicateOrMalformedChangeId_when_validated_then_400() {
        val one = change(workout)
        assertBadRequest {
            SyncValidation.request(PushRequest(listOf(one, one.copy(changeId = one.changeId.uppercase()))))
        }
        assertBadRequest { SyncValidation.request(PushRequest(listOf(one.copy(changeId = "not-a-uuid")))) }
        assertBadRequest { SyncValidation.request(PushRequest(listOf(one.copy(changeId = "1-2-3-4-5")))) }
    }

    @Test
    fun given_pullParams_when_parsed_then_rangesEnforced() {
        assertEquals(0, SyncValidation.since("0"))
        assertEquals(42, SyncValidation.since("42"))
        listOf(null, "-1", "x", "1.5").forEach { assertBadRequest { SyncValidation.since(it) } }
        assertEquals(500, SyncValidation.limit(null))
        assertEquals(1, SyncValidation.limit("1"))
        assertEquals(1000, SyncValidation.limit("1000"))
        listOf("0", "1001", "x").forEach { assertBadRequest { SyncValidation.limit(it) } }
    }

    // ---- Records ----

    @Test
    fun given_validRecords_when_validated_then_cleanValues() {
        val w = assertIs<CleanWorkout>(SyncValidation.record(change(workout)))
        assertEquals(UUID.fromString(workout.id), w.id)
        assertEquals("2026-11-24T10:00Z", w.startedAt.toString())
        val s = assertIs<CleanSet>(SyncValidation.record(change(set.copy(weightKg = 9999.994))))
        assertEquals(BigDecimal("9999.99"), s.weightKg)
        assertIs<CleanWorkoutExercise>(SyncValidation.record(change(exercise)))
        assertIs<CleanPersonalRecord>(SyncValidation.record(change(record)))
        assertIs<CleanSetting>(SyncValidation.record(change(setting)))
    }

    @Test
    fun given_unknownOrMalformedProgramId_when_validated_then_keptAsNull() {
        val w = assertIs<CleanWorkout>(SyncValidation.record(change(workout.copy(programId = "nope"))))
        assertNull(w.programId)
    }

    @Test
    fun given_endedBeforeStarted_when_validated_then_allowed_phoneClocksJump() {
        SyncValidation.record(change(workout.copy(endedAt = Instant.parse("2026-11-24T09:00:00Z"))))
    }

    @Test
    fun given_workoutOutOfRange_when_validated_then_rejected() {
        assertRejected(workout.copy(id = "w1"))
        assertRejected(workout.copy(source = "magic"))
        assertRejected(workout.copy(title = "x".repeat(81)))
        assertRejected(workout.copy(notes = "x".repeat(2001)))
        assertRejected(workout.copy(startedAt = Instant.parse("1969-12-31T23:59:59Z")))
        assertRejected(workout.copy(updatedAt = Instant.parse("2100-01-01T00:00:00Z")))
        // Limits are in characters like Postgres' char_length: 80 emoji fit even though they are 160 UTF-16 units.
        SyncValidation.record(change(workout.copy(title = "💪".repeat(80), notes = "x".repeat(2000))))
    }

    @Test
    fun given_exerciseOutOfRange_when_validated_then_rejected() {
        assertRejected(exercise.copy(workoutId = "w"))
        assertRejected(exercise.copy(exerciseId = "x"))
        assertRejected(exercise.copy(position = -1))
        assertRejected(exercise.copy(position = 32768))
        assertRejected(exercise.copy(notes = "x".repeat(501)))
        SyncValidation.record(change(exercise.copy(position = 32767, notes = "x".repeat(500))))
    }

    @Test
    fun given_setOutOfRange_when_validated_then_rejected() {
        assertRejected(set.copy(kind = "super"))
        assertRejected(set.copy(reps = -1))
        assertRejected(set.copy(reps = 1001))
        assertRejected(set.copy(weightKg = -0.01))
        assertRejected(set.copy(weightKg = 9999.995))
        // Ktor's JSON reader accepts NaN, so it can reach the record; it must not reach numeric(6, 2).
        val nan = change(set).let {
            it.copy(record = JsonObject(it.record + ("weightKg" to JsonPrimitive(Double.NaN))))
        }
        assertEquals("validation_failed", assertFailsWith<ChangeRejected> { SyncValidation.record(nan) }.code)
        assertRejected(set.copy(durationSeconds = -1))
        assertRejected(set.copy(distanceM = -1))
        assertRejected(set.copy(completedAt = Instant.parse("2100-01-01T00:00:00Z")))
        SyncValidation.record(change(set.copy(reps = 0, weightKg = 0.0, durationSeconds = 0, distanceM = 0)))
        SyncValidation.record(change(set.copy(reps = 1000, weightKg = 9999.99)))
    }

    @Test
    fun given_personalRecordOutOfRange_when_validated_then_rejected() {
        assertRejected(record.copy(kind = "fastest"))
        assertRejected(record.copy(value = -1.0))
        assertRejected(record.copy(value = 1_000_000.0))
        assertRejected(record.copy(setId = "s"))
        assertNull(assertIs<CleanPersonalRecord>(SyncValidation.record(change(record.copy(setId = null)))).setId)
    }

    @Test
    fun given_settingOutOfRange_when_validated_then_rejected() {
        assertRejected(setting.copy(restSeconds = -1))
        assertRejected(setting.copy(restSeconds = 1801))
        assertRejected(setting.copy(repMin = -1))
        assertRejected(setting.copy(repMax = 1001))
        assertRejected(setting.copy(incrementKg = 100.0))
        SyncValidation.record(change(setting.copy(restSeconds = 1800, repMin = 0, repMax = 1000, incrementKg = 99.99)))
        SyncValidation.record(
            change(setting.copy(restSeconds = null, repMin = null, repMax = null, incrementKg = null)),
        )
    }

    @Test
    fun given_recordNotMatchingEntity_when_validated_then_rejected_messageWithoutContents() {
        val missingFields = SyncChange(uuid(), SyncEntity.SET, JsonObject(mapOf("id" to JsonPrimitive(uuid()))))
        val error = assertFailsWith<ChangeRejected> { SyncValidation.record(missingFields) }
        assertEquals("validation_failed", error.code)
        assertEquals("record does not match entity set", error.message)

        val workoutAsSet = SyncChange.of(uuid(), workout).copy(entity = SyncEntity.SET)
        assertFailsWith<ChangeRejected> { SyncValidation.record(workoutAsSet) }
    }

    @Test
    fun given_badTitle_when_rejected_then_messageNamesFieldNotValue() {
        val secret = "my knee hurts " + "x".repeat(80)
        val error = assertRejected(workout.copy(title = secret))
        assertEquals("title must be at most 80 characters", error.message)
    }
}
