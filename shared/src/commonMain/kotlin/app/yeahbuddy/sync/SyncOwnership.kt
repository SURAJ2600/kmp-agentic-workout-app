// Whose workout data is on this phone, and may it go to the signed-in account? One phone database belongs to one
// account at a time (sync_state.owner_uid). Without this check, the first account to sign in would upload whatever
// the phone holds, so person A's workouts could end up in person B's account (docs/plans/M06-sync.md §9, C7).
package app.yeahbuddy.sync

/** What [SyncOwnership.canSync] decided. */
enum class SyncPermission {
    /** The data is this account's: sync. */
    ALLOWED,

    /** Nobody owns the data yet and this account may take it: set the owner to the uid first, then sync. */
    ADOPT,

    /** Someone else's data (or nobody is signed in): never push or pull. The session flow decides what happens. */
    DENIED,
}

object SyncOwnership {

    /**
     * May the data owned by [owner] sync to [uid]?
     * - the same account → [SyncPermission.ALLOWED];
     * - no owner yet → [SyncPermission.ADOPT] only for a guest [uid] (its own local guest's data, like
     *   ProfileRepository's `ownedBy`) or once for M05 data from before sync ([legacyUnowned]);
     * - anything else → [SyncPermission.DENIED]. An account signing in on a phone with unowned data must first go
     *   through "Add to account" (step 6), which sets the owner itself.
     */
    fun canSync(owner: String?, legacyUnowned: Boolean, uid: String?, isGuest: Boolean): SyncPermission = when {
        uid == null -> SyncPermission.DENIED
        owner == uid -> SyncPermission.ALLOWED
        owner == null && (isGuest || legacyUnowned) -> SyncPermission.ADOPT
        else -> SyncPermission.DENIED
    }
}
