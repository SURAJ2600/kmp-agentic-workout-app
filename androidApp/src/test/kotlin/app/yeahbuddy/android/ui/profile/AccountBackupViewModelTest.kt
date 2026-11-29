// Profile › Account's sync parts (M06). Sign out backs up first: a spinner while SessionStore.signOutCheck() runs, then
// either sign out (all backed up) or the "not backed up" dialog, whose buttons retry, sign out anyway, or cancel. The
// backup line picks "Backing up…", the offline text, "Last backed up …" or nothing from the sync status. MockK fakes
// the shared SessionStore and SyncScheduler (their rules are tested in :shared).
package app.yeahbuddy.android.ui.profile

import app.yeahbuddy.android.sync.NetworkStatus
import app.yeahbuddy.model.account.AuthProvider
import app.yeahbuddy.session.SessionState
import app.yeahbuddy.session.SessionStore
import app.yeahbuddy.session.SignOutCheck
import app.yeahbuddy.sync.SyncScheduler
import app.yeahbuddy.sync.SyncStatus
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Instant

class AccountBackupViewModelTest {

    private val main: TestDispatcher = StandardTestDispatcher()
    private val checks = ArrayDeque<SignOutCheck>()
    private var checkGate: CompletableDeferred<Unit>? = null
    private val sessionState = MutableStateFlow<SessionState>(
        SessionState.Ready(uid = "u1", isGuest = false, email = "sam@example.test", provider = AuthProvider.GOOGLE),
    )
    private val session = mockk<SessionStore>(relaxUnitFun = true) {
        every { state } returns sessionState
        coEvery { signOutCheck() } coAnswers {
            checkGate?.await()
            checks.removeFirst()
        }
        coEvery { finishWorkoutAndCheck() } coAnswers { checks.removeFirst() }
    }
    private val status = MutableStateFlow(SyncStatus())
    private val scheduler = mockk<SyncScheduler> { every { status } returns this@AccountBackupViewModelTest.status }
    private val network = object : NetworkStatus {
        override val online = MutableStateFlow(true)
    }

    private val backedUp = SignOutCheck(unsyncedWorkouts = 0, unsyncedChanges = 0)
    private val twoWorkouts = SignOutCheck(unsyncedWorkouts = 2, unsyncedChanges = 5)

    @BeforeTest
    fun setUp() = Dispatchers.setMain(main)

    @AfterTest
    fun tearDown() = Dispatchers.resetMain()

    private fun viewModel() = AccountBackupViewModel(session, scheduler, network)

    @Test
    fun given_everythingBackedUp_when_signOutConfirmed_then_spinner_thenSignedOut_andIdleAgain() = runTest(main) {
        val viewModel = viewModel()
        checks += backedUp
        checkGate = CompletableDeferred()

        viewModel.onSignOutConfirmed()
        runCurrent()
        assertEquals(SignOutUi.BackingUp, viewModel.signOut.value)
        coVerify(exactly = 0) { session.signOut() }

        checkGate?.complete(Unit)
        runCurrent()
        coVerify(exactly = 1) { session.signOut() }
        assertEquals(SignOutUi.Idle, viewModel.signOut.value)
    }

    @Test
    fun given_aGuest_when_signOutConfirmed_then_signedOutAtOnce_withoutBackupOrSpinner() = runTest(main) {
        sessionState.value =
            SessionState.Ready(uid = "g1", isGuest = true, email = null, provider = AuthProvider.ANONYMOUS)
        checks += backedUp
        val signingOut = CompletableDeferred<Unit>()
        coEvery { session.signOut() } coAnswers { signingOut.await() }
        val viewModel = viewModel()

        viewModel.onSignOutConfirmed()
        runCurrent()

        assertEquals(SignOutUi.Idle, viewModel.signOut.value) // no "Backing up…" while the sign-out runs
        coVerify(exactly = 0) { session.signOutCheck() }
        coVerify(exactly = 1) { session.signOut() }
        signingOut.complete(Unit)
    }

    @Test
    fun given_workoutsNotBackedUp_when_signOutConfirmed_then_dialogWithTheCount_andStillSignedIn() = runTest(main) {
        val viewModel = viewModel()
        checks += twoWorkouts

        viewModel.onSignOutConfirmed()
        runCurrent()

        assertEquals(SignOutUi.NotBackedUp(workouts = 2), viewModel.signOut.value)
        coVerify(exactly = 0) { session.signOut() }
    }

    @Test
    fun given_onlySettingsNotBackedUp_when_signOutConfirmed_then_dialogWithNoWorkouts() = runTest(main) {
        val viewModel = viewModel()
        checks += SignOutCheck(unsyncedWorkouts = 0, unsyncedChanges = 1)

        viewModel.onSignOutConfirmed()
        runCurrent()

        assertEquals(SignOutUi.NotBackedUp(workouts = 0), viewModel.signOut.value)
    }

    @Test
    fun given_aWorkoutInProgress_andAllBackedUp_when_signOutConfirmed_then_warnedFirst_andStillSignedIn() =
        runTest(main) {
            val viewModel = viewModel()
            checks += backedUp.copy(hasActiveWorkout = true)

            viewModel.onSignOutConfirmed()
            runCurrent()

            assertEquals(SignOutUi.WorkoutInProgress, viewModel.signOut.value)
            coVerify(exactly = 0) { session.signOut() }
            coVerify(exactly = 0) { session.finishWorkoutAndCheck() }
        }

    @Test
    fun given_aWorkoutInProgress_andWorkoutsNotBackedUp_when_signOutConfirmed_then_theUnsyncedDialogSaysSo() =
        runTest(main) {
            val viewModel = viewModel()
            checks += twoWorkouts.copy(hasActiveWorkout = true)

            viewModel.onSignOutConfirmed()
            runCurrent()

            assertEquals(SignOutUi.NotBackedUp(workouts = 2, finishesWorkout = true), viewModel.signOut.value)
        }

    @Test
    fun given_workoutWarning_when_finishAndSignOut_andTheBackupWorks_then_finished_thenSignedOut() = runTest(main) {
        val viewModel = viewModel()
        checks += listOf(backedUp.copy(hasActiveWorkout = true), backedUp)
        viewModel.onSignOutConfirmed()
        runCurrent()

        viewModel.onFinishAndSignOut()
        runCurrent()

        coVerify(exactly = 1) { session.finishWorkoutAndCheck() }
        coVerify(exactly = 1) { session.signOut() }
        assertEquals(SignOutUi.Idle, viewModel.signOut.value)
    }

    @Test
    fun given_workoutWarning_when_finishAndSignOut_offline_then_theUnsyncedDialog() = runTest(main) {
        val viewModel = viewModel()
        checks += listOf(backedUp.copy(hasActiveWorkout = true), SignOutCheck(1, 4))
        viewModel.onSignOutConfirmed()
        runCurrent()

        viewModel.onFinishAndSignOut()
        runCurrent()

        assertEquals(SignOutUi.NotBackedUp(workouts = 1), viewModel.signOut.value)
        coVerify(exactly = 0) { session.signOut() }
    }

    @Test
    fun given_workoutWarning_when_cancelled_then_idle_andTheWorkoutGoesOn() = runTest(main) {
        val viewModel = viewModel()
        checks += backedUp.copy(hasActiveWorkout = true)
        viewModel.onSignOutConfirmed()
        runCurrent()

        viewModel.onSignOutCancelled()

        assertEquals(SignOutUi.Idle, viewModel.signOut.value)
        coVerify(exactly = 0) { session.finishWorkoutAndCheck() }
    }

    @Test
    fun given_dialog_when_tryBackupAgainWorks_then_checkedAgain_andSignedOut() = runTest(main) {
        val viewModel = viewModel()
        checks += listOf(twoWorkouts, backedUp)
        viewModel.onSignOutConfirmed()
        runCurrent()

        viewModel.onSignOutConfirmed() // [Try backup again]
        runCurrent()

        coVerify(exactly = 2) { session.signOutCheck() }
        coVerify(exactly = 1) { session.signOut() }
        assertEquals(SignOutUi.Idle, viewModel.signOut.value)
    }

    @Test
    fun given_dialog_when_signOutAndDelete_then_signedOut_withoutAnotherBackup() = runTest(main) {
        val viewModel = viewModel()
        checks += twoWorkouts
        viewModel.onSignOutConfirmed()
        runCurrent()

        viewModel.onSignOutAndDelete()
        runCurrent()

        coVerify(exactly = 1) { session.signOutCheck() }
        coVerify(exactly = 1) { session.signOut() }
        assertEquals(SignOutUi.Idle, viewModel.signOut.value)
    }

    @Test
    fun given_dialog_when_cancelled_then_closed_andStillSignedIn() = runTest(main) {
        val viewModel = viewModel()
        checks += twoWorkouts
        viewModel.onSignOutConfirmed()
        runCurrent()

        viewModel.onSignOutCancelled()
        runCurrent()

        assertEquals(SignOutUi.Idle, viewModel.signOut.value)
        coVerify(exactly = 0) { session.signOut() }
    }

    @Test
    fun given_backupRunning_when_tappedAgain_then_stillOneBackup() = runTest(main) {
        val viewModel = viewModel()
        checks += twoWorkouts
        checkGate = CompletableDeferred()

        viewModel.onSignOutConfirmed()
        runCurrent()
        viewModel.onSignOutConfirmed()
        viewModel.onSignOutAndDelete()
        checkGate?.complete(Unit)
        runCurrent()

        coVerify(exactly = 1) { session.signOutCheck() }
        coVerify(exactly = 0) { session.signOut() }
    }

    @Test
    fun given_syncStatus_when_itChanges_then_theBackupLineFollows() = runTest(main) {
        val viewModel = viewModel()
        backgroundScope.launch { viewModel.backupLine.collect {} } // the screen is showing it
        runCurrent()
        assertEquals(BackupLine.Hidden, viewModel.backupLine.value)

        status.value = SyncStatus(pending = 2, running = true)
        runCurrent()
        assertEquals(BackupLine.BackingUp, viewModel.backupLine.value)

        status.value = SyncStatus(pending = 0, lastSuccessAt = AT)
        runCurrent()
        assertEquals(BackupLine.LastBackedUp(AT), viewModel.backupLine.value)

        status.value = SyncStatus(pending = 1, lastSuccessAt = AT)
        network.online.value = false
        runCurrent()
        assertEquals(BackupLine.Offline, viewModel.backupLine.value)
    }

    @Test
    fun given_eachStatus_when_mapped_then_theRightLine() {
        // never synced, nothing waiting (a new phone): no line
        assertEquals(BackupLine.Hidden, backupLine(SyncStatus(), online = true))
        assertEquals(BackupLine.Hidden, backupLine(SyncStatus(), online = false))
        // a sync is running, online or not
        assertEquals(BackupLine.BackingUp, backupLine(SyncStatus(pending = 1, running = true), online = true))
        // changes wait and there's no network
        assertEquals(BackupLine.Offline, backupLine(SyncStatus(pending = 1), online = false))
        assertEquals(BackupLine.Offline, backupLine(SyncStatus(pending = 1, lastSuccessAt = AT), online = false))
        // offline with nothing waiting: everything is backed up
        assertEquals(BackupLine.LastBackedUp(AT), backupLine(SyncStatus(lastSuccessAt = AT), online = false))
        // online, a change waits for its 5 s: still the last backup
        assertEquals(
            BackupLine.LastBackedUp(AT),
            backupLine(SyncStatus(pending = 1, lastSuccessAt = AT), online = true),
        )
    }

    private companion object {
        val AT = Instant.parse("2026-11-24T09:55:00Z")
    }
}
