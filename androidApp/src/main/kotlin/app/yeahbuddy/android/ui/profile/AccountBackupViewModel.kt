// M06, Profile › Account: the "Last backed up …" line and signing out without losing workouts (D1). After the user
// confirms Sign out, the shared SessionStore tries one backup (a spinner, "Backing up…") and says what is still only
// on this phone: nothing → sign out (which also removes the workouts from this phone; they come back on sign-in);
// otherwise the "2 workouts aren't backed up yet" dialog: [Try backup again] / [Sign out and delete] / [Cancel].
// A workout in progress is never ended silently: "You have a workout in progress." [Finish and sign out] / [Cancel]
// (when something isn't backed up either, that dialog wins and says the workout will be finished first).
// A guest can't sign in again, so nothing is backed up: the "Sign out?" warning was enough, it signs out at once.
package app.yeahbuddy.android.ui.profile

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.yeahbuddy.android.sync.NetworkStatus
import app.yeahbuddy.session.SessionState
import app.yeahbuddy.session.SessionStore
import app.yeahbuddy.sync.SyncScheduler
import app.yeahbuddy.sync.SyncStatus
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlin.time.Instant

/** Where signing out is. */
sealed interface SignOutUi {
    data object Idle : SignOutUi

    /** The one backup attempt is running: "Backing up…" instead of the Sign out button. */
    data object BackingUp : SignOutUi

    /**
     * Something is only on this phone: the dialog. [workouts] == 0 → only settings or records ("Some changes…").
     * [finishesWorkout]: a workout is in progress, and the body adds "Your workout in progress will be finished first."
     */
    data class NotBackedUp(val workouts: Int, val finishesWorkout: Boolean = false) : SignOutUi

    /** Everything is backed up but a workout is being logged: "You have a workout in progress." */
    data object WorkoutInProgress : SignOutUi
}

/** The "Last backed up …" line under the account. */
sealed interface BackupLine {
    /** Never backed up and nothing waiting (a new phone), or waiting while online (it is about to go). */
    data object Hidden : BackupLine

    data object BackingUp : BackupLine

    /** Changes are waiting and the phone is offline. */
    data object Offline : BackupLine

    data class LastBackedUp(val at: Instant) : BackupLine
}

/** Which line to show for the sync [status] while [online]. */
internal fun backupLine(status: SyncStatus, online: Boolean): BackupLine = when {
    status.running -> BackupLine.BackingUp
    status.pending > 0 && !online -> BackupLine.Offline
    else -> status.lastSuccessAt?.let(BackupLine::LastBackedUp) ?: BackupLine.Hidden
}

class AccountBackupViewModel(private val session: SessionStore, scheduler: SyncScheduler, network: NetworkStatus) :
    ViewModel() {

    val backupLine: StateFlow<BackupLine> = combine(scheduler.status, network.online, ::backupLine)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), BackupLine.Hidden)

    private val _signOut = MutableStateFlow<SignOutUi>(SignOutUi.Idle)
    val signOut: StateFlow<SignOutUi> = _signOut.asStateFlow()

    private var running: Job? = null

    /** Sign out was confirmed, or [Try backup again]: back up once, then sign out or show what would be lost. */
    fun onSignOutConfirmed() = launchOnce {
        if ((session.state.value as? SessionState.Ready)?.isGuest == true) return@launchOnce signOutNow()
        _signOut.value = SignOutUi.BackingUp
        val check = session.signOutCheck()
        when {
            !check.backedUp -> _signOut.value = SignOutUi.NotBackedUp(check.unsyncedWorkouts, check.hasActiveWorkout)
            check.hasActiveWorkout -> _signOut.value = SignOutUi.WorkoutInProgress
            else -> signOutNow()
        }
    }

    /** [Finish and sign out]: finish the workout, back up once more, then sign out or show what would be lost. */
    fun onFinishAndSignOut() = launchOnce {
        _signOut.value = SignOutUi.BackingUp
        val check = session.finishWorkoutAndCheck()
        if (check.backedUp) signOutNow() else _signOut.value = SignOutUi.NotBackedUp(check.unsyncedWorkouts)
    }

    /** [Sign out and delete]: the user accepts losing what isn't backed up (a workout in progress ends first). */
    fun onSignOutAndDelete() = launchOnce {
        _signOut.value = SignOutUi.Idle
        signOutNow()
    }

    /** [Cancel] on either dialog: stay signed in; the workouts keep syncing, a workout in progress goes on. */
    fun onSignOutCancelled() {
        _signOut.value = SignOutUi.Idle
    }

    private suspend fun signOutNow() {
        session.signOut()
        _signOut.value = SignOutUi.Idle // this ViewModel outlives the account: the next one starts clean
    }

    // A double tap must not run two backups or two sign-outs.
    private fun launchOnce(block: suspend () -> Unit) {
        if (running?.isActive == true) return
        running = viewModelScope.launch { block() }
    }

    private companion object {
        const val STOP_TIMEOUT_MS = 5_000L
    }
}
