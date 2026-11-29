// The user's own synced workouts for the coach (get_history, and the 7-day summary in the prompt). Only rows of
// [uid] (from the token, never from the model), not deleted, started in the last [days] days. Dates are the user's
// local dates ("Mon 23 Nov"); weights are in the user's unit. The result is compact JSON of at most 1,500
// characters: the OLDEST sessions are dropped first. Workout titles are user text, so they are cleaned.
package app.yeahbuddy.server.companion.tools

import app.yeahbuddy.server.catalog.Exercises
import app.yeahbuddy.server.companion.context.PromptText
import app.yeahbuddy.server.core.db.readCommitted
import app.yeahbuddy.server.training.WorkoutExercises
import app.yeahbuddy.server.training.WorkoutSets
import app.yeahbuddy.server.training.Workouts
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import org.jetbrains.exposed.v1.core.JoinType
import org.jetbrains.exposed.v1.core.SortOrder
import org.jetbrains.exposed.v1.core.and
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.core.greaterEq
import org.jetbrains.exposed.v1.core.inList
import org.jetbrains.exposed.v1.jdbc.Database
import org.jetbrains.exposed.v1.jdbc.selectAll
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.Clock
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.UUID

class HistoryReader(private val db: Database, private val clock: Clock = Clock.systemUTC()) {

    suspend fun read(uid: String, request: HistoryRequest, zone: ZoneId, units: String): HistoryResult {
        val since = OffsetDateTime.now(clock).withOffsetSameInstant(ZoneOffset.UTC).minusDays(request.days.toLong())
        val sessions = db.readCommitted {
            val workouts = Workouts.selectAll()
                .where {
                    (Workouts.userId eq uid) and (Workouts.deleted eq false) and
                        (Workouts.startedAt greaterEq since)
                }
                .orderBy(Workouts.startedAt to SortOrder.DESC)
                .limit(MAX_WORKOUTS)
                .map { Triple(it[Workouts.id], it[Workouts.startedAt], it[Workouts.title]) }
            val exercises = exercisesOf(uid, workouts.map { it.first }, request.exerciseId)
            workouts.mapNotNull { (id, startedAt, title) ->
                val rows = exercises[id].orEmpty()
                if (request.exerciseId != null && rows.isEmpty()) return@mapNotNull null
                Session(
                    date = startedAt.atZoneSameInstant(zone).format(DATE),
                    title = title?.let { PromptText.clean(it, TITLE_CHARS) },
                    exercises = rows.map { it.inUnit(units) },
                )
            }
        }
        return HistoryResult(units, sessions).fitted()
    }

    /** Workout id -> its exercises (names from the catalog) with their sets, in order. */
    private fun exercisesOf(
        uid: String,
        workoutIds: List<UUID>,
        onlyExercise: UUID?,
    ): Map<UUID, List<SessionExercise>> {
        if (workoutIds.isEmpty()) return emptyMap()
        val rows = WorkoutExercises.join(Exercises, JoinType.INNER, WorkoutExercises.exerciseId, Exercises.id)
            .selectAll()
            .where {
                var op = (WorkoutExercises.userId eq uid) and (WorkoutExercises.deleted eq false) and
                    (WorkoutExercises.workoutId inList workoutIds)
                onlyExercise?.let { op = op and (WorkoutExercises.exerciseId eq it) }
                op
            }
            .orderBy(WorkoutExercises.position to SortOrder.ASC)
            .map { Triple(it[WorkoutExercises.id], it[WorkoutExercises.workoutId], it[Exercises.name]) }
        val sets = if (rows.isEmpty()) {
            emptyMap()
        } else {
            WorkoutSets.selectAll()
                .where {
                    (WorkoutSets.userId eq uid) and (WorkoutSets.deleted eq false) and
                        (WorkoutSets.workoutExerciseId inList rows.map { it.first })
                }
                .orderBy(WorkoutSets.position to SortOrder.ASC)
                .toList()
                .groupBy({ it[WorkoutSets.workoutExerciseId] }) {
                    it[WorkoutSets.weightKg] to
                        it[WorkoutSets.reps]?.toInt()
                }
        }
        return rows.groupBy({ it.second }) { (id, _, name) -> SessionExercise(name, sets[id].orEmpty()) }
    }

    private data class SessionExercise(val name: String, val setsKg: List<Pair<BigDecimal?, Int?>>) {
        fun inUnit(units: String) = HistoryExercise(
            name = name,
            sets = setsKg.map { (kg, reps) -> HistorySet(kg?.let { weight(it, units) }, reps) },
        )
    }

    companion object {
        const val MAX_CHARS = 1_500
        private const val MAX_WORKOUTS = 40
        private const val TITLE_CHARS = 60
        private val LB_PER_KG = BigDecimal("2.20462")
        private val DATE = DateTimeFormatter.ofPattern("EEE d MMM", Locale.ENGLISH)
        private val json = Json { explicitNulls = false }

        private fun weight(kg: BigDecimal, units: String): Double = (
            if (units ==
                "lb"
            ) {
                kg * LB_PER_KG
            } else {
                kg
            }
            ).setScale(1, RoundingMode.HALF_UP).stripTrailingZeros().toDouble()

        fun encode(result: HistoryResult): String = json.encodeToString(HistoryResult.serializer(), result)
    }
}

/** Validated get_history arguments. */
data class HistoryRequest(val days: Int = DEFAULT_DAYS, val exerciseId: UUID? = null) {
    companion object {
        const val DEFAULT_DAYS = 7
        const val MAX_DAYS = 28
    }
}

@Serializable
data class HistoryResult(val unit: String, val sessions: List<Session>) {
    /** Drops the oldest sessions (then the oldest's last exercises) until the JSON fits [HistoryReader.MAX_CHARS]. */
    fun fitted(): HistoryResult {
        var result = this
        while (HistoryReader.encode(result).length > HistoryReader.MAX_CHARS && result.sessions.isNotEmpty()) {
            val last = result.sessions.last()
            result = if (result.sessions.size > 1 || last.exercises.isEmpty()) {
                result.copy(sessions = result.sessions.dropLast(1))
            } else {
                result.copy(sessions = listOf(last.copy(exercises = last.exercises.dropLast(1))))
            }
        }
        return result
    }
}

@Serializable
data class Session(val date: String, val title: String? = null, val exercises: List<HistoryExercise>)

@Serializable
data class HistoryExercise(val name: String, val sets: List<HistorySet>)

@Serializable
data class HistorySet(val weight: Double?, val reps: Int?)
