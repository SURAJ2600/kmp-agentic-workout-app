// A real workout log for tests: in-memory SQLite (JDBC), a clock and ids the test controls, a fake rest alarm and
// in-memory settings. DB work runs on Dispatchers.Unconfined, so it happens in line (a test can pass its own [io]).
// Pass the same [driver] to a second graph to simulate the app being killed and started again on the same database.
package app.yeahbuddy.workout

import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import app.yeahbuddy.crash.CrashReporter
import app.yeahbuddy.db.Catalog_exercise
import app.yeahbuddy.db.Catalog_program
import app.yeahbuddy.db.Catalog_program_item
import app.yeahbuddy.db.YeahBuddyDatabase
import app.yeahbuddy.sync.SyncNudge
import app.yeahbuddy.testing.FakeRestAlarm
import app.yeahbuddy.testing.SequentialIds
import app.yeahbuddy.testing.TestClock
import app.yeahbuddy.testing.TestUnits
import app.yeahbuddy.testing.WorkoutFixtures.HOUR_MS
import app.yeahbuddy.testing.WorkoutFixtures.MINUTE_MS
import app.yeahbuddy.units.BodyWeightSource
import app.yeahbuddy.units.UnitsSource
import com.russhwolf.settings.MapSettings
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlin.test.assertIs

class WorkoutTestGraph(
    val clock: TestClock = TestClock(),
    val driver: SqlDriver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY).also { YeahBuddyDatabase.Schema.create(it) },
    val settings: MapSettings = MapSettings(),
    idPrefix: String = "id",
    io: CoroutineDispatcher = Dispatchers.Unconfined,
    /** The unit and body weight the app reads; tests that check the M04 wiring pass its ProfileRepository. */
    val units: UnitsSource = TestUnits(),
    bodyWeight: BodyWeightSource? = null,
    /** Dev builds' E2E short rests (null = none, like staging and prod). */
    restOverride: RestOverride? = null,
) {
    val db = YeahBuddyDatabase(driver)
    val ids = SequentialIds(idPrefix)
    var bodyWeightKg: Double? = null
    val alarm = FakeRestAlarm()
    val prefs = WorkoutPrefs(settings)
    val recorded = mutableListOf<Throwable>()

    /** Every SyncNudge.requestSync(immediate) the repository made (M06). */
    val syncRequests = mutableListOf<Boolean>()

    private val crash = object : CrashReporter {
        override fun start() = Unit

        override fun record(throwable: Throwable) {
            recorded += throwable
        }
    }

    val repo = WorkoutRepository(
        db = db,
        clock = clock,
        ids = ids,
        units = units,
        bodyWeight = bodyWeight ?: BodyWeightSource { bodyWeightKg },
        io = io,
        restOverride = restOverride,
        sync = SyncNudge { syncRequests += it },
    )

    fun store(scope: CoroutineScope, companionStarts: CompanionStartListener = CompanionStartListener.None) =
        ActiveWorkoutStore(repo, alarm, units, prefs, clock, crash, scope, companionStarts)

    fun catalog(vararg exercises: Catalog_exercise) = exercises.forEach { db.catalogQueries.upsertExercise(it) }

    fun program(program: Catalog_program, vararg items: Catalog_program_item) {
        db.catalogQueries.upsertProgram(program)
        items.forEach { db.catalogQueries.insertItem(it) }
    }

    /** Rows in [table] (tombstoned ones included), optionally filtered by a WHERE clause. */
    fun count(table: String, where: String = "1 = 1"): Long = driver.executeQuery(
        identifier = null,
        sql = "SELECT count(*) FROM $table WHERE $where",
        mapper = { cursor -> QueryResult.Value(if (cursor.next().value) cursor.getLong(0) else null) },
        parameters = 0,
    ).value ?: 0L

    fun outbox() = db.trainingQueries.outboxOldestFirst(Long.MAX_VALUE).executeAsList()

    fun sets(workoutId: String) = db.workoutQueries.setsOf(workoutId).executeAsList()

    fun workout(id: String) = db.workoutQueries.workoutById(id).executeAsOne()

    /** "Add to workout" with nothing open: a new workout with [exerciseId]; returns its id. */
    suspend fun startWith(exerciseId: String): String =
        assertIs<StartResult.Started>(repo.addExercise(exerciseId)).workoutId

    /**
     * A whole finished session of [exerciseId]: one set per (kg, reps), a minute apart, then a day passes. A null kg
     * leaves the weight as it was planned (empty the first time).
     */
    suspend fun logSession(exerciseId: String, vararg done: Pair<Double?, Int>): String {
        val id = startWith(exerciseId)
        val weId = sets(id).first().workout_exercise_id
        repeat(done.size - sets(id).size) { repo.addSet(weId) }
        sets(id).zip(done).forEach { (row, set) ->
            repo.updateSet(row.id, weightKg = set.first, reps = set.second)
            clock.advance(MINUTE_MS)
            repo.completeSet(row.id)
        }
        clock.advance(MINUTE_MS)
        assertIs<FinishResult.Finished>(repo.finish())
        clock.advance(24 * HOUR_MS)
        return id
    }
}
