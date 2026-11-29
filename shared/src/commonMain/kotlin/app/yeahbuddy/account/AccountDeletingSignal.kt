// M17: any request the server answered 401 `account_deleting` (the account is in its 30-day deletion grace period).
// ApiClient reports it; SessionStore listens and ends the session to Welcome with the notice. A plain signal object
// so the client doesn't depend on the session (SessionStore → AccountRepository → ApiClient would be a cycle).
package app.yeahbuddy.account

import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow

class AccountDeletingSignal {
    private val _events =
        MutableSharedFlow<Unit>(extraBufferCapacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    val events: SharedFlow<Unit> = _events

    fun report() {
        _events.tryEmit(Unit)
    }
}
