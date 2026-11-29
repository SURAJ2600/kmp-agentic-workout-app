// Exposed DSL mapping of the training and sync schemas (V009__training_sync.sql). Flyway owns the schema; these
// objects only describe it for queries. server_version and synced_at are written by the BEFORE trigger
// (sync.stamp_server_version), never by Kotlin, so a client can't choose its own version.
package app.yeahbuddy.server.training

import org.jetbrains.exposed.v1.core.Column
import org.jetbrains.exposed.v1.core.Table
import org.jetbrains.exposed.v1.core.java.javaUUID
import org.jetbrains.exposed.v1.javatime.timestampWithTimeZone
import java.time.OffsetDateTime
import java.util.UUID

/** The columns all five synced tables share. */
abstract class SyncedTable(name: String) : Table(name) {
    val id: Column<UUID> = javaUUID("id") // UUIDv7 made on the phone
    val userId: Column<String> = text("user_id")
    val updatedAt: Column<OffsetDateTime> = timestampWithTimeZone("updated_at") // phone clock, informational
    val serverVersion: Column<Long> = long("server_version") // set by the trigger
    val deleted: Column<Boolean> = bool("deleted") // tombstone

    override val primaryKey = PrimaryKey(id)
}

object Workouts : SyncedTable("training.workouts") {
    val startedAt = timestampWithTimeZone("started_at")
    val endedAt = timestampWithTimeZone("ended_at").nullable()
    val sourceKind = text("source") // empty | program | exercise | today_card | companion | repeat | import
    val programId = javaUUID("program_id").nullable()
    val title = text("title").nullable()
    val notes = text("notes").nullable()
    val caloriesEst = integer("calories_est").nullable()
}

object WorkoutExercises : SyncedTable("training.workout_exercises") {
    val workoutId = javaUUID("workout_id")
    val exerciseId = javaUUID("exercise_id")
    val position = short("position")
    val notes = text("notes").nullable()
}

object WorkoutSets : SyncedTable("training.sets") {
    val workoutExerciseId = javaUUID("workout_exercise_id")
    val position = short("position")
    val kind = text("kind") // warmup | working | drop | failure
    val reps = short("reps").nullable()
    val weightKg = decimal("weight_kg", WEIGHT_PRECISION, SCALE).nullable()
    val durationSeconds = integer("duration_seconds").nullable()
    val distanceM = integer("distance_m").nullable()
    val completedAt = timestampWithTimeZone("completed_at").nullable()
    val isPr = bool("is_pr")
}

object PersonalRecords : SyncedTable("training.personal_records") {
    val exerciseId = javaUUID("exercise_id")
    val kind = text("kind") // max_weight | e1rm | max_reps_at_weight | max_duration
    val value = decimal("value", PR_VALUE_PRECISION, SCALE)
    val setId = javaUUID("set_id").nullable()
    val achievedAt = timestampWithTimeZone("achieved_at")
}

object UserExerciseSettings : SyncedTable("training.user_exercise_settings") {
    val exerciseId = javaUUID("exercise_id") // UNIQUE (user_id, exercise_id)
    val restSeconds = short("rest_seconds").nullable()
    val repMin = short("rep_min").nullable()
    val repMax = short("rep_max").nullable()
    val incrementKg = decimal("increment_kg", INCREMENT_PRECISION, SCALE).nullable()
}

/** Changes already applied, so a retried push is skipped. */
object AppliedChanges : Table("sync.applied_changes") {
    val userId = text("user_id")
    val changeId = javaUUID("change_id")

    override val primaryKey = PrimaryKey(userId, changeId)
}

/** One row (id = 1): a pull with 0 < since < minValidVersion must start over. */
object PurgeState : Table("sync.purge_state") {
    val id = short("id")
    val minValidVersion = long("min_valid_version")

    override val primaryKey = PrimaryKey(id)
}

// numeric(p, 2) columns: weight_kg (6, 2), personal_records.value (8, 2), increment_kg (4, 2).
private const val SCALE = 2
private const val WEIGHT_PRECISION = 6
private const val PR_VALUE_PRECISION = 8
private const val INCREMENT_PRECISION = 4
