// Input checks for /v1/sync (docs/plans/M06-sync.md §4). Pure functions (no DB), so they are unit-tested directly.
// Two kinds of failure:
//   * the whole request is wrong (empty, too many changes, a duplicate changeId, bad query params): ApiException
//     400 `validation_failed` / 413 `payload_too_large`, nothing is applied;
//   * one change is wrong (bad shape, range, enum, id): it comes back as `rejected validation_failed` and the others
//     still apply, so one bad outbox row can never block a phone's sync forever.
// Limits match the V009 CHECKs and column types. Messages name the field, never its value (records can hold notes).
package app.yeahbuddy.server.training

import app.yeahbuddy.model.sync.PersonalRecordDto
import app.yeahbuddy.model.sync.PushRequest
import app.yeahbuddy.model.sync.SyncChange
import app.yeahbuddy.model.sync.UserExerciseSettingDto
import app.yeahbuddy.model.sync.WorkoutDto
import app.yeahbuddy.model.sync.WorkoutExerciseDto
import app.yeahbuddy.model.sync.WorkoutSetDto
import app.yeahbuddy.server.core.http.ApiException
import io.ktor.http.HttpStatusCode
import kotlinx.serialization.SerializationException
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.UUID
import kotlin.time.Instant

/** A change that can't be applied; [code] is `not_found` or `validation_failed`. */
class ChangeRejected(val code: String, override val message: String) : RuntimeException(message) {
    companion object {
        fun invalid(message: String) = ChangeRejected(SyncCodes.VALIDATION_FAILED, message)

        fun notFound(message: String) = ChangeRejected(SyncCodes.NOT_FOUND, message)
    }
}

object SyncCodes {
    const val NOT_FOUND = "not_found"
    const val VALIDATION_FAILED = "validation_failed"
}

/** A pushed record after validation: ids parsed, times as OffsetDateTime (UTC), kg rounded to the column scale. */
sealed interface CleanRecord {
    val id: UUID
    val updatedAt: OffsetDateTime
    val deleted: Boolean
}

data class CleanWorkout(
    override val id: UUID,
    val startedAt: OffsetDateTime,
    val endedAt: OffsetDateTime?,
    val source: String,
    /** Null when absent or not a UUID; the repository also nulls it when no such program exists. */
    val programId: UUID?,
    val title: String?,
    val notes: String?,
    val caloriesEst: Int?,
    override val updatedAt: OffsetDateTime,
    override val deleted: Boolean,
) : CleanRecord

data class CleanWorkoutExercise(
    override val id: UUID,
    val workoutId: UUID,
    val exerciseId: UUID,
    val position: Short,
    val notes: String?,
    override val updatedAt: OffsetDateTime,
    override val deleted: Boolean,
) : CleanRecord

data class CleanSet(
    override val id: UUID,
    val workoutExerciseId: UUID,
    val position: Short,
    val kind: String,
    val reps: Short?,
    val weightKg: BigDecimal?,
    val durationSeconds: Int?,
    val distanceM: Int?,
    val completedAt: OffsetDateTime?,
    val isPr: Boolean,
    override val updatedAt: OffsetDateTime,
    override val deleted: Boolean,
) : CleanRecord

data class CleanPersonalRecord(
    override val id: UUID,
    val exerciseId: UUID,
    val kind: String,
    val value: BigDecimal,
    val setId: UUID?,
    val achievedAt: OffsetDateTime,
    override val updatedAt: OffsetDateTime,
    override val deleted: Boolean,
) : CleanRecord

data class CleanSetting(
    override val id: UUID,
    val exerciseId: UUID,
    val restSeconds: Short?,
    val repMin: Short?,
    val repMax: Short?,
    val incrementKg: BigDecimal?,
    override val updatedAt: OffsetDateTime,
    override val deleted: Boolean,
) : CleanRecord

object SyncValidation {
    const val MAX_CHANGES = 500
    const val DEFAULT_PULL_LIMIT = 500
    const val MAX_PULL_LIMIT = 1000

    const val MAX_TITLE = 80
    const val MAX_WORKOUT_NOTES = 2000
    const val MAX_EXERCISE_NOTES = 500
    const val MAX_REPS = 1000
    const val MAX_REST_SECONDS = 1800
    const val MAX_POSITION = Short.MAX_VALUE.toInt()

    val WORKOUT_SOURCES = setOf("empty", "program", "exercise", "today_card", "companion", "repeat", "import")
    val SET_KINDS = setOf("warmup", "working", "drop", "failure")
    val PR_KINDS = setOf("max_weight", "e1rm", "max_reps_at_weight", "max_duration")

    // Largest values numeric(p, 2) holds: weight_kg (6, 2), personal_records.value (8, 2), increment_kg (4, 2).
    private val MAX_WEIGHT_KG = BigDecimal("9999.99")
    private val MAX_PR_VALUE = BigDecimal("999999.99")
    private val MAX_INCREMENT_KG = BigDecimal("99.99")
    private const val KG_SCALE = 2

    // Timestamps from 1970 up to (not including) 2100: a broken phone clock can't write year 30000.
    private val EARLIEST = Instant.parse("1970-01-01T00:00:00Z")
    private val LATEST = Instant.parse("2100-01-01T00:00:00Z")

    /** The batch as a whole: 1–[MAX_CHANGES] changes with distinct changeIds that are UUIDs. */
    fun request(request: PushRequest) {
        val changes = request.changes
        if (changes.size > MAX_CHANGES) {
            throw ApiException(
                HttpStatusCode.PayloadTooLarge,
                "payload_too_large",
                "At most $MAX_CHANGES changes per push",
            )
        }
        val problem = when {
            changes.isEmpty() -> "changes must not be empty"

            changes.any { uuidOrNull(it.changeId) == null } -> "changeId must be a UUID"

            changes.distinctBy {
                it.changeId.lowercase()
            }.size != changes.size -> "changeId must be unique within a push"

            else -> null
        }
        if (problem != null) throw ApiException.badRequest(problem)
    }

    /** `since` query parameter: required, a whole number >= 0. */
    fun since(raw: String?): Long = raw?.toLongOrNull()?.takeIf { it >= 0 }
        ?: throw ApiException.badRequest("Query parameter 'since' must be a whole number >= 0")

    /** `limit` query parameter (rows per table): 1–[MAX_PULL_LIMIT], default [DEFAULT_PULL_LIMIT]. */
    fun limit(raw: String?): Int {
        if (raw == null) return DEFAULT_PULL_LIMIT
        return raw.toIntOrNull()?.takeIf { it in 1..MAX_PULL_LIMIT }
            ?: throw ApiException.badRequest("Query parameter 'limit' must be between 1 and $MAX_PULL_LIMIT")
    }

    /** [change]'s record, decoded and checked. Throws [ChangeRejected] (`validation_failed`) if it isn't valid. */
    fun record(change: SyncChange): CleanRecord {
        val record = try {
            change.decodeRecord()
        } catch (_: SerializationException) {
            throw ChangeRejected.invalid("record does not match entity ${change.entity.wireName}")
        } catch (_: IllegalArgumentException) {
            throw ChangeRejected.invalid("record does not match entity ${change.entity.wireName}")
        }
        return when (record) {
            is WorkoutDto -> workout(record)
            is WorkoutExerciseDto -> workoutExercise(record)
            is WorkoutSetDto -> set(record)
            is PersonalRecordDto -> personalRecord(record)
            is UserExerciseSettingDto -> setting(record)
        }
    }

    private fun workout(r: WorkoutDto) = CleanWorkout(
        id = id("id", r.id),
        startedAt = time("startedAt", r.startedAt),
        endedAt = r.endedAt?.let { time("endedAt", it) }, // endedAt < startedAt is allowed: phone clocks jump
        source = oneOf("source", r.source, WORKOUT_SOURCES),
        programId = r.programId?.let(::uuidOrNull), // unknown program: kept as null, the workout is never lost
        title = text("title", r.title, MAX_TITLE),
        notes = text("notes", r.notes, MAX_WORKOUT_NOTES),
        caloriesEst = r.caloriesEst,
        updatedAt = time("updatedAt", r.updatedAt),
        deleted = r.deleted,
    )

    private fun workoutExercise(r: WorkoutExerciseDto) = CleanWorkoutExercise(
        id = id("id", r.id),
        workoutId = id("workoutId", r.workoutId),
        exerciseId = id("exerciseId", r.exerciseId),
        position = position(r.position),
        notes = text("notes", r.notes, MAX_EXERCISE_NOTES),
        updatedAt = time("updatedAt", r.updatedAt),
        deleted = r.deleted,
    )

    private fun set(r: WorkoutSetDto) = CleanSet(
        id = id("id", r.id),
        workoutExerciseId = id("workoutExerciseId", r.workoutExerciseId),
        position = position(r.position),
        kind = oneOf("kind", r.kind, SET_KINDS),
        reps = r.reps?.let { small("reps", it, MAX_REPS) },
        weightKg = r.weightKg?.let { kg("weightKg", it, MAX_WEIGHT_KG) },
        durationSeconds = r.durationSeconds?.let { notNegative("durationSeconds", it) },
        distanceM = r.distanceM?.let { notNegative("distanceM", it) },
        completedAt = r.completedAt?.let { time("completedAt", it) },
        isPr = r.isPr,
        updatedAt = time("updatedAt", r.updatedAt),
        deleted = r.deleted,
    )

    private fun personalRecord(r: PersonalRecordDto) = CleanPersonalRecord(
        id = id("id", r.id),
        exerciseId = id("exerciseId", r.exerciseId),
        kind = oneOf("kind", r.kind, PR_KINDS),
        value = kg("value", r.value, MAX_PR_VALUE),
        setId = r.setId?.let { id("setId", it) },
        achievedAt = time("achievedAt", r.achievedAt),
        updatedAt = time("updatedAt", r.updatedAt),
        deleted = r.deleted,
    )

    private fun setting(r: UserExerciseSettingDto) = CleanSetting(
        id = id("id", r.id),
        exerciseId = id("exerciseId", r.exerciseId),
        restSeconds = r.restSeconds?.let { small("restSeconds", it, MAX_REST_SECONDS) },
        repMin = r.repMin?.let { small("repMin", it, MAX_REPS) },
        repMax = r.repMax?.let { small("repMax", it, MAX_REPS) },
        incrementKg = r.incrementKg?.let { kg("incrementKg", it, MAX_INCREMENT_KG) },
        updatedAt = time("updatedAt", r.updatedAt),
        deleted = r.deleted,
    )

    private fun uuidOrNull(value: String): UUID? = runCatching { UUID.fromString(value) }.getOrNull()
        // UUID.fromString accepts short forms like "1-2-3-4-5"; only the canonical 36-character form is an id.
        ?.takeIf { value.length == UUID_LENGTH }

    private fun id(field: String, value: String): UUID =
        uuidOrNull(value) ?: throw ChangeRejected.invalid("$field must be a UUID")

    private fun time(field: String, value: Instant): OffsetDateTime {
        if (value < EARLIEST || value >= LATEST) throw ChangeRejected.invalid("$field must be between 1970 and 2100")
        return OffsetDateTime.ofInstant(
            java.time.Instant.ofEpochSecond(value.epochSeconds, value.nanosecondsOfSecond.toLong()),
            ZoneOffset.UTC,
        )
    }

    private fun oneOf(field: String, value: String, allowed: Set<String>): String {
        if (value !in allowed) throw ChangeRejected.invalid("$field must be one of ${allowed.sorted()}")
        return value
    }

    /** Postgres counts characters (code points), not UTF-16 units: an emoji is 1, not 2. */
    private fun text(field: String, value: String?, max: Int): String? {
        if (value != null && value.codePointCount(0, value.length) > max) {
            throw ChangeRejected.invalid("$field must be at most $max characters")
        }
        return value
    }

    private fun position(value: Int): Short = small("position", value, MAX_POSITION)

    private fun small(field: String, value: Int, max: Int): Short {
        if (value !in 0..max) throw ChangeRejected.invalid("$field must be between 0 and $max")
        return value.toShort()
    }

    private fun notNegative(field: String, value: Int): Int {
        if (value < 0) throw ChangeRejected.invalid("$field must be >= 0")
        return value
    }

    /** Rounded to 2 decimals (the column scale) first, so 9999.994 is stored as 9999.99 and 9999.995 is refused. */
    private fun kg(field: String, value: Double, max: BigDecimal): BigDecimal {
        if (!value.isFinite()) throw ChangeRejected.invalid("$field must be a number")
        val rounded = BigDecimal.valueOf(value).setScale(KG_SCALE, RoundingMode.HALF_UP)
        if (rounded.signum() < 0 || rounded > max) throw ChangeRejected.invalid("$field must be between 0 and $max")
        return rounded
    }

    private const val UUID_LENGTH = 36
}
