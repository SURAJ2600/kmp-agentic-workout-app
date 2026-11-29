// M06: whose workouts are on this phone, for the root screen. When an account signs in on a phone holding someone
// else's workouts, the shared LocalDataOwner pauses sync and asks (the ownership sheet):
// - a guest's workouts (D2): [Add to account] / [Delete from this phone];
// - another account's workouts that aren't backed up (D3): [Sign in as a@x.com] / [Delete them and continue]; also
//   asked over "Please sign in again" when "Start over" would leave them to the next guest.
// [Sign in as …] signs out and opens "Please sign in again" for that account, titled "Sign in as a@x.com to back up
// your workouts" (signInToBackUp) until the user leaves that screen.
package app.yeahbuddy.android.ui.root

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.yeahbuddy.session.SessionState
import app.yeahbuddy.session.SessionStore
import app.yeahbuddy.sync.LocalDataOwner
import app.yeahbuddy.sync.OwnershipConflict
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

class OwnershipViewModel(private val owner: LocalDataOwner, private val session: SessionStore) : ViewModel() {
    /** Non-null → the sheet; it can't be dismissed (sync waits for the answer). */
    val conflict: StateFlow<OwnershipConflict?> = owner.conflict

    private val _busy = MutableStateFlow(false)

    /** A button is working (copying or deleting the workouts): the buttons are disabled. */
    val busy: StateFlow<Boolean> = _busy.asStateFlow()

    private val _signInToBackUp = MutableStateFlow(false)

    /** "Please sign in again" was opened by [Sign in as …]: it says why. */
    val signInToBackUp: StateFlow<Boolean> = _signInToBackUp.asStateFlow()

    init {
        viewModelScope.launch {
            session.state.collect { if (it !is SessionState.NeedsSignIn) _signInToBackUp.value = false }
        }
    }

    fun onAddToAccount() = whileBusy { owner.addToAccount() }

    /** After "Start over" asked (no one signed in), the welcome screens open once the workouts are gone. */
    fun onDeleteLocal() = whileBusy {
        owner.deleteLocal()
        session.startOver() // does nothing unless "Please sign in again" is showing
    }

    fun onSignInAsPrevious() = whileBusy {
        _signInToBackUp.value = true // before the state changes, so the screen opens with the right title
        session.switchToPreviousAccount()
        if (session.state.value !is SessionState.NeedsSignIn) _signInToBackUp.value = false // nobody to sign in as
    }

    private fun whileBusy(block: suspend () -> Unit) {
        if (_busy.value) return
        _busy.value = true
        viewModelScope.launch {
            try {
                block()
            } finally {
                _busy.value = false
            }
        }
    }
}

/** The ownership sheet's buttons. */
class OwnershipActions(
    val onAddToAccount: () -> Unit,
    val onDeleteLocal: () -> Unit,
    val onSignInAsPrevious: () -> Unit,
)
