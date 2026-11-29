// M04: lets other app-wide parts follow the session without SessionStore knowing them (the profile upload today,
// the workout sync later). SessionStore takes a list of hooks; Koin hands in the real ones.
package app.yeahbuddy.session

import app.yeahbuddy.model.account.MeResponse

interface SessionSyncHook {
    /**
     * After a POST /v1/me for [uid] went through and the queued consents were sent: the server has the user, so
     * pending uploads for it can go now. Runs inside the session's lock: never call back into SessionStore, and
     * return quickly (start uploads in the background) so a slow network never holds up a sign-out or sign-in.
     */
    suspend fun afterSync(uid: String, me: MeResponse)

    /**
     * The local guest's Firebase guest was just created as [uid] (before the session shows it): what the guest saved
     * offline is this account's. Runs inside the session's lock: never call back into SessionStore.
     */
    suspend fun onGuestCreated(uid: String) {}

    /** After sign-out (or a session the server ended) wiped the user's local values: forget in-memory copies. */
    suspend fun onUserForgotten() {}
}
