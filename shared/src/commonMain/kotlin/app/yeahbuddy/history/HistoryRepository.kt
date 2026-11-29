// M07 reads for the Today dashboard and history (History.sq): live, read-only views of the finished workouts on the
// phone, mapped to the plain inputs the pure rules take (rules/TrainingStats, MuscleBalance, TodaySuggestion).
// Every Flow re-reads when its tables change — a workout finishing here, a sync pull inserting or tombstoning rows,
// a delete — because SQLDelight notifies every query on a table that a write touched.
package app.yeahbuddy.history

import app.cash.sqldelight.coroutines.asFlow
import app.cash.sqldelight.coroutines.mapToList
import app.yeahbuddy.catalog.decodeMuscles
import app.yeahbuddy.db.YeahBuddyDatabase
import app.yeahbuddy.rules.FinishedWorkout
import app.yeahbuddy.rules.SetKind
import app.yeahbuddy.rules.StatSet
import app.yeahbuddy.workout.SummarySnapshot
import app.yeahbuddy.workout.WorkoutRepository
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.withContext

class HistoryRepository(
    private val db: YeahBuddyDatabase,
    private val workouts: WorkoutRepository,
    private val io: CoroutineDispatcher = Dispatchers.IO,
) {
    private val history = db.historyQueries

    /** Finished workouts that started at or after [fromMs] (a local midnight), oldest first, with their sets. */
    fun observeWindow(fromMs: Long): Flow<List<FinishedWorkout>> =
        history.finishedSetsSince(fromMs, ::HistoryRow).asFlow().conflate()
            .map { query -> withContext(io) { HistoryRows.group(query.executeAsList()) } }
            .distinctUntilChanged()

    /** When every finished workout started, oldest first (the streak looks back past the 7-day window). */
    fun observeStartTimes(): Flow<List<Long>> =
        history.finishedStartTimes().asFlow().mapToList(io).distinctUntilChanged()

    /** The newest [limit] finished workouts, newest first: the history list (the store grows [limit] as you scroll). */
    fun observeHistory(limit: Int): Flow<List<FinishedWorkout>> =
        history.historyPage(limit.toLong(), ::HistoryRow).asFlow().conflate()
            .map { query -> withContext(io) { HistoryRows.group(query.executeAsList()) } }
            .distinctUntilChanged()

    /**
     * One finished workout as the summary screen shows it (exercises, sets with their PR flags, the PR baseline),
     * live: null once it is deleted here or by a sync pull, or if it never existed / isn't finished. Each query
     * emits once on start; only the workout's first one is kept, so opening it reads the summary once.
     */
    internal fun detail(workoutId: String): Flow<HistoryDetailSnapshot?> = merge(
        db.workoutQueries.workoutById(workoutId).asFlow(),
        db.workoutQueries.exercisesOf(workoutId).asFlow().drop(1),
        db.workoutQueries.setsOf(workoutId).asFlow().drop(1),
    ).conflate().map {
        workouts.summary(workoutId)?.let { HistoryDetailSnapshot(it, programSplit(it.workout.program_id)) }
    }.distinctUntilChanged()

    /** Program [programId]'s split, as History.sq's rows join it (a hidden program still counts); null = not here. */
    private suspend fun programSplit(programId: String?): String? = programId?.let { id ->
        withContext(io) { db.catalogQueries.programById(id).executeAsOneOrNull()?.split }
    }
}

/** A finished workout as the summary reads it, plus its program's split (the history row's split comes first). */
internal data class HistoryDetailSnapshot(val summary: SummarySnapshot, val programSplit: String?)

/** One row of History.sq's flat queries (a set, or a finished workout with no completed set when [setId] is null). */
internal data class HistoryRow(
    val workoutId: String,
    val startedAt: Long,
    val endedAt: Long?,
    val title: String?,
    val caloriesEst: Long?,
    val programSplit: String?,
    val exerciseId: String?,
    val setId: String?,
    val kind: String?,
    val weightKg: Double?,
    val reps: Long?,
    val durationSeconds: Long?,
    val pplTag: String?,
    val primaryMuscles: String?,
)

internal object HistoryRows {
    /** Folds the flat rows (already grouped by workout, in order) into one [FinishedWorkout] each, order kept. */
    fun group(rows: List<HistoryRow>): List<FinishedWorkout> {
        val muscles = mutableMapOf<String?, List<String>>() // the same exercise repeats: decode its JSON once
        val byWorkout = LinkedHashMap<String, MutableList<HistoryRow>>()
        rows.forEach { byWorkout.getOrPut(it.workoutId) { mutableListOf() } += it }
        return byWorkout.values.map { workoutRows ->
            val head = workoutRows.first()
            FinishedWorkout(
                id = head.workoutId,
                startedAtMs = head.startedAt,
                endedAtMs = head.endedAt ?: head.startedAt, // never null: the queries only return finished workouts
                title = head.title,
                programSplit = head.programSplit,
                caloriesEst = head.caloriesEst?.toInt(),
                sets = workoutRows.mapNotNull { row -> statSet(row, muscles) },
            )
        }
    }

    private fun statSet(row: HistoryRow, muscles: MutableMap<String?, List<String>>): StatSet? {
        if (row.setId == null || row.exerciseId == null) return null
        return StatSet(
            exerciseId = row.exerciseId,
            kind = SetKind.fromDb(row.kind.orEmpty()),
            weightKg = row.weightKg,
            reps = row.reps?.toInt(),
            durationSec = row.durationSeconds?.toInt(),
            pplTag = row.pplTag,
            primaryMuscles = muscles.getOrPut(row.primaryMuscles) { decodeMuscles(row.primaryMuscles) },
        )
    }
}
