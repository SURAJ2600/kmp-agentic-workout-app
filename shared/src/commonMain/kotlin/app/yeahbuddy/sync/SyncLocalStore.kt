// The sync engine's view of the phone database (Sync.sq + the outbox): read what to push, drop what the server
// answered for, and apply pulled pages. A pulled page is applied in ONE transaction together with its cursor, so a
// crash can neither skip nor half-apply a page, and the "does this row have an unsent change?" check happens in that
// same transaction (a local edit made a moment earlier always wins until it is pushed).
package app.yeahbuddy.sync

import app.yeahbuddy.db.Outbox
import app.yeahbuddy.db.Sync_state
import app.yeahbuddy.db.YeahBuddyDatabase
import app.yeahbuddy.model.sync.PersonalRecordDto
import app.yeahbuddy.model.sync.PullResult
import app.yeahbuddy.model.sync.SyncChange
import app.yeahbuddy.model.sync.SyncEntity
import app.yeahbuddy.model.sync.SyncRecord
import app.yeahbuddy.model.sync.UserExerciseSettingDto
import app.yeahbuddy.model.sync.WorkoutDto
import app.yeahbuddy.model.sync.WorkoutExerciseDto
import app.yeahbuddy.model.sync.WorkoutSetDto
import app.yeahbuddy.sync.SyncMapper.kg
import app.yeahbuddy.sync.SyncMapper.millis
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext

/**
 * What applying one pulled page did. [unknownFields]: "entity.field" of each row skipped for an unknown value;
 * [refused]: (entity, error class) of each row the database refused, which was skipped too.
 */
internal data class PageApplied(
    val applied: Int,
    val unknownFields: List<String>,
    val refused: List<Pair<String, String>> = emptyList(),
)

internal class SyncLocalStore(private val db: YeahBuddyDatabase, private val io: CoroutineDispatcher) {

    private val sync = db.syncQueries
    private val training = db.trainingQueries

    suspend fun state(): Sync_state = withContext(io) { sync.state().executeAsOne() }

    /** [uid] now owns this phone's data (adopting a guest's or M05's). */
    suspend fun adopt(uid: String) = withContext(io) { sync.setOwner(uid) }

    /** Every outbox entry, oldest first. */
    suspend fun outbox(): List<Outbox> = withContext(io) { training.outboxOldestFirst(Long.MAX_VALUE).executeAsList() }

    /** The row behind each [rows] entry as a change, or null when the row no longer exists on the phone. */
    suspend fun changesFor(rows: List<PendingRow>): List<SyncChange?> = withContext(io) {
        rows.map { row -> recordOf(row.entity, row.rowId)?.let { SyncChange.of(row.changeId, it) } }
    }

    /** Deletes exactly these outbox entries; any other entry (an edit made meanwhile) stays. */
    suspend fun dropOutbox(ids: Collection<String>) = withContext(io) {
        db.transaction { ids.forEach { training.deleteOutbox(it) } }
    }

    /** Full resync: keep only unsent rows and the open workout, and start pulling from 0 again. */
    suspend fun resetForFullResync() = withContext(io) { sync.resetForFullResync() }

    /** Applies [page] and saves its cursor in one transaction; rows with an unsent local change are skipped. */
    suspend fun applyPage(page: PullResult, nowMs: Long): PageApplied = withContext(io) {
        db.transactionWithResult {
            val apply = PageApply()
            apply.rows(page.workouts, SyncEntity.WORKOUT, ::applyWorkout)
            apply.rows(page.workoutExercises, SyncEntity.WORKOUT_EXERCISE, ::applyExercise)
            apply.rows(page.sets, SyncEntity.SET, ::applySet)
            apply.rows(page.personalRecords, SyncEntity.PERSONAL_RECORD, ::applyRecord)
            apply.settings(page.userExerciseSettings)
            page.workouts.filter { it.deleted && it.id in apply.appliedIds }.forEach {
                sync.tombstoneChildrenOf(it.id)
            }
            sync.saveCursor(cursor = page.cursor, lastSuccessAt = nowMs)
            PageApplied(apply.appliedIds.size, apply.unknownFields, apply.refused)
        }
    }

    /** Book-keeping for one page; only used inside [applyPage]'s transaction. */
    private inner class PageApply {
        val appliedIds = mutableSetOf<String>()
        val unknownFields = mutableListOf<String>()
        val refused = mutableListOf<Pair<String, String>>()

        fun <T : SyncRecord> rows(rows: List<T>, entity: SyncEntity, write: (T) -> Long) {
            if (rows.isEmpty()) return
            val pending = sync.pendingRowIds(entity.localTable).executeAsList().toSet()
            rows.forEach { applyOne(it, entity, pending, write) }
        }

        // The server keeps one setting per exercise under the first id it saw: a phone row for the same exercise
        // under another id takes the server's id first (with its unsent changes, which then still win).
        fun settings(rows: List<UserExerciseSettingDto>) {
            val table = SyncEntity.USER_EXERCISE_SETTING.localTable
            rows.forEach { row ->
                sync.settingIdOf(row.exerciseId).executeAsOneOrNull()?.takeIf { it != row.id }?.let { oldId ->
                    guarded(SyncEntity.USER_EXERCISE_SETTING) {
                        sync.rekeySetting(id = row.id, exerciseId = row.exerciseId)
                        sync.rekeyOutbox(newId = row.id, tableName = table, oldId = oldId)
                    }
                }
            }
            rows(rows, SyncEntity.USER_EXERCISE_SETTING, ::applySetting)
        }

        private fun <T : SyncRecord> applyOne(row: T, entity: SyncEntity, pending: Set<String>, write: (T) -> Long) {
            val unknown = SyncMapper.unknownValueIn(row)
            when {
                // the unsent local change wins; it goes up on the next push
                row.id in pending -> Unit

                unknown != null -> unknownFields += unknown

                else -> when (guarded(entity) { write(row) }) {
                    null -> Unit

                    // refused with an error, already noted

                    // INSERT OR IGNORE also "ignores" a CHECK or NOT NULL it breaks: nothing was written
                    0L -> refused += entity.wireName to IGNORED_BY_CONSTRAINT

                    else -> appliedIds += row.id
                }
            }
        }

        // A row SQLite refuses (a CHECK the server doesn't have, say) must not block every later sync: SQLite undoes
        // just that statement, the row is skipped (null) and the rest of the page and its cursor still go in.
        @Suppress("TooGenericExceptionCaught") // each driver throws its own SQLite exception type
        private fun <R> guarded(entity: SyncEntity, write: () -> R): R? = try {
            write()
        } catch (e: Exception) {
            refused += entity.wireName to (e::class.simpleName ?: "Exception")
            null
        }
    }

    private fun recordOf(entity: SyncEntity, id: String): SyncRecord? = when (entity) {
        SyncEntity.WORKOUT -> db.workoutQueries.workoutById(id).executeAsOneOrNull()?.let(SyncMapper::toDto)
        SyncEntity.WORKOUT_EXERCISE -> sync.workoutExerciseById(id).executeAsOneOrNull()?.let(SyncMapper::toDto)
        SyncEntity.SET -> sync.setById(id).executeAsOneOrNull()?.let(SyncMapper::toDto)
        SyncEntity.PERSONAL_RECORD -> sync.recordById(id).executeAsOneOrNull()?.let(SyncMapper::toDto)
        SyncEntity.USER_EXERCISE_SETTING -> sync.settingById(id).executeAsOneOrNull()?.let(SyncMapper::toDto)
    }

    // ---- UPDATE, then INSERT OR IGNORE (no UPSERT on Android 8's SQLite). created_at of a new row = its updatedAt.
    // Each returns the rows both changed: 0 = the row is in neither (the INSERT ignored a constraint it breaks).

    private fun applyWorkout(r: WorkoutDto): Long {
        val endedAt = r.endedAt?.let(::millis)
        val updated = sync.updatePulledWorkout(
            startedAt = millis(r.startedAt), endedAt = endedAt, source = r.source, programId = r.programId,
            title = r.title, notes = r.notes, caloriesEst = r.caloriesEst?.toLong(), updatedAt = millis(r.updatedAt),
            serverVersion = r.serverVersion ?: 0, deleted = r.deleted, id = r.id,
        ).value
        return updated + sync.insertPulledWorkout(
            id = r.id, startedAt = millis(r.startedAt), endedAt = endedAt, source = r.source, programId = r.programId,
            title = r.title, notes = r.notes, caloriesEst = r.caloriesEst?.toLong(), createdAt = millis(r.updatedAt),
            updatedAt = millis(r.updatedAt), serverVersion = r.serverVersion ?: 0, deleted = r.deleted,
        ).value
    }

    private fun applyExercise(r: WorkoutExerciseDto): Long {
        val name = r.exerciseName ?: localName(r)
        val updated = sync.updatePulledWorkoutExercise(
            workoutId = r.workoutId, exerciseId = r.exerciseId, exerciseName = name, position = r.position.toLong(),
            notes = r.notes, updatedAt = millis(r.updatedAt), serverVersion = r.serverVersion ?: 0,
            deleted = r.deleted, id = r.id,
        ).value
        return updated + sync.insertPulledWorkoutExercise(
            id = r.id, workoutId = r.workoutId, exerciseId = r.exerciseId, exerciseName = name,
            position = r.position.toLong(), notes = r.notes, createdAt = millis(r.updatedAt),
            updatedAt = millis(r.updatedAt), serverVersion = r.serverVersion ?: 0, deleted = r.deleted,
        ).value
    }

    // Only when the server sent no name (it always should): the copy already on the phone, else the local catalog's.
    private fun localName(r: WorkoutExerciseDto): String =
        sync.workoutExerciseById(r.id).executeAsOneOrNull()?.exercise_name
            ?: db.catalogQueries.exerciseById(r.exerciseId).executeAsOneOrNull()?.name
            ?: r.exerciseId

    private fun applySet(r: WorkoutSetDto): Long {
        val completedAt = r.completedAt?.let(::millis)
        val weight = r.weightKg?.let(::kg)
        val updated = sync.updatePulledSet(
            workoutExerciseId = r.workoutExerciseId, position = r.position.toLong(), kind = r.kind,
            reps = r.reps?.toLong(), weightKg = weight, durationSeconds = r.durationSeconds?.toLong(),
            distanceM = r.distanceM?.toLong(), completedAt = completedAt, isPr = r.isPr,
            updatedAt = millis(r.updatedAt), serverVersion = r.serverVersion ?: 0, deleted = r.deleted, id = r.id,
        ).value
        return updated + sync.insertPulledSet(
            id = r.id, workoutExerciseId = r.workoutExerciseId, position = r.position.toLong(), kind = r.kind,
            reps = r.reps?.toLong(), weightKg = weight, durationSeconds = r.durationSeconds?.toLong(),
            distanceM = r.distanceM?.toLong(), completedAt = completedAt, isPr = r.isPr,
            createdAt = millis(r.updatedAt), updatedAt = millis(r.updatedAt), serverVersion = r.serverVersion ?: 0,
            deleted = r.deleted,
        ).value
    }

    private fun applyRecord(r: PersonalRecordDto): Long {
        val updated = sync.updatePulledRecord(
            exerciseId = r.exerciseId, kind = r.kind, value = kg(r.value), setId = r.setId,
            achievedAt = millis(r.achievedAt), updatedAt = millis(r.updatedAt), serverVersion = r.serverVersion ?: 0,
            deleted = r.deleted, id = r.id,
        ).value
        return updated + sync.insertPulledRecord(
            id = r.id, exerciseId = r.exerciseId, kind = r.kind, value = kg(r.value), setId = r.setId,
            achievedAt = millis(r.achievedAt), createdAt = millis(r.updatedAt), updatedAt = millis(r.updatedAt),
            serverVersion = r.serverVersion ?: 0, deleted = r.deleted,
        ).value
    }

    private fun applySetting(r: UserExerciseSettingDto): Long {
        val increment = r.incrementKg?.let(::kg)
        val updated = sync.updatePulledSetting(
            exerciseId = r.exerciseId, restSeconds = r.restSeconds?.toLong(), repMin = r.repMin?.toLong(),
            repMax = r.repMax?.toLong(), incrementKg = increment, updatedAt = millis(r.updatedAt),
            serverVersion = r.serverVersion ?: 0, deleted = r.deleted, id = r.id,
        ).value
        return updated + sync.insertPulledSetting(
            id = r.id, exerciseId = r.exerciseId, restSeconds = r.restSeconds?.toLong(), repMin = r.repMin?.toLong(),
            repMax = r.repMax?.toLong(), incrementKg = increment, createdAt = millis(r.updatedAt),
            updatedAt = millis(r.updatedAt), serverVersion = r.serverVersion ?: 0, deleted = r.deleted,
        ).value
    }

    private companion object {
        /** The "error class" reported for a row an INSERT OR IGNORE dropped without an exception. */
        const val IGNORED_BY_CONSTRAINT = "IgnoredByConstraint"
    }
}
