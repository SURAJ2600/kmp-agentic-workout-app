// Bodies of POST /v1/sync/push and GET /v1/sync/pull (OpenAPI `PushRequest`, `PushResult`, `PullResult` and the
// five row schemas), shared by the server and the apps so both speak one JSON shape. Contract deltas from
// docs/plans/M06-sync.md §4 (the YAML is not edited): `source` also allows `exercise`, pulled workout exercises carry
// a read-only `exerciseName`, and pull `limit` counts per table.
//
// Every nullable row field is required (no default), so a null is always written out as `"title": null` and both
// sides see the full row. Only the server-owned fields (`serverVersion`, `exerciseName`) default to null: a push
// leaves them out, a pull fills them. Enum-like fields are plain Strings, like the catalog DTOs, so a value a newer
// server adds still decodes in an older app.
package app.yeahbuddy.model.sync

import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlin.time.Instant

@Serializable
data class PushRequest(
    /** 1–500 changes, parent-first (see [SyncEntity.level]). */
    val changes: List<SyncChange>,
)

/** One outbox row on the wire: the whole current row of [entity], not a diff. */
@Serializable
data class SyncChange(
    /** UUIDv7 from the outbox; the server applies each one at most once. */
    val changeId: String,
    val entity: SyncEntity,
    /** The row; its shape depends on [entity]. Kept as JSON so one bad row can be rejected on its own. */
    val record: JsonObject,
) {
    /** [record] as the DTO [entity] names. Throws a SerializationException if the shape doesn't match. */
    fun decodeRecord(json: Json = syncJson): SyncRecord = when (entity) {
        SyncEntity.WORKOUT -> json.decodeFromJsonElement(WorkoutDto.serializer(), record)
        SyncEntity.WORKOUT_EXERCISE -> json.decodeFromJsonElement(WorkoutExerciseDto.serializer(), record)
        SyncEntity.SET -> json.decodeFromJsonElement(WorkoutSetDto.serializer(), record)
        SyncEntity.PERSONAL_RECORD -> json.decodeFromJsonElement(PersonalRecordDto.serializer(), record)
        SyncEntity.USER_EXERCISE_SETTING -> json.decodeFromJsonElement(UserExerciseSettingDto.serializer(), record)
    }

    companion object {
        /** A change carrying [record], with the entity taken from the record's type. */
        fun of(changeId: String, record: SyncRecord, json: Json = syncJson): SyncChange {
            val element = when (record) {
                is WorkoutDto -> json.encodeToJsonElement(WorkoutDto.serializer(), record)
                is WorkoutExerciseDto -> json.encodeToJsonElement(WorkoutExerciseDto.serializer(), record)
                is WorkoutSetDto -> json.encodeToJsonElement(WorkoutSetDto.serializer(), record)
                is PersonalRecordDto -> json.encodeToJsonElement(PersonalRecordDto.serializer(), record)
                is UserExerciseSettingDto -> json.encodeToJsonElement(UserExerciseSettingDto.serializer(), record)
            }
            return SyncChange(changeId, record.entity, element.jsonObject)
        }
    }
}

/** The fields every synced row has (OpenAPI `SyncedRow`). */
sealed interface SyncRecord {
    /** UUIDv7 made on the phone. */
    val id: String

    /** Phone clock at the last edit; informational only (order comes from [serverVersion]). */
    val updatedAt: Instant

    /** Tombstone: other devices learn about a delete from it. */
    val deleted: Boolean

    /** Set by the server on pull; null in a push. */
    val serverVersion: Long?

    /** Which table this row belongs to. */
    val entity: SyncEntity
}

@Serializable
data class WorkoutDto(
    override val id: String,
    val startedAt: Instant,
    /** Null while the workout is in progress. */
    val endedAt: Instant?,
    /** empty | program | exercise | today_card | companion | repeat | import */
    val source: String,
    val programId: String?,
    /** ≤ 80 characters. */
    val title: String?,
    /** ≤ 2000 characters. */
    val notes: String?,
    val caloriesEst: Int?,
    override val updatedAt: Instant,
    override val deleted: Boolean,
    override val serverVersion: Long? = null,
) : SyncRecord {
    override val entity: SyncEntity get() = SyncEntity.WORKOUT
}

@Serializable
data class WorkoutExerciseDto(
    override val id: String,
    val workoutId: String,
    val exerciseId: String,
    /** 0–32767. */
    val position: Int,
    /** ≤ 500 characters. */
    val notes: String?,
    override val updatedAt: Instant,
    override val deleted: Boolean,
    override val serverVersion: Long? = null,
    /** Read-only, pull only: the catalog name, so a phone missing the exercise can still show it. Ignored on push. */
    val exerciseName: String? = null,
) : SyncRecord {
    override val entity: SyncEntity get() = SyncEntity.WORKOUT_EXERCISE
}

@Serializable
data class WorkoutSetDto(
    override val id: String,
    val workoutExerciseId: String,
    val position: Int,
    /** warmup | working | drop | failure */
    val kind: String,
    /** 0–1000. */
    val reps: Int?,
    /** 0–9999.99, always kg. */
    val weightKg: Double?,
    val durationSeconds: Int?,
    val distanceM: Int?,
    /** Null = planned, not done yet. */
    val completedAt: Instant?,
    val isPr: Boolean,
    override val updatedAt: Instant,
    override val deleted: Boolean,
    override val serverVersion: Long? = null,
) : SyncRecord {
    override val entity: SyncEntity get() = SyncEntity.SET
}

@Serializable
data class PersonalRecordDto(
    override val id: String,
    val exerciseId: String,
    /** max_weight | e1rm | max_reps_at_weight | max_duration */
    val kind: String,
    /** kg, kg, reps or seconds (by [kind]). */
    val value: Double,
    val setId: String?,
    val achievedAt: Instant,
    override val updatedAt: Instant,
    override val deleted: Boolean,
    override val serverVersion: Long? = null,
) : SyncRecord {
    override val entity: SyncEntity get() = SyncEntity.PERSONAL_RECORD
}

@Serializable
data class UserExerciseSettingDto(
    override val id: String,
    val exerciseId: String,
    /** 0–1800; null = use the default rule (same for the other nullable fields). */
    val restSeconds: Int?,
    val repMin: Int?,
    val repMax: Int?,
    val incrementKg: Double?,
    override val updatedAt: Instant,
    override val deleted: Boolean,
    override val serverVersion: Long? = null,
) : SyncRecord {
    override val entity: SyncEntity get() = SyncEntity.USER_EXERCISE_SETTING
}

/** Every pushed changeId appears in exactly one list; the phone drops all three kinds from its outbox. */
@Serializable
data class PushResult(
    val applied: List<String>,
    /** Already applied by an earlier push (a retry). */
    val skipped: List<String>,
    val rejected: List<RejectedChange>,
)

@Serializable
data class RejectedChange(
    val changeId: String,
    /** not_found (row or parent belongs to someone else, or no parent) | validation_failed */
    val code: String,
    val message: String? = null,
)

@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class PullResult(
    /** Pass as `since` on the next pull. */
    val cursor: Long,
    /** More rows wait: pull again with [cursor]. */
    val hasMore: Boolean,
    /**
     * The phone's cursor is too old or unknown: arrays are empty, start over from since=0. Always written (even
     * false); optional in the YAML, so a body without it still decodes.
     */
    @EncodeDefault val fullResyncRequired: Boolean = false,
    val workouts: List<WorkoutDto>,
    val workoutExercises: List<WorkoutExerciseDto>,
    val sets: List<WorkoutSetDto>,
    val personalRecords: List<PersonalRecordDto>,
    val userExerciseSettings: List<UserExerciseSettingDto>,
)

// What ApiClient uses too: tolerate fields a newer server adds.
private val syncJson = Json { ignoreUnknownKeys = true }
