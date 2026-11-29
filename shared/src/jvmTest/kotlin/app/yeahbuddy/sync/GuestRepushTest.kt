// M17 S5: a guest inactive for 30 days is purged on the server (rows only; the Firebase guest stays). When it comes
// back, POST /v1/me answers `created: true` for the uid this phone synced before: every row is queued again under its
// own id and the pull starts from 0, so nothing on the phone is lost. A brand-new account (never synced here), or one
// whose data isn't on this phone, changes nothing. Also: the deleting account's wipe leaves another owner's rows alone.
package app.yeahbuddy.sync

import app.yeahbuddy.db.TrainingRows.set
import app.yeahbuddy.db.TrainingRows.workout
import app.yeahbuddy.db.TrainingRows.workoutExercise
import app.yeahbuddy.db.YeahBuddyDatabase
import app.yeahbuddy.db.freshDriver
import app.yeahbuddy.db.rows
import app.yeahbuddy.model.account.MeResponse
import app.yeahbuddy.platform.AssumeOnline
import app.yeahbuddy.platform.NoBackgroundSync
import app.yeahbuddy.security.SettingsSecureStore
import app.yeahbuddy.testing.FakeBackend
import app.yeahbuddy.testing.TestClock
import com.russhwolf.settings.MapSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class GuestRepushTest {
    private val driver = freshDriver()
    private val db = YeahBuddyDatabase(driver)
    private var idSeq = 0
    private val gate = object : SyncGate {
        override suspend fun <T> exclusive(block: suspend () -> T): T = block()
    }
    private val owner = LocalDataOwner(
        db = db,
        secureStore = SettingsSecureStore(MapSettings()),
        ids = { "n%02d".format(++idSeq) },
        clock = TestClock(),
        gate = gate,
        io = Dispatchers.Unconfined,
    )

    // afterSync never asks the scheduler; it only has to exist (no account → it never runs).
    private val scheduler = SyncScheduler(
        runner = { _, _ -> SyncOutcome.NotAllowed },
        accounts = flowOf(null),
        progress = emptyFlow(),
        connectivity = AssumeOnline,
        background = NoBackgroundSync,
        scope = CoroutineScope(Dispatchers.Unconfined + Job()),
    )
    private val hook = SyncSessionHook(owner, scheduler)
    private val guest = "guest-1"
    private val me: MeResponse = Json.decodeFromString(FakeBackend.ME_JSON)

    private fun state() = db.syncQueries.state().executeAsOne()

    private fun count(table: String) = driver.rows("SELECT count(*) FROM $table", 1).single().toInt()

    private fun outboxRows() = driver.rows("SELECT table_name || ':' || row_id || ':' || op FROM outbox", 1)
        .map { it.toString() }.sorted()

    /** The guest synced w1 → e1 → s1 (+ a deleted s2) before; the server answered with versions; nothing unsent. */
    private suspend fun syncedGuestData() {
        owner.onGuestCreated(guest)
        db.workoutQueries.upsertWorkout(workout("w1").copy(server_version = 7))
        db.workoutQueries.upsertWorkoutExercise(workoutExercise("e1", "w1").copy(server_version = 7))
        db.workoutQueries.upsertSet(set("s1", "e1").copy(server_version = 7))
        db.workoutQueries.upsertSet(set("s2", "e1", position = 1, deleted = true).copy(server_version = 7))
        db.syncQueries.saveCursor(cursor = 42, lastSuccessAt = 1_000)
    }

    @Test
    fun given_aGuestThisPhoneSynced_when_postMeSaysCreated_then_everyRowIsQueuedAgain_andThePullStartsOver() = runTest {
        syncedGuestData()

        hook.afterSync(guest, me.copy(created = true))

        assertEquals(
            listOf("workout:w1:upsert", "workout_exercise:e1:upsert", "workout_set:s1:upsert", "workout_set:s2:delete"),
            outboxRows(),
        )
        assertEquals(0L, state().cursor)
        assertNull(state().last_success_at)
        assertEquals(guest, state().owner_uid)
        assertEquals(1, count("workout")) // kept, same ids
        assertEquals(0L, db.workoutQueries.workoutById("w1").executeAsOne().server_version)
        assertEquals(SyncAccount(guest, isGuest = true), owner.syncAccount.value)
    }

    @Test
    fun given_anExistingAccount_when_postMeSaysNotCreated_then_nothingIsQueued() = runTest {
        syncedGuestData()

        hook.afterSync(guest, me.copy(created = false))

        assertEquals(emptyList(), outboxRows())
        assertEquals(42L, state().cursor)
    }

    @Test
    fun given_aNewGuestThatNeverSyncedHere_when_created_then_nothingChanges() = runTest {
        owner.onGuestCreated(guest)
        db.workoutQueries.upsertWorkout(workout("w1"))

        assertFalse(owner.repushIfSyncedBefore(guest))
        assertEquals(emptyList(), outboxRows())
    }

    @Test
    fun given_anotherOwnersData_when_aDeletingAccountIsWiped_then_onlyItsOwnDataGoes() = runTest {
        syncedGuestData()

        owner.wipeIfOwnedBy("someone-else")
        assertEquals(1, count("workout"))

        owner.wipeIfOwnedBy(guest)
        assertEquals(0, count("workout"))
        assertNull(state().owner_uid)
        assertTrue(outboxRows().isEmpty())
    }
}
