// M06: what the session needs from the workout data on this phone, without knowing the sync code. The sync side
// (SyncSessionHook) implements it; builds and tests without sync use NoLocalTrainingData.
package app.yeahbuddy.session

/** What a sign-out would lose: changes that are only on this phone. */
data class SignOutCheck(
    /** Workouts (not deleted) with a change the server doesn't have yet: "2 workouts aren't backed up yet." */
    val unsyncedWorkouts: Int,
    /** Every unsent change, settings and records included. */
    val unsyncedChanges: Int,
    /** A workout is being logged: signing out finishes it first ("You have a workout in progress."). */
    val hasActiveWorkout: Boolean = false,
) {
    val backedUp: Boolean get() = unsyncedChanges == 0
}

/** The account that owns this phone's workouts, for "Sign in as a@x.com". */
data class PreviousAccount(val email: String?, val provider: String)

interface LocalTrainingData {
    /** Tries one backup now, then counts what is still only on this phone. */
    suspend fun signOutCheck(): SignOutCheck

    /** Sign-out: removes every workout row from this phone (D1). */
    suspend fun clear()

    /** M17: [uid]'s account is being deleted: its workouts on this phone go; anyone else's (a guest's) stay. */
    suspend fun clearIfOwnedBy(uid: String) {}

    /** The account the workouts on this phone belong to, when it isn't the one signed in now. */
    suspend fun previousAccount(): PreviousAccount?

    /**
     * "Start over" after the server ended an account's session: true = the welcome screens may open (its workouts
     * were all backed up and are gone, or weren't its own); false = the ownership sheet asks first (D3).
     */
    suspend fun releaseForStartOver(): Boolean

    /**
     * Runs [block] (a sign-in that can change who Firebase is signed in as) once no sync run is going, and keeps every
     * run out until it is done: no request may be in flight while the token switches to another account.
     */
    suspend fun <T> whileSyncPaused(block: suspend () -> T): T
}

object NoLocalTrainingData : LocalTrainingData {
    override suspend fun signOutCheck() = SignOutCheck(unsyncedWorkouts = 0, unsyncedChanges = 0)

    override suspend fun clear() = Unit

    override suspend fun previousAccount(): PreviousAccount? = null

    override suspend fun releaseForStartOver() = true

    override suspend fun <T> whileSyncPaused(block: suspend () -> T): T = block()
}

/** The workout being logged right now (ActiveWorkoutStore), for sign-out. */
interface OpenWorkout {
    suspend fun isOpen(): Boolean

    /** Finishes it the normal way (end time, calories; nothing logged → thrown away), without the summary screen. */
    suspend fun finishForSignOut()
}

object NoOpenWorkout : OpenWorkout {
    override suspend fun isOpen() = false

    override suspend fun finishForSignOut() = Unit
}
