// M06: the bridge between the session and sync. SessionStore calls it after every POST /v1/me that went through,
// when the local guest gets its Firebase guest, and on sign-out / a session that ended; it hands each moment to
// LocalDataOwner, which decides whether this account may sync (SyncScheduler starts and stops with that). It also
// gives the session what sign-out needs: one backup attempt, what would be lost, and the wipe.
package app.yeahbuddy.sync

import app.yeahbuddy.model.account.AuthProvider
import app.yeahbuddy.model.account.MeResponse
import app.yeahbuddy.session.LocalTrainingData
import app.yeahbuddy.session.PreviousAccount
import app.yeahbuddy.session.SessionSyncHook
import app.yeahbuddy.session.SignOutCheck

class SyncSessionHook(private val owner: LocalDataOwner, private val scheduler: SyncScheduler) :
    SessionSyncHook,
    LocalTrainingData {

    override suspend fun afterSync(uid: String, me: MeResponse) {
        if (me.created) owner.repushIfSyncedBefore(uid) // M17: a purged guest is back; upload everything again
        val provider = me.user.authProvider
        owner.onSessionReady(SessionUser(uid, provider == AuthProvider.ANONYMOUS, me.user.email, provider))
    }

    override suspend fun onGuestCreated(uid: String) = owner.onGuestCreated(uid)

    override suspend fun onUserForgotten() = owner.onSessionEnded()

    override suspend fun signOutCheck(): SignOutCheck {
        scheduler.syncNow() // whatever happened (offline, say), the counts below tell the truth
        return owner.unsynced()
    }

    override suspend fun clear() = owner.wipe()

    override suspend fun clearIfOwnedBy(uid: String) = owner.wipeIfOwnedBy(uid)

    override suspend fun previousAccount(): PreviousAccount? = owner.previousAccount()

    override suspend fun releaseForStartOver() = owner.releaseForStartOver()

    override suspend fun <T> whileSyncPaused(block: suspend () -> T): T = owner.whileSyncPaused(block)
}
