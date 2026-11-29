// LocalDataOwner against a real in-memory SQLite database: who may sync the workouts on this phone when a session is
// ready (own data, a guest adopting its own, an empty phone, another account's backed-up or unsynced data, a guest's
// data meeting an account), "Add to account" (new ids, every link remapped, an outbox entry per row, new owner),
// "Delete", the sign-out wipe and the counts the sign-out dialog shows.
package app.yeahbuddy.sync

import app.yeahbuddy.db.Personal_record
import app.yeahbuddy.db.TrainingRows.set
import app.yeahbuddy.db.TrainingRows.workout
import app.yeahbuddy.db.TrainingRows.workoutExercise
import app.yeahbuddy.db.User_exercise_setting
import app.yeahbuddy.db.YeahBuddyDatabase
import app.yeahbuddy.db.freshDriver
import app.yeahbuddy.db.rows
import app.yeahbuddy.model.account.AuthProvider
import app.yeahbuddy.security.SecureKeys
import app.yeahbuddy.security.SettingsSecureStore
import app.yeahbuddy.session.PreviousAccount
import app.yeahbuddy.session.SignOutCheck
import app.yeahbuddy.testing.TestClock
import com.russhwolf.settings.MapSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LocalDataOwnerTest {

    private val driver = freshDriver()
    private val db = YeahBuddyDatabase(driver)
    private val secureStore = SettingsSecureStore(MapSettings())
    private var idSeq = 0
    private val gate = object : SyncGate {
        var calls = 0

        override suspend fun <T> exclusive(block: suspend () -> T): T = block().also { calls++ }
    }
    private val owner = LocalDataOwner(
        db = db,
        secureStore = secureStore,
        ids = { "n%02d".format(++idSeq) },
        clock = TestClock(),
        gate = gate,
        io = Dispatchers.Unconfined,
    )

    private val alice = SessionUser("uid-a", isGuest = false, email = "a@x.com", provider = AuthProvider.PASSWORD)
    private val bob = SessionUser("uid-b", isGuest = false, email = "b@x.com", provider = AuthProvider.GOOGLE)
    private val guest = SessionUser("guest-1", isGuest = true, email = null, provider = AuthProvider.ANONYMOUS)

    private fun state() = db.syncQueries.state().executeAsOne()

    private fun count(table: String) = driver.rows("SELECT count(*) FROM $table", 1).single().toInt()

    private fun outbox(table: String, rowId: String, changeId: String = "c-$rowId") =
        db.trainingQueries.insertOutbox(changeId, table, rowId, "upsert", 1)

    /** w1 (open: the running session points into it) → e1 → s1 (PR r1 points at it) + s2 (deleted), and setting st1. */
    private fun guestTree() {
        db.workoutQueries.upsertWorkout(workout("w1", endedAt = null))
        db.workoutQueries.upsertWorkoutExercise(workoutExercise("e1", "w1"))
        db.workoutQueries.upsertSet(set("s1", "e1"))
        db.workoutQueries.upsertSet(set("s2", "e1", position = 1, deleted = true))
        db.trainingQueries.upsertRecord(Personal_record("r1", "bench", "e1rm", 80.0, "s1", 0, 0, 0, 3, false))
        db.trainingQueries.upsertSetting(User_exercise_setting("st1", "bench", 90, null, null, null, 0, 0, 4, false))
        db.trainingQueries.saveActiveSession("w1", "e1", "s1", 10, 100)
        outbox("workout", "w1")
        outbox("workout_set", "s1")
    }

    /** One synced workout and nothing unsent. */
    private fun backedUpWorkout(id: String = "w9") = db.workoutQueries.upsertWorkout(workout(id))

    /** [user] was the last to use this phone (its profile and ownership are recorded), then its session ended. */
    private suspend fun usedBefore(user: SessionUser) {
        owner.onSessionReady(user)
        owner.onSessionEnded()
    }

    // ---- who may sync ----

    @Test
    fun given_anEmptyPhone_when_anAccountSignsIn_then_itOwnsTheData_andMaySync() = runTest {
        owner.onSessionReady(alice)

        assertEquals("uid-a", state().owner_uid)
        assertEquals(SyncAccount("uid-a", isGuest = false), owner.syncAccount.value)
        assertNull(owner.conflict.value)
    }

    @Test
    fun given_aLocalGuestsWorkouts_when_itsFirebaseGuestIsCreated_then_theGuestOwnsThem_andMaySync() = runTest {
        guestTree()

        owner.onGuestCreated("guest-1")
        owner.onSessionReady(guest)

        assertEquals("guest-1", state().owner_uid)
        assertEquals(SyncAccount("guest-1", isGuest = true), owner.syncAccount.value)
        assertEquals(1, count("workout"))
        assertEquals(2, count("outbox")) // kept: pushed as the guest's
    }

    @Test
    fun given_theOwner_when_signedInAgain_then_syncsWithNothingChanged() = runTest {
        usedBefore(alice)
        guestTree()

        owner.onSessionReady(alice)

        assertEquals(SyncAccount("uid-a", isGuest = false), owner.syncAccount.value)
        assertEquals(2, count("outbox"))
        assertEquals(1, count("workout"))
    }

    @Test
    fun given_anotherAccountsDataAllBackedUp_when_signIn_then_replacedSilently() = runTest {
        usedBefore(alice)
        backedUpWorkout()

        owner.onSessionReady(bob)

        assertEquals(0, count("workout"))
        assertEquals("uid-b", state().owner_uid)
        assertEquals(0, state().cursor)
        assertEquals(SyncAccount("uid-b", isGuest = false), owner.syncAccount.value)
        assertNull(owner.conflict.value)
    }

    @Test
    fun given_anotherAccountsUnsyncedData_when_signIn_then_askedFirst_andNothingChangesOrSyncs() = runTest {
        usedBefore(alice)
        guestTree()

        owner.onSessionReady(bob)

        assertEquals(
            OwnershipConflict.OtherAccount(unsyncedWorkouts = 1, previousEmail = "a@x.com"),
            owner.conflict.value,
        )
        assertNull(owner.syncAccount.value)
        assertEquals("uid-a", state().owner_uid)
        assertEquals(1, count("workout"))
        assertEquals(PreviousAccount("a@x.com", AuthProvider.PASSWORD), owner.previousAccount())
    }

    @Test
    fun given_anotherAccountsUnsyncedData_when_deleteThemAndContinue_then_wiped_andTheNewAccountSyncs() = runTest {
        usedBefore(alice)
        guestTree()
        owner.onSessionReady(bob)

        owner.deleteLocal()

        assertEquals(0, count("workout") + count("outbox") + count("active_session"))
        assertEquals("uid-b", state().owner_uid)
        assertEquals(SyncAccount("uid-b", isGuest = false), owner.syncAccount.value)
        assertNull(owner.conflict.value)
        assertNull(owner.previousAccount()) // the new owner is the one signed in
    }

    @Test
    fun given_aGuestsData_when_anExistingAccountSignsIn_then_askedToAddOrDelete_evenWhenBackedUp() = runTest {
        usedBefore(guest)
        backedUpWorkout("w1")
        backedUpWorkout("w2")

        owner.onSessionReady(bob)

        assertEquals(OwnershipConflict.GuestData(workouts = 2, accountEmail = "b@x.com"), owner.conflict.value)
        assertNull(owner.syncAccount.value)
        assertEquals("guest-1", state().owner_uid)
        assertNull(owner.previousAccount()) // a guest can't be signed in as
    }

    @Test
    fun given_dataFromBeforeSignIn_when_anAccountSignsIn_then_askedToAddOrDelete() = runTest {
        guestTree() // a local guest that never reached Firebase: no owner

        owner.onSessionReady(bob)

        assertEquals(OwnershipConflict.GuestData(workouts = 1, accountEmail = "b@x.com"), owner.conflict.value)
        assertNull(owner.syncAccount.value)
    }

    @Test
    fun given_m05DataFromBeforeSync_when_theFirstAccountSignsIn_then_adopted() = runTest {
        driver.execute(null, "UPDATE sync_state SET legacy_unowned = 1", 0)
        guestTree()

        owner.onSessionReady(alice)

        assertEquals("uid-a", state().owner_uid)
        assertEquals(false, state().legacy_unowned)
        assertEquals(SyncAccount("uid-a", isGuest = false), owner.syncAccount.value)
    }

    @Test
    fun given_ownershipChanges_when_made_then_eachWaitsForARunningSync() = runTest {
        owner.onSessionReady(alice)

        assertTrue(gate.calls >= 1)
    }

    // ---- Add to account ----

    @Test
    fun given_aGuestTree_when_addToAccount_then_newIds_everyLinkFollows_anOutboxEntryPerRow_andTheAccountOwnsIt() =
        runTest {
            usedBefore(guest)
            guestTree()
            driver.execute(null, "UPDATE sync_state SET cursor = 42, last_success_at = 7", 0)
            owner.onSessionReady(bob)

            owner.addToAccount()

            val workoutId = driver.rows("SELECT id, server_version FROM workout", 2).single()
            val exercise = driver.rows("SELECT id, workout_id FROM workout_exercise", 2).single().split("|")
            val sets = driver.rows("SELECT id, workout_exercise_id, deleted FROM workout_set ORDER BY position", 3)
            val record = driver.rows("SELECT id, set_id, server_version FROM personal_record", 3).single().split("|")
            val setting = driver.rows("SELECT id, exercise_id, server_version FROM user_exercise_setting", 3).single()
            val session = driver.rows(
                "SELECT workout_id, current_workout_exercise_id, rest_set_id FROM active_session",
                3,
            ).single()
            val oldIds = setOf("w1", "e1", "s1", "s2", "r1", "st1")
            val w = workoutId.substringBefore("|")
            val s1 = sets[0].substringBefore("|")
            val s2 = sets[1].substringBefore("|")

            assertTrue(oldIds.none { it in listOf(w, exercise[0], s1, s2, record[0], setting.substringBefore("|")) })
            assertEquals("$w|0", workoutId)
            assertEquals(w, exercise[1])
            assertEquals(listOf("$s1|${exercise[0]}|0", "$s2|${exercise[0]}|1"), sets)
            assertEquals(listOf(record[0], s1, "0"), record)
            assertEquals("bench|0", setting.substringAfter("|"))
            assertEquals("$w|${exercise[0]}|$s1", session)
            assertEquals(
                setOf(
                    "workout|$w|upsert",
                    "workout_exercise|${exercise[0]}|upsert",
                    "workout_set|$s1|upsert",
                    "workout_set|$s2|delete",
                    "personal_record|${record[0]}|upsert",
                    "user_exercise_setting|${setting.substringBefore("|")}|upsert",
                ),
                driver.rows("SELECT table_name, row_id, op FROM outbox", 3).toSet(),
            )
            assertEquals(6, count("outbox")) // the guest's own entries are gone
            assertEquals("uid-b", state().owner_uid)
            assertEquals(0, state().cursor) // the account's own data is pulled from the start
            assertNull(state().last_success_at)
            assertEquals(SyncAccount("uid-b", isGuest = false), owner.syncAccount.value)
            assertNull(owner.conflict.value)
        }

    @Test
    fun given_anotherAccountsData_when_addToAccount_then_nothingHappens() = runTest {
        usedBefore(alice)
        guestTree()
        owner.onSessionReady(bob)

        owner.addToAccount() // only offered for a guest's data (D2), never for another account's (D3)

        assertEquals(1, driver.rows("SELECT id FROM workout WHERE id = 'w1'", 1).size)
        assertEquals("uid-a", state().owner_uid)
        assertNull(owner.syncAccount.value)
    }

    // ---- sign-out ----

    @Test
    fun given_unsentChanges_when_counted_then_workoutsAndChanges() = runTest {
        guestTree()
        backedUpWorkout()
        db.workoutQueries.upsertWorkout(workout("w-gone", deleted = true))
        outbox("workout", "w-gone")
        outbox("user_exercise_setting", "st1")

        assertEquals(SignOutCheck(unsyncedWorkouts = 1, unsyncedChanges = 4), owner.unsynced())
    }

    @Test
    fun given_aSetChangeOnly_when_counted_then_itsWorkoutCounts() = runTest {
        guestTree()
        db.trainingQueries.deleteOutbox("c-w1")

        assertEquals(1, owner.unsynced().unsyncedWorkouts)
    }

    @Test
    fun given_anOwner_when_wiped_then_everythingGoes_andThePhoneBelongsToNobody() = runTest {
        owner.onSessionReady(alice)
        guestTree()

        owner.wipe()

        assertEquals(0, count("workout") + count("workout_exercise") + count("workout_set") + count("outbox"))
        assertEquals(0, count("personal_record") + count("user_exercise_setting") + count("active_session"))
        assertNull(state().owner_uid)
        assertNull(owner.syncAccount.value)
        assertNull(secureStore.read(SecureKeys.SYNC_OWNER))
    }
}
