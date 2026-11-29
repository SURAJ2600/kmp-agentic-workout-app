// SessionStore with the real sync parts behind it (SyncSessionHook → LocalDataOwner + SyncScheduler → SyncEngine) on an
// in-memory SQLite database, a fake account API and a fake sync API: sign-out backs up then removes the workouts (D1),
// a session the server ended keeps them for the same account (D3), and another account never pushes them.
package app.yeahbuddy.session

import app.cash.sqldelight.coroutines.asFlow
import app.cash.sqldelight.coroutines.mapToOne
import app.yeahbuddy.auth.AuthOutcome
import app.yeahbuddy.auth.AuthUser
import app.yeahbuddy.crash.NoopCrashReporter
import app.yeahbuddy.db.TrainingRows.workout
import app.yeahbuddy.db.YeahBuddyDatabase
import app.yeahbuddy.db.freshDriver
import app.yeahbuddy.db.rows
import app.yeahbuddy.model.account.AuthProvider
import app.yeahbuddy.platform.AssumeOnline
import app.yeahbuddy.platform.NoBackgroundSync
import app.yeahbuddy.sync.FakeSyncServer
import app.yeahbuddy.sync.FakeSyncServer.Reply
import app.yeahbuddy.sync.LocalDataOwner
import app.yeahbuddy.sync.LocalSyncProgress
import app.yeahbuddy.sync.OwnershipConflict
import app.yeahbuddy.sync.SessionUser
import app.yeahbuddy.sync.SyncEngine
import app.yeahbuddy.sync.SyncLocalStore
import app.yeahbuddy.sync.SyncOutcome
import app.yeahbuddy.sync.SyncScheduler
import app.yeahbuddy.sync.SyncSessionHook
import app.yeahbuddy.testing.AuthTestGraph
import app.yeahbuddy.testing.FakeBackend
import app.yeahbuddy.testing.TestClock
import app.yeahbuddy.testing.awaitUntil
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SessionStoreSyncTest {

    private val graph = AuthTestGraph()
    private val driver = freshDriver()
    private val db = YeahBuddyDatabase(driver)
    private val server = FakeSyncServer()
    private val clock = TestClock()
    private val engine = SyncEngine(
        api = server.api(),
        local = SyncLocalStore(db, Dispatchers.Unconfined),
        clock = clock,
        crash = NoopCrashReporter,
        currentUid = { graph.auth.currentUser()?.uid },
    )
    private var idSeq = 0
    private val owner = LocalDataOwner(
        db = db,
        secureStore = graph.secureStore,
        ids = { "n%02d".format(++idSeq) },
        clock = clock,
        gate = engine,
        io = Dispatchers.Unconfined,
    )

    @Volatile private var pushOffline = false

    init {
        server.pushReply = { if (pushOffline) Reply.Offline else null }
    }

    private val sam = AuthUser("u1", AuthProvider.GOOGLE, "sam@example.test")
    private val kim = AuthUser("u2", AuthProvider.PASSWORD, "kim@example.test")

    /** The workout being logged; finishing it writes what the real one would (an outbox entry) and is recorded. */
    private val openWorkout = object : OpenWorkout {
        var open = false
        val calls = mutableListOf<String>()

        override suspend fun isOpen() = open

        override suspend fun finishForSignOut() {
            calls += "finish(open=$open, pushes=${server.pushes.size})"
            if (open) db.trainingQueries.insertOutbox("c-finish", "workout", "w-open", "upsert", 2)
            open = false
        }
    }

    private fun TestScope.session(): SessionStore {
        val scheduler = SyncScheduler(
            runner = engine,
            accounts = owner.syncAccount,
            progress = db.trainingQueries.countOutbox().asFlow().mapToOne(Dispatchers.Unconfined)
                .map { LocalSyncProgress(pending = it, lastSuccessAtMs = null) },
            connectivity = AssumeOnline,
            background = NoBackgroundSync,
            scope = backgroundScope,
        )
        val hook = SyncSessionHook(owner, scheduler)
        return SessionStore(
            graph.auth,
            graph.account,
            graph.settings,
            graph.secureStore,
            backgroundScope,
            listOf(hook),
            hook,
            openWorkout,
        )
    }

    /** [user] is signed in on Firebase, has passed the consent step, and the server answers POST /v1/me for it. */
    private fun signedIn(user: AuthUser) {
        graph.auth.user = user
        graph.consentGiven(user.uid)
        serverKnows(user)
    }

    private fun serverKnows(user: AuthUser) {
        graph.backend.me = graph.backend.me.copy(
            user = graph.backend.me.user.copy(id = user.uid, authProvider = user.provider, email = user.email),
        )
    }

    /** [user] used this phone before: it owns the data on it (as recorded after its last sign-in). */
    private suspend fun ownedBy(user: AuthUser) {
        owner.onSessionReady(SessionUser(user.uid, user.isGuest, user.email, user.provider))
        owner.onSessionEnded()
    }

    /** A workout logged on this phone that the server doesn't have yet. */
    private fun unsyncedWorkout(id: String = "w1") {
        db.workoutQueries.upsertWorkout(workout(id))
        db.trainingQueries.insertOutbox("c-$id", "workout", id, "upsert", 1)
    }

    private fun count(table: String) = driver.rows("SELECT count(*) FROM $table", 1).single().toInt()

    private fun ownerUid() = db.syncQueries.state().executeAsOne().owner_uid

    /** Waits until the ownership check after POST /v1/me has decided (sync allowed, or a question to the user). */
    private suspend fun ownershipDecided() =
        awaitUntil { owner.syncAccount.value != null || owner.conflict.value != null }

    // ---- sign-out (D1) ----

    @Test
    fun given_everythingBackedUp_when_signOut_then_workoutsRemovedFromThePhone() = runTest {
        ownedBy(sam)
        unsyncedWorkout()
        signedIn(sam)
        val session = session()
        ownershipDecided()

        val check = session.signOutCheck() // pushes w1 first

        assertTrue(check.backedUp)
        assertEquals(1, server.pushes.size)
        session.signOut()
        assertEquals(SessionState.Welcome, session.state.value)
        assertEquals(0, count("workout") + count("outbox"))
        assertNull(ownerUid())
    }

    @Test
    fun given_offline_when_signOutCheck_then_reportsWhatWouldBeLost_andKeepsIt_untilTheBackupWorks() = runTest {
        ownedBy(sam)
        unsyncedWorkout()
        pushOffline = true
        signedIn(sam)
        val session = session()
        ownershipDecided()

        assertEquals(SignOutCheck(unsyncedWorkouts = 1, unsyncedChanges = 1), session.signOutCheck())
        assertEquals(1, count("workout"))
        assertIs<SessionState.Ready>(session.state.value)

        pushOffline = false // [Try backup again]
        assertTrue(session.signOutCheck().backedUp)
    }

    @Test
    fun given_unsyncedWorkouts_when_signOutAndDelete_then_removedAnyway() = runTest {
        ownedBy(sam)
        unsyncedWorkout()
        pushOffline = true
        signedIn(sam)
        val session = session()
        ownershipDecided()
        assertFalse(session.signOutCheck().backedUp)

        session.signOut() // [Sign out and delete]

        assertEquals(0, count("workout") + count("outbox"))
    }

    @Test
    fun given_aGuest_when_signOutCheck_then_noBackupTried_andSignOutWipesTheWorkouts() = runTest {
        unsyncedWorkout()
        pushOffline = true
        val session = session()
        session.state.first { it == SessionState.Welcome }
        session.getStarted()
        awaitUntil { server.pushes.size > 0 } // its own first backup failed: the workout is still only here
        val pushesBefore = server.pushes.size

        val check = session.signOutCheck() // a guest can't sign in again: nothing to back up to

        assertTrue(check.backedUp)
        assertEquals(pushesBefore, server.pushes.size)
        session.signOut()
        assertEquals(SessionState.Welcome, session.state.value)
        assertEquals(0, count("workout") + count("outbox"))
    }

    // ---- the server ended the session (NeedsSignIn, D3) ----

    @Test
    fun given_theServerEndsTheSession_when_theSameAccountSignsBackIn_then_workoutsKept_andPushed() = runTest {
        ownedBy(sam)
        unsyncedWorkout()
        signedIn(sam)
        repeat(2) { graph.backend.failNext("POST /v1/me", HttpStatusCode.Unauthorized, unauthenticated) }
        val session = session()
        session.state.first { it is SessionState.NeedsSignIn }

        assertEquals(1, count("workout"))
        assertEquals(1, count("outbox"))
        assertEquals("u1", ownerUid())
        assertEquals(emptyList(), server.pushes.toList())

        graph.auth.user = sam // signs in again
        session.onSignedIn(sam)
        awaitUntil { count("outbox") == 0 }

        assertEquals(listOf("w1"), server.pushes.single().changes.map { it.decodeRecord().id })
        assertEquals(1, count("workout"))
    }

    // ---- a workout in progress at sign-out (the owner, 2026-11-25) ----

    @Test
    fun given_aWorkoutInProgress_andEverythingBackedUp_when_signOutCheck_then_reportsIt() = runTest {
        ownedBy(sam)
        signedIn(sam)
        val session = session()
        ownershipDecided()
        openWorkout.open = true

        val check = session.signOutCheck()

        assertTrue(check.backedUp)
        assertTrue(check.hasActiveWorkout)
        assertEquals(emptyList(), openWorkout.calls) // asking never finishes it
    }

    @Test
    fun given_aGuestWithAWorkoutInProgress_when_signOutCheck_then_noWorkoutDialog() = runTest {
        val guest = AuthUser("g1", AuthProvider.ANONYMOUS)
        graph.auth.user = guest
        serverKnows(guest)
        val session = session()
        session.state.first { it is SessionState.Ready && it.uid == "g1" }
        openWorkout.open = true

        assertFalse(session.signOutCheck().hasActiveWorkout) // the guest warning already says workouts are lost
    }

    @Test
    fun given_aWorkoutInProgress_when_finishAndSignOut_then_finishedFirst_thenBackedUp_thenWiped() = runTest {
        ownedBy(sam)
        signedIn(sam)
        val session = session()
        ownershipDecided()
        openWorkout.open = true
        db.workoutQueries.upsertWorkout(workout("w-open").copy(ended_at = null))

        val check = session.finishWorkoutAndCheck()

        assertEquals(listOf("finish(open=true, pushes=0)"), openWorkout.calls)
        assertEquals(listOf("w-open"), server.pushes.single().changes.map { it.decodeRecord().id })
        assertTrue(check.backedUp)
        assertFalse(check.hasActiveWorkout)
        session.signOut()
        assertEquals(0, count("workout"))
    }

    @Test
    fun given_aWorkoutInProgress_when_signOutAndDelete_then_itIsFinishedFirst() = runTest {
        ownedBy(sam)
        unsyncedWorkout()
        signedIn(sam)
        pushOffline = true
        val session = session()
        ownershipDecided()
        openWorkout.open = true

        session.signOut() // [Sign out and delete]: "Your workout in progress will be finished first."

        assertEquals(1, openWorkout.calls.size)
        assertEquals(SessionState.Welcome, session.state.value)
        assertEquals(0, count("workout"))
    }

    // ---- switching accounts ----

    @Test
    fun given_aSyncRunning_when_aSignInMaySwitchAccounts_then_firebaseSwitchesOnlyAfterTheRun_andNothingRunsAsKim() =
        runTest {
            val release = CompletableDeferred<Unit>()
            server.pushReply = { Reply.Hold(release) }
            ownedBy(sam)
            unsyncedWorkout()
            signedIn(sam)
            val session = session()
            awaitUntil { server.pushes.size == 1 } // sam's push is in flight

            val switched = async {
                session.whileSyncPaused { graph.auth.user = kim } // Firebase is on kim from here
            }
            delay(50)
            assertEquals(sam, graph.auth.user) // still waiting for the run
            release.complete(Unit)
            switched.await()

            assertEquals(listOf("push", "pull 0"), server.requests.toList())
            assertEquals(SyncOutcome.NotAllowed, engine.sync(sam.uid, isGuest = false)) // the session hasn't caught up
            assertEquals(listOf("push", "pull 0"), server.requests.toList())
        }

    // ---- "Start over" after the server ended the session (D3 for nobody) ----

    /** Sam's session was ended by the server: "Please sign in again", sam's workouts still on the phone. */
    private suspend fun TestScope.samsSessionEnded(): SessionStore {
        signedIn(sam)
        repeat(2) { graph.backend.failNext("POST /v1/me", HttpStatusCode.Unauthorized, unauthenticated) }
        return session().also { s -> s.state.first { it is SessionState.NeedsSignIn } }
    }

    @Test
    fun given_samsWorkoutsBackedUp_when_startOver_andTheGuestStaysLocal_then_theGuestSeesNoneOfThem() = runTest {
        ownedBy(sam)
        db.workoutQueries.upsertWorkout(workout("w1"))
        db.workoutQueries.upsertWorkout(workout("w2").copy(ended_at = null))
        db.trainingQueries.saveActiveSession("w2", null, null, null, null) // sam's workout in progress
        val session = samsSessionEnded()
        graph.auth.anonymousOutcome = AuthOutcome.Offline

        session.startOver()
        assertEquals(SessionState.Welcome, session.state.value)
        session.getStarted()
        graph.auth.awaitEvent("signInAnonymously")

        assertNull((session.state.value as SessionState.Ready).uid) // a local guest
        assertEquals(0L, db.syncQueries.liveWorkoutCount().executeAsOne())
        assertEquals(0, count("active_session"))
        assertNull(ownerUid())
    }

    @Test
    fun given_samsWorkoutsNotBackedUp_when_startOver_then_askedFirst_andNoGuestUntilAnswered() = runTest {
        ownedBy(sam)
        unsyncedWorkout()
        val session = samsSessionEnded()

        session.startOver()

        assertIs<SessionState.NeedsSignIn>(session.state.value) // the welcome screens wait for the answer
        assertEquals(
            OwnershipConflict.OtherAccount(unsyncedWorkouts = 1, previousEmail = "sam@example.test"),
            owner.conflict.value,
        )
        assertEquals(1, count("workout"))

        owner.deleteLocal() // [Delete them and continue]
        session.startOver()

        assertEquals(SessionState.Welcome, session.state.value)
        assertNull(owner.conflict.value)
        assertEquals(0, count("workout"))
        assertEquals(0, count("outbox"))
    }

    @Test
    fun given_samsWorkoutsNotBackedUp_when_startOver_thenSignInAsSam_then_sheetGone_andWorkoutsKept() = runTest {
        ownedBy(sam)
        unsyncedWorkout()
        val session = samsSessionEnded()
        session.startOver()

        session.switchToPreviousAccount() // [Sign in as sam@example.test]

        assertEquals(SessionState.NeedsSignIn("sam@example.test", AuthProvider.GOOGLE), session.state.value)
        assertNull(owner.conflict.value)
        assertEquals(1, count("workout"))
        assertEquals("u1", ownerUid())
    }

    // ---- another account (D3) ----

    @Test
    fun given_anotherAccountsUnsyncedWorkouts_when_signIn_then_askedFirst_andNothingIsPushed() = runTest {
        ownedBy(sam)
        unsyncedWorkout()
        signedIn(kim)
        val session = session()
        ownershipDecided()

        session.signOutCheck() // even an explicit backup attempt must not send sam's workout as kim

        assertEquals(emptyList(), server.requests.toList())
        assertEquals(
            OwnershipConflict.OtherAccount(unsyncedWorkouts = 1, previousEmail = "sam@example.test"),
            owner.conflict.value,
        )
        assertEquals("u1", ownerUid())
    }

    @Test
    fun given_anotherAccountsWorkouts_when_signInAsThePreviousAccount_then_kimSignedOut_andSamAsked_dataKept() =
        runTest {
            ownedBy(sam)
            unsyncedWorkout()
            signedIn(kim)
            val session = session()
            ownershipDecided()

            session.switchToPreviousAccount()

            assertEquals(
                SessionState.NeedsSignIn(email = "sam@example.test", provider = AuthProvider.GOOGLE),
                session.state.value,
            )
            assertEquals(1, count("workout"))
            assertEquals("u1", ownerUid())
        }

    @Test
    fun given_anotherAccountsBackedUpWorkouts_when_signIn_then_replacedSilently_andTheNewAccountSyncs() = runTest {
        ownedBy(sam)
        db.workoutQueries.upsertWorkout(workout("w1"))
        signedIn(kim)
        val session = session()
        ownershipDecided()

        session.signOutCheck()

        assertNull(owner.conflict.value)
        assertEquals("u2", ownerUid())
        assertEquals(0, count("workout"))
        assertTrue(server.requests.toList().contains("pull 0"))
    }

    // ---- a local guest's workouts ----

    @Test
    fun given_aLocalGuestsWorkouts_when_itsFirebaseGuestIsCreated_then_theyAreItsOwn_andPushed() = runTest {
        unsyncedWorkout()
        val session = session()
        session.state.first { it == SessionState.Welcome }

        session.getStarted()
        awaitUntil { count("outbox") == 0 }

        assertEquals("guest-1", ownerUid())
        assertEquals(listOf("w1"), server.pushes.single().changes.map { it.decodeRecord().id })
    }

    private val unauthenticated = FakeBackend.errorJson("unauthenticated")
}
