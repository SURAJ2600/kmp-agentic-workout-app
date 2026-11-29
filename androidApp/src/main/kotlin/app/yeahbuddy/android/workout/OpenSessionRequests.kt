// "Open the session" requests from outside Compose: tapping the rest notification starts (or brings back)
// MainActivity with EXTRA_OPEN_SESSION; the activity calls request(), and ActiveWorkoutRoute expands the session as
// soon as a workout is loaded, then consume()s it. A StateFlow (not an event) so a request made before the screen
// is composed — a cold start from the notification — is still there when it is. Koin single (one per app).
package app.yeahbuddy.android.workout

import android.content.Intent
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

class OpenSessionRequests {
    private val _pending = MutableStateFlow(false)
    val pending: StateFlow<Boolean> = _pending.asStateFlow()

    fun request() {
        _pending.value = true
    }

    fun consume() {
        _pending.value = false
    }

    /** Takes the request out of [intent] (so a rotation or a later resume doesn't open the session again). */
    fun handle(intent: Intent?) {
        if (intent?.getBooleanExtra(EXTRA_OPEN_SESSION, false) == true) {
            intent.removeExtra(EXTRA_OPEN_SESSION)
            request()
        }
    }

    companion object {
        const val EXTRA_OPEN_SESSION = "app.yeahbuddy.OPEN_SESSION"
    }
}
