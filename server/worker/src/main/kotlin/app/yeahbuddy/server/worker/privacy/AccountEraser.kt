// Systems OUTSIDE our database that hold the account. The hard delete erases them FIRST (plan M17 §3b, C4): if one
// fails, nothing in our database has changed yet and the request is retried on the next run. An eraser must be
// idempotent: "already gone" counts as success. Now: Firebase Auth. Later: RevenueCat (M08), PostHog (M18).
package app.yeahbuddy.server.worker.privacy

import com.google.firebase.auth.AuthErrorCode
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseAuthException

interface AccountEraser {
    /** Short id for logs, e.g. `firebase`. */
    val name: String

    /** Removes [uid] from this system (blocking). Throws when it could not; returns normally if it is already gone. */
    fun erase(uid: String)
}

/** Deletes the Firebase Auth user (the Auth emulator locally). */
class FirebaseAccountEraser(private val auth: FirebaseAuth) : AccountEraser {
    override val name = "firebase"

    override fun erase(uid: String) {
        try {
            auth.deleteUser(uid)
        } catch (e: FirebaseAuthException) {
            if (e.authErrorCode != AuthErrorCode.USER_NOT_FOUND) throw e
        }
    }
}
