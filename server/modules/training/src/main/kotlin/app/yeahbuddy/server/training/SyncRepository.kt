// Database access for /v1/sync (Exposed DSL over V009). Every query filters by the caller's uid, which comes only
// from the verified token, so one user can never read or change another user's rows. JDBC blocks, so each call hops
// onto Dispatchers.IO.
//
// Push = ONE transaction (docs/plans/M06-sync.md §6.1):
//   pg_advisory_xact_lock(1, hashtext(uid)) first: two pushes of the same user run one after the other, so their
//   server_versions commit in order (a pull can never skip a version that commits later). Then, per change, inside
//   its own SAVEPOINT:
//     (a) INSERT applied_changes ON CONFLICT DO NOTHING; nothing inserted -> `skipped` (a retry);
//     (b) SELECT the row FOR UPDATE; it belongs to another user -> `not_found` (no hint that the id exists);
//     (c) the parent (and a PR's set) must be the caller's -> else `not_found`;
//     (d) the row is already a tombstone -> nothing changes, `applied` (delete wins; ids are never reused);
//     (e) insert or update; the trigger stamps server_version.
//   A rejected change, or an SQL error in one, rolls back only its savepoint (applied_changes row included), so the
//   rest of the batch still applies.
// Pull = ONE read-only REPEATABLE READ transaction: all five tables come from the same snapshot.
package app.yeahbuddy.server.training

import app.yeahbuddy.model.sync.PersonalRecordDto
import app.yeahbuddy.model.sync.PullResult
import app.yeahbuddy.model.sync.PushResult
import app.yeahbuddy.model.sync.RejectedChange
import app.yeahbuddy.model.sync.SyncEntity
import app.yeahbuddy.model.sync.UserExerciseSettingDto
import app.yeahbuddy.model.sync.WorkoutDto
import app.yeahbuddy.model.sync.WorkoutExerciseDto
import app.yeahbuddy.model.sync.WorkoutSetDto
import app.yeahbuddy.server.catalog.Exercises
import app.yeahbuddy.server.catalog.Programs
import app.yeahbuddy.server.identity.Users
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jetbrains.exposed.v1.core.JoinType
import org.jetbrains.exposed.v1.core.Op
import org.jetbrains.exposed.v1.core.ResultRow
import org.jetbrains.exposed.v1.core.SortOrder
import org.jetbrains.exposed.v1.core.TextColumnType
import org.jetbrains.exposed.v1.core.and
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.core.greater
import org.jetbrains.exposed.v1.core.statements.StatementType
import org.jetbrains.exposed.v1.core.statements.UpdateBuilder
import org.jetbrains.exposed.v1.core.vendors.ForUpdateOption
import org.jetbrains.exposed.v1.jdbc.Database
import org.jetbrains.exposed.v1.jdbc.JdbcTransaction
import org.jetbrains.exposed.v1.jdbc.Query
import org.jetbrains.exposed.v1.jdbc.insert
import org.jetbrains.exposed.v1.jdbc.insertIgnore
import org.jetbrains.exposed.v1.jdbc.select
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.jetbrains.exposed.v1.jdbc.update
import org.slf4j.LoggerFactory
import java.sql.Connection
import java.sql.SQLException
import java.time.OffsetDateTime
import java.util.UUID
import kotlin.time.Instant

/** One pushed change after validation: either a clean record to apply, or already rejected. */
data class PreparedChange(
    val changeId: String,
    val entity: SyncEntity,
    val record: CleanRecord?,
    val rejection: ChangeRejected?,
)

/**
 * [afterTableRead] runs after each table a pull reads (test seam: an IT commits a write there to prove the pull reads
 * one snapshot). Production leaves it empty.
 */
class SyncRepository(private val db: Database, private val afterTableRead: (SyncEntity) -> Unit = {}) {

    /** identity.users.status for [uid], or null when there is no account row yet. */
    suspend fun userStatus(uid: String): String? = withContext(Dispatchers.IO) {
        transaction(db, readOnly = true) {
            Users.select(Users.status).where { Users.id eq uid }.singleOrNull()?.get(Users.status)
        }
    }

    // ---- Push ----

    suspend fun push(uid: String, changes: List<PreparedChange>): PushResult = withContext(Dispatchers.IO) {
        transaction(db) {
            lockUser(uid)
            val applied = mutableListOf<String>()
            val skipped = mutableListOf<String>()
            val rejected = mutableListOf<RejectedChange>()
            for (change in changes) {
                val record = change.record
                if (record == null) {
                    val why = change.rejection ?: ChangeRejected.invalid("Invalid record")
                    rejected += RejectedChange(change.changeId, why.code, why.message)
                    continue
                }
                when (val outcome = applyInSavepoint(uid, change, record)) {
                    Outcome.Applied -> applied += change.changeId
                    Outcome.Skipped -> skipped += change.changeId
                    is Outcome.Rejected -> rejected += RejectedChange(change.changeId, outcome.code, outcome.message)
                }
            }
            PushResult(applied, skipped, rejected)
        }
    }

    /** Waits for any other push of [uid] to commit; released when this transaction ends. */
    private fun JdbcTransaction.lockUser(uid: String) {
        exec(
            "SELECT pg_advisory_xact_lock(1, hashtext(?))",
            listOf(TextColumnType() to uid),
            StatementType.SELECT,
        ) { }
    }

    private fun JdbcTransaction.applyInSavepoint(uid: String, change: PreparedChange, record: CleanRecord): Outcome {
        val savepoint = connection.setSavepoint("sync_change")
        val outcome = try {
            apply(uid, UUID.fromString(change.changeId), record)
        } catch (rejection: ChangeRejected) {
            Outcome.Rejected(rejection.code, rejection.message)
        } catch (error: SQLException) {
            // Only the SQL state and entity: the message would repeat the statement's values (record contents).
            log.warn("sync_push=sql_error entity={} sqlState={}", change.entity.wireName, error.sqlState)
            Outcome.Rejected(SyncCodes.VALIDATION_FAILED, "The server could not store this change")
        }
        if (outcome is Outcome.Rejected) connection.rollback(savepoint) else connection.releaseSavepoint(savepoint)
        return outcome
    }

    private fun JdbcTransaction.apply(uid: String, changeId: UUID, record: CleanRecord): Outcome {
        val fresh = AppliedChanges.insertIgnore {
            it[userId] = uid
            it[AppliedChanges.changeId] = changeId
        }.insertedCount > 0
        if (!fresh) return Outcome.Skipped
        when (record) {
            is CleanWorkout -> upsertOwned(Workouts, uid, record, parentsOwned = true) { writeWorkout(it, record) }

            is CleanWorkoutExercise -> {
                requireExercise(record.exerciseId)
                upsertOwned(WorkoutExercises, uid, record, owns(Workouts, uid, record.workoutId)) {
                    it[WorkoutExercises.workoutId] = record.workoutId
                    it[WorkoutExercises.exerciseId] = record.exerciseId
                    it[WorkoutExercises.position] = record.position
                    it[WorkoutExercises.notes] = record.notes
                    writeCommon(WorkoutExercises, it, record)
                }
            }

            is CleanSet -> upsertOwned(
                WorkoutSets,
                uid,
                record,
                owns(WorkoutExercises, uid, record.workoutExerciseId),
            ) {
                writeSet(it, record)
            }

            is CleanPersonalRecord -> {
                requireExercise(record.exerciseId)
                val setOwned = record.setId?.let { owns(WorkoutSets, uid, it) } ?: true
                upsertOwned(PersonalRecords, uid, record, setOwned) { writePersonalRecord(it, record) }
            }

            is CleanSetting -> upsertSetting(uid, record)
        }
        return Outcome.Applied
    }

    /** Steps (b)–(e) for one row of [table]. [parentsOwned] = step (c) passed. */
    private fun <T : SyncedTable> upsertOwned(
        table: T,
        uid: String,
        record: CleanRecord,
        parentsOwned: Boolean,
        write: (UpdateBuilder<*>) -> Unit,
    ) {
        val existing = table.select(table.userId, table.deleted).where { table.id eq record.id }
            .forUpdate(ForUpdateOption.ForUpdate).singleOrNull()
        if (existing != null && existing[table.userId] != uid) throw ChangeRejected.notFound("Row not found")
        if (!parentsOwned) throw ChangeRejected.notFound("Parent not found")
        when {
            existing == null -> table.insert {
                it[table.id] = record.id
                it[table.userId] = uid
                write(it)
            }

            existing[table.deleted] -> Unit

            // delete wins: a tombstone never comes back

            else -> table.update({ table.id eq record.id }) { write(it) }
        }
    }

    /**
     * Settings are one per (user, exercise): a new id for an exercise that already has a setting updates the first
     * row (its id is kept; the phone re-keys on pull). Matched by exercise, a tombstone is revived: the change names
     * a different id, and "delete wins" is about one id, else the user could never set that exercise again.
     */
    private fun JdbcTransaction.upsertSetting(uid: String, record: CleanSetting) {
        requireExercise(record.exerciseId)
        val t = UserExerciseSettings
        val byId = t.select(t.userId).where { t.id eq record.id }.forUpdate(ForUpdateOption.ForUpdate).singleOrNull()
        if (byId != null || byExercise(uid, record.exerciseId) == null) {
            upsertOwned(t, uid, record, parentsOwned = true) { writeSetting(it, record) }
            return
        }
        t.update({ (t.userId eq uid) and (t.exerciseId eq record.exerciseId) }) { writeSetting(it, record) }
    }

    private fun byExercise(uid: String, exerciseId: UUID): ResultRow? = UserExerciseSettings
        .select(UserExerciseSettings.id)
        .where { (UserExerciseSettings.userId eq uid) and (UserExerciseSettings.exerciseId eq exerciseId) }
        .forUpdate(ForUpdateOption.ForUpdate)
        .singleOrNull()

    /** Step (c): [id] is a row of [table] that belongs to [uid] (a tombstone still counts). */
    private fun owns(table: SyncedTable, uid: String, id: UUID): Boolean =
        !table.select(table.id).where { (table.id eq id) and (table.userId eq uid) }.empty()

    private fun requireExercise(id: UUID) {
        if (Exercises.select(Exercises.id).where { Exercises.id eq id }.empty()) {
            throw ChangeRejected.invalid("exerciseId is not in the catalog")
        }
    }

    private fun knownProgram(id: UUID?): UUID? =
        id?.takeUnless { Programs.select(Programs.id).where { Programs.id eq it }.empty() }

    private fun writeCommon(table: SyncedTable, row: UpdateBuilder<*>, record: CleanRecord) {
        row[table.updatedAt] = record.updatedAt
        row[table.deleted] = record.deleted
    }

    private fun writeWorkout(row: UpdateBuilder<*>, r: CleanWorkout) {
        row[Workouts.startedAt] = r.startedAt
        row[Workouts.endedAt] = r.endedAt
        row[Workouts.sourceKind] = r.source
        row[Workouts.programId] = knownProgram(r.programId)
        row[Workouts.title] = r.title
        row[Workouts.notes] = r.notes
        row[Workouts.caloriesEst] = r.caloriesEst
        writeCommon(Workouts, row, r)
    }

    private fun writeSet(row: UpdateBuilder<*>, r: CleanSet) {
        row[WorkoutSets.workoutExerciseId] = r.workoutExerciseId
        row[WorkoutSets.position] = r.position
        row[WorkoutSets.kind] = r.kind
        row[WorkoutSets.reps] = r.reps
        row[WorkoutSets.weightKg] = r.weightKg
        row[WorkoutSets.durationSeconds] = r.durationSeconds
        row[WorkoutSets.distanceM] = r.distanceM
        row[WorkoutSets.completedAt] = r.completedAt
        row[WorkoutSets.isPr] = r.isPr
        writeCommon(WorkoutSets, row, r)
    }

    private fun writePersonalRecord(row: UpdateBuilder<*>, r: CleanPersonalRecord) {
        row[PersonalRecords.exerciseId] = r.exerciseId
        row[PersonalRecords.kind] = r.kind
        row[PersonalRecords.value] = r.value
        row[PersonalRecords.setId] = r.setId
        row[PersonalRecords.achievedAt] = r.achievedAt
        writeCommon(PersonalRecords, row, r)
    }

    private fun writeSetting(row: UpdateBuilder<*>, r: CleanSetting) {
        row[UserExerciseSettings.exerciseId] = r.exerciseId
        row[UserExerciseSettings.restSeconds] = r.restSeconds
        row[UserExerciseSettings.repMin] = r.repMin
        row[UserExerciseSettings.repMax] = r.repMax
        row[UserExerciseSettings.incrementKg] = r.incrementKg
        writeCommon(UserExerciseSettings, row, r)
    }

    private sealed interface Outcome {
        data object Applied : Outcome
        data object Skipped : Outcome
        data class Rejected(val code: String, val message: String) : Outcome
    }

    // ---- Pull ----

    /** GET /v1/sync/pull for [uid]: rows with server_version > [since], up to [limit] per table (§3, §4). */
    suspend fun pull(uid: String, since: Long, limit: Int): PullResult = withContext(Dispatchers.IO) {
        transaction(db, transactionIsolation = Connection.TRANSACTION_REPEATABLE_READ, readOnly = true) {
            // The first statement takes the snapshot every table read below shares.
            val minValid = PurgeState.select(PurgeState.minValidVersion).single()[PurgeState.minValidVersion]
            if ((since in 1..<minValid) || since > lastVersion()) return@transaction fullResync()

            val window = PullWindow(uid, since, limit)
            val workouts = page(Workouts.selectAll(), Workouts, window, SyncEntity.WORKOUT) { it.toWorkout() }
            val exercises = page(
                WorkoutExercises.join(Exercises, JoinType.LEFT, WorkoutExercises.exerciseId, Exercises.id)
                    .select(WorkoutExercises.columns + Exercises.name),
                WorkoutExercises,
                window,
                SyncEntity.WORKOUT_EXERCISE,
            ) { it.toWorkoutExercise() }
            val sets = page(WorkoutSets.selectAll(), WorkoutSets, window, SyncEntity.SET) { it.toSet() }
            val records = page(PersonalRecords.selectAll(), PersonalRecords, window, SyncEntity.PERSONAL_RECORD) {
                it.toPersonalRecord()
            }
            val settings = page(
                UserExerciseSettings.selectAll(),
                UserExerciseSettings,
                window,
                SyncEntity.USER_EXERCISE_SETTING,
            ) { it.toSetting() }

            val bounds = PageBounds.of(since, limit, listOf(workouts, exercises, sets, records, settings))
            PullResult(
                cursor = bounds.cursor,
                hasMore = bounds.hasMore,
                workouts = bounds.keep(workouts),
                workoutExercises = bounds.keep(exercises),
                sets = bounds.keep(sets),
                personalRecords = bounds.keep(records),
                userExerciseSettings = bounds.keep(settings),
            )
        }
    }

    /** The sequence's last handed-out value (0 before the first). A cursor above it is from another database. */
    private fun JdbcTransaction.lastVersion(): Long =
        exec("SELECT CASE WHEN is_called THEN last_value ELSE 0 END FROM sync.server_version_seq") { rs ->
            rs.next()
            rs.getLong(1)
        } ?: 0

    private fun fullResync() = PullResult(
        cursor = 0,
        hasMore = false,
        fullResyncRequired = true,
        workouts = emptyList(),
        workoutExercises = emptyList(),
        sets = emptyList(),
        personalRecords = emptyList(),
        userExerciseSettings = emptyList(),
    )

    /** Which rows of one user a pull reads: server_version > [since], up to [limit] per table. */
    private data class PullWindow(val uid: String, val since: Long, val limit: Int) {
        /** A fresh phone (since = 0) has nothing to delete, so it gets no tombstones. */
        val tombstones: Boolean get() = since > 0
    }

    /** Up to limit + 1 rows of [table] (the extra one says "the table has more"), oldest version first. */
    private fun <T> page(
        query: Query,
        table: SyncedTable,
        window: PullWindow,
        entity: SyncEntity,
        map: (ResultRow) -> T,
    ): List<Versioned<T>> {
        var where: Op<Boolean> = (table.userId eq window.uid) and (table.serverVersion greater window.since)
        if (!window.tombstones) where = where and (table.deleted eq false)
        val rows = query.where { where }
            .orderBy(table.serverVersion to SortOrder.ASC)
            .limit(window.limit + 1)
            .map { Versioned(it[table.serverVersion], map(it)) }
        afterTableRead(entity)
        return rows
    }

    companion object {
        private val log = LoggerFactory.getLogger(SyncRepository::class.java)
    }
}

/** A pulled row and its server_version. */
data class Versioned<T>(val version: Long, val row: T)

/**
 * The bounded cursor (plan §3). Each table was read with limit + 1 rows. If any came back "full" (more than limit),
 * the page ends at [cursor] = the smallest limit-th version among the full tables, and every row above it is dropped
 * from ALL tables: they come in the next page. Otherwise the cursor is the highest version returned (or `since`).
 * Without this, a phone could jump its cursor past rows of a full table it never received.
 */
data class PageBounds(val cursor: Long, val hasMore: Boolean) {
    fun <T> keep(rows: List<Versioned<T>>): List<T> = rows.filter { it.version <= cursor }.map { it.row }

    companion object {
        fun of(since: Long, limit: Int, tables: List<List<Versioned<*>>>): PageBounds {
            val upper = tables.filter { it.size > limit }.minOfOrNull { it[limit - 1].version }
            if (upper != null) return PageBounds(upper, hasMore = true)
            val highest = tables.maxOfOrNull { rows -> rows.maxOfOrNull { it.version } ?: since } ?: since
            return PageBounds(maxOf(highest, since), hasMore = false)
        }
    }
}

private fun OffsetDateTime.toKotlinInstant(): Instant = Instant.fromEpochSeconds(toEpochSecond(), nano)

private fun ResultRow.toWorkout() = WorkoutDto(
    id = this[Workouts.id].toString(),
    startedAt = this[Workouts.startedAt].toKotlinInstant(),
    endedAt = this[Workouts.endedAt]?.toKotlinInstant(),
    source = this[Workouts.sourceKind],
    programId = this[Workouts.programId]?.toString(),
    title = this[Workouts.title],
    notes = this[Workouts.notes],
    caloriesEst = this[Workouts.caloriesEst],
    updatedAt = this[Workouts.updatedAt].toKotlinInstant(),
    deleted = this[Workouts.deleted],
    serverVersion = this[Workouts.serverVersion],
)

private fun ResultRow.toWorkoutExercise() = WorkoutExerciseDto(
    id = this[WorkoutExercises.id].toString(),
    workoutId = this[WorkoutExercises.workoutId].toString(),
    exerciseId = this[WorkoutExercises.exerciseId].toString(),
    position = this[WorkoutExercises.position].toInt(),
    notes = this[WorkoutExercises.notes],
    updatedAt = this[WorkoutExercises.updatedAt].toKotlinInstant(),
    deleted = this[WorkoutExercises.deleted],
    serverVersion = this[WorkoutExercises.serverVersion],
    exerciseName = this.getOrNull(Exercises.name),
)

private fun ResultRow.toSet() = WorkoutSetDto(
    id = this[WorkoutSets.id].toString(),
    workoutExerciseId = this[WorkoutSets.workoutExerciseId].toString(),
    position = this[WorkoutSets.position].toInt(),
    kind = this[WorkoutSets.kind],
    reps = this[WorkoutSets.reps]?.toInt(),
    weightKg = this[WorkoutSets.weightKg]?.toDouble(),
    durationSeconds = this[WorkoutSets.durationSeconds],
    distanceM = this[WorkoutSets.distanceM],
    completedAt = this[WorkoutSets.completedAt]?.toKotlinInstant(),
    isPr = this[WorkoutSets.isPr],
    updatedAt = this[WorkoutSets.updatedAt].toKotlinInstant(),
    deleted = this[WorkoutSets.deleted],
    serverVersion = this[WorkoutSets.serverVersion],
)

private fun ResultRow.toPersonalRecord() = PersonalRecordDto(
    id = this[PersonalRecords.id].toString(),
    exerciseId = this[PersonalRecords.exerciseId].toString(),
    kind = this[PersonalRecords.kind],
    value = this[PersonalRecords.value].toDouble(),
    setId = this[PersonalRecords.setId]?.toString(),
    achievedAt = this[PersonalRecords.achievedAt].toKotlinInstant(),
    updatedAt = this[PersonalRecords.updatedAt].toKotlinInstant(),
    deleted = this[PersonalRecords.deleted],
    serverVersion = this[PersonalRecords.serverVersion],
)

private fun ResultRow.toSetting() = UserExerciseSettingDto(
    id = this[UserExerciseSettings.id].toString(),
    exerciseId = this[UserExerciseSettings.exerciseId].toString(),
    restSeconds = this[UserExerciseSettings.restSeconds]?.toInt(),
    repMin = this[UserExerciseSettings.repMin]?.toInt(),
    repMax = this[UserExerciseSettings.repMax]?.toInt(),
    incrementKg = this[UserExerciseSettings.incrementKg]?.toDouble(),
    updatedAt = this[UserExerciseSettings.updatedAt].toKotlinInstant(),
    deleted = this[UserExerciseSettings.deleted],
    serverVersion = this[UserExerciseSettings.serverVersion],
)
