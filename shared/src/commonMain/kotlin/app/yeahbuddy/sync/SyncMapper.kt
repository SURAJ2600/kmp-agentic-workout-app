// Converts between the phone's rows (times in UTC epoch millis, numbers as Long) and the sync DTOs (ISO instants,
// Int). Weights go out with 2 decimals, like the server's numeric(…, 2) columns. A pulled row whose enum value this
// app doesn't know (a newer server's `source`, say) can't be stored (SQLite CHECK), so [unknownValueIn] names the
// field and the row is skipped; the value itself is never logged.
package app.yeahbuddy.sync

import app.yeahbuddy.db.Personal_record
import app.yeahbuddy.db.User_exercise_setting
import app.yeahbuddy.db.Workout
import app.yeahbuddy.db.Workout_exercise
import app.yeahbuddy.db.Workout_set
import app.yeahbuddy.model.sync.PersonalRecordDto
import app.yeahbuddy.model.sync.SyncRecord
import app.yeahbuddy.model.sync.UserExerciseSettingDto
import app.yeahbuddy.model.sync.WorkoutDto
import app.yeahbuddy.model.sync.WorkoutExerciseDto
import app.yeahbuddy.model.sync.WorkoutSetDto
import app.yeahbuddy.rules.PrKind
import app.yeahbuddy.rules.SetKind
import kotlin.math.round
import kotlin.time.Instant

internal object SyncMapper {

    /** The values the phone's CHECK constraints allow (Workout.sq, Training.sq). */
    val WORKOUT_SOURCES = setOf("empty", "program", "exercise", "today_card", "companion", "repeat", "import")
    val SET_KINDS = SetKind.entries.map { it.db }.toSet()
    val RECORD_KINDS = PrKind.entries.map { it.db }.toSet()

    fun instant(ms: Long): Instant = Instant.fromEpochMilliseconds(ms)

    fun millis(instant: Instant): Long = instant.toEpochMilliseconds()

    /** Rounded to 2 decimals (60.004 → 60.0, 62.555 → 62.56). */
    fun kg(value: Double): Double = round(value * HUNDRED) / HUNDRED

    /** "entity.field" of a value the phone can't store, or null when every enum value is known. */
    fun unknownValueIn(record: SyncRecord): String? = when (record) {
        is WorkoutDto -> "workout.source".takeUnless { record.source in WORKOUT_SOURCES }
        is WorkoutSetDto -> "set.kind".takeUnless { record.kind in SET_KINDS }
        is PersonalRecordDto -> "personal_record.kind".takeUnless { record.kind in RECORD_KINDS }
        is WorkoutExerciseDto, is UserExerciseSettingDto -> null
    }

    fun toDto(row: Workout) = WorkoutDto(
        id = row.id,
        startedAt = instant(row.started_at),
        endedAt = row.ended_at?.let(::instant),
        source = row.source,
        programId = row.program_id,
        title = row.title,
        notes = row.notes,
        caloriesEst = row.calories_est?.toInt(),
        updatedAt = instant(row.updated_at),
        deleted = row.deleted,
    )

    /** The phone-only plan columns (rep_min, rep_max, rest_seconds) and the copied name stay on the phone. */
    fun toDto(row: Workout_exercise) = WorkoutExerciseDto(
        id = row.id,
        workoutId = row.workout_id,
        exerciseId = row.exercise_id,
        position = row.position.toInt(),
        notes = row.notes,
        updatedAt = instant(row.updated_at),
        deleted = row.deleted,
    )

    fun toDto(row: Workout_set) = WorkoutSetDto(
        id = row.id,
        workoutExerciseId = row.workout_exercise_id,
        position = row.position.toInt(),
        kind = row.kind,
        reps = row.reps?.toInt(),
        weightKg = row.weight_kg?.let(::kg),
        durationSeconds = row.duration_seconds?.toInt(),
        distanceM = row.distance_m?.toInt(),
        completedAt = row.completed_at?.let(::instant),
        isPr = row.is_pr,
        updatedAt = instant(row.updated_at),
        deleted = row.deleted,
    )

    fun toDto(row: Personal_record) = PersonalRecordDto(
        id = row.id,
        exerciseId = row.exercise_id,
        kind = row.kind,
        value = kg(row.value_),
        setId = row.set_id,
        achievedAt = instant(row.achieved_at),
        updatedAt = instant(row.updated_at),
        deleted = row.deleted,
    )

    fun toDto(row: User_exercise_setting) = UserExerciseSettingDto(
        id = row.id,
        exerciseId = row.exercise_id,
        restSeconds = row.rest_seconds?.toInt(),
        repMin = row.rep_min?.toInt(),
        repMax = row.rep_max?.toInt(),
        incrementKg = row.increment_kg?.let(::kg),
        updatedAt = instant(row.updated_at),
        deleted = row.deleted,
    )

    private const val HUNDRED = 100.0
}
