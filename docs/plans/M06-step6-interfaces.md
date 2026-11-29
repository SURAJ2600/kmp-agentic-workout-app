# M06 step 6 — shared interfaces for the Android (7) and iOS (8) lanes

Published before step 6 is built so both app lanes can start. Names and meanings are fixed; bodies may still
change. Everything is in `:shared` (`app.yeahbuddy.*`). Copy comes from D1–D3 in `M06-sync.md` §11.

## platform/ — the apps implement these (no-op defaults are bound in `SharedModule`)

```kotlin
package app.yeahbuddy.platform

/** Is the phone online? Android: ConnectivityManager callback; iOS: NWPathMonitor. */
interface Connectivity {
    /** Start watching (called once). Call [onChange] with the current state at once, then on every change (any thread). */
    fun watch(onChange: (online: Boolean) -> Unit)
}

/** Default: always online (sync then just fails and backs off when it isn't). */
object AssumeOnline : Connectivity

/** Platform background scheduling; each job ends by calling SyncScheduler.syncInBackground(). */
interface BackgroundSync {
    /** A change was saved. Android: unique one-time work "sync" (CONNECTED, 10 s delay, REPLACE). iOS: nothing. */
    fun scheduleSoon()

    /** A workout was finished. Android: expedited one-time work. iOS: beginBackgroundTask (~30 s) around the sync. */
    fun scheduleNow()

    /** An owner may sync. Android: PeriodicWork 12 h (CONNECTED, battery not low). iOS: BGAppRefreshTask
     *  `app.yeahbuddy.sync`, earliest 4 h (also re-schedule on every run and when the app goes to background). */
    fun schedulePeriodic()

    /** Signed out / sync not allowed: cancel every scheduled sync job. */
    fun cancelAll()
}

/** Default: nothing scheduled (in-app triggers only). */
object NoBackgroundSync : BackgroundSync
```

Android binds its own in a module after `sharedModules(...)` (a later definition wins), like `RestAlarm`.
iOS passes Swift objects to a new `setUpKoin(env:auth:idp:restAlarm:connectivity:backgroundSync:)` overload.

## sync/SyncScheduler — one app-wide instance (Koin single)

```kotlin
package app.yeahbuddy.sync

data class SyncStatus(
    val pending: Long = 0,            // outbox entries not yet on the server
    val lastSuccessAt: Instant? = null, // for a later "Last backed up …" line (G6)
    val running: Boolean = false,
)

enum class BackgroundSyncResult { SUCCESS, RETRY } // WorkManager Result.success()/retry(); iOS setTaskCompleted(success:)

class SyncScheduler {
    val status: StateFlow<SyncStatus>

    /** App came to the front. Android: ProcessLifecycleOwner ON_START. iOS: scenePhase == .active. */
    fun onForeground()

    /** Ask for a sync: immediate = now (finish), else 5 s after the last change. */
    fun requestSync(immediate: Boolean)

    /** For the background jobs: waits briefly for the session, runs one sync.
     *  NotAllowed / NeedsSession / no session → SUCCESS (no retry, nothing pushed); Failed / RateLimited → RETRY. */
    suspend fun syncInBackground(): BackgroundSyncResult
}
```

`IosDependencies.syncScheduler()` and `IosDependencies.localDataOwner()` return the app-wide instances.

## sync/LocalDataOwner — whose workouts are on this phone (Koin single)

```kotlin
sealed interface OwnershipConflict {
    /** D2: workouts made as a guest (or before signing in) and an account signed in.
     *  Copy: "Add {workouts} workouts from this phone to {accountEmail}?"  [Add to account] [Delete from this phone] */
    data class GuestData(val workouts: Int, val accountEmail: String?) : OwnershipConflict

    /** D3: another account's workouts that aren't backed up.
     *  Copy: "{unsyncedWorkouts} workouts from {previousEmail} aren't backed up."
     *  [Sign in as {previousEmail}] [Delete them and continue] */
    data class OtherAccount(val unsyncedWorkouts: Int, val previousEmail: String?) : OwnershipConflict
}

class LocalDataOwner {
    /** Non-null → show the ownership sheet (not dismissable: sync is paused until the user picks). */
    val conflict: StateFlow<OwnershipConflict?>

    /** [Add to account]: copy every local row under new ids into the signed-in account, then sync. */
    suspend fun addToAccount()

    /** [Delete from this phone] / [Delete them and continue]: wipe the local workouts, then sync this account. */
    suspend fun deleteLocal()
}
```

## session/SessionStore — additions

```kotlin
data class SignOutCheck(val unsyncedWorkouts: Int, val unsyncedChanges: Int) {
    val backedUp: Boolean // unsyncedChanges == 0
}

/** Tap "Sign out": tries one backup now, then says what is still only on this phone. Show a spinner meanwhile. */
suspend fun signOutCheck(): SignOutCheck

/** Signs out AND removes this phone's workouts (D1). Call when signOutCheck().backedUp, or on [Sign out and delete]. */
suspend fun signOut()

/** OtherAccount sheet's [Sign in as a@x.com]: signs the current user out keeping the workouts, and shows
 *  NeedsSignIn(previousEmail, previousProvider) so "Please sign in again" opens Sign in prefilled. */
suspend fun switchToPreviousAccount()
```

D1 sign-out dialog (only when `!backedUp`): "**{unsyncedWorkouts} workouts aren't backed up yet.** Signing out deletes
them from this phone." [Try backup again] → `signOutCheck()` again · [Sign out and delete] → `signOut()` · [Cancel].
When `unsyncedWorkouts == 0` but `unsyncedChanges > 0` (only settings/records pending) use "Some changes aren't backed
up yet." (copy to confirm with the owner).

`auth/AuthStore` switch prompt copy: "That account already exists. Switch to it? You can add this phone's workouts next."

## testing/TestIds — new ids

| Constant | Value | Where |
|---|---|---|
| `SIGN_OUT_UNSYNCED_DIALOG` | `sign_out_unsynced_dialog` | D1 dialog container |
| `SIGN_OUT_RETRY_BACKUP` | `sign_out_retry_backup` | [Try backup again] |
| `SIGN_OUT_DELETE` | `sign_out_delete` | [Sign out and delete] |
| `SIGN_OUT_CANCEL` | `sign_out_cancel` | [Cancel] |
| `SIGN_OUT_PROGRESS` | `sign_out_progress` | spinner while `signOutCheck()` runs |
| `OWNERSHIP_SHEET` | `ownership_sheet` | D2/D3 sheet container |
| `OWNERSHIP_ADD_TO_ACCOUNT` | `ownership_add_to_account` | D2 [Add to account] |
| `OWNERSHIP_DELETE_LOCAL` | `ownership_delete_local` | D2 [Delete from this phone] / D3 [Delete them and continue] |
| `OWNERSHIP_SIGN_IN_PREVIOUS` | `ownership_sign_in_previous` | D3 [Sign in as a@x.com] |
| `ACCOUNT_LAST_BACKUP` | `account_last_backup` | Profile › Account "Last backed up …" line (G6) |

## Final copy (the owner, 2026-11-24) — Android and iOS use exactly this
- Sign-out dialog, workouts unsynced: title "{n} workouts aren't backed up yet." (n = 1 → "1 workout isn't backed up yet."); body "Signing out deletes them from this phone."; buttons [Try backup again] [Sign out and delete] [Cancel]. Spinner "Backing up…" while `signOutCheck()` runs.
- Sign-out dialog, 0 workouts but other changes: title "Some changes aren't backed up yet."; same body and buttons.
- Guest → existing account sheet: "Add {n} workouts from this phone to {email}?" (1 → "workout") [Add to account] [Delete from this phone].
- Other account's unsynced data: "{n} workouts from {previousEmail} aren't backed up." [Sign in as {previousEmail}] [Delete them and continue].
- [Sign in as …] reuses the "Please sign in again" screen, email prefilled, title "Sign in as {email} to back up your workouts".
- Switch prompt: "That account already exists. Switch to it? You can add this phone's workouts next."
- Profile › Account backup line (ACCOUNT_LAST_BACKUP): "Last backed up {relative time}" · while syncing "Backing up…" · pending + offline "Not backed up yet — you're offline" · never synced and nothing pending: hide the line.

### Edge cases and guest sign-out (the owner, 2026-11-25)
- Guest sign-out: no backup attempt, no "Backing up…" spinner, no "not backed up" dialog. The guest warning "Sign out?" → [Sign out] → signed out, and this phone's training data is wiped (a guest can't sign in again). Shared `SessionStore.signOutCheck()` never backs up for a guest; both apps skip the check for a guest.
- Other account's unsynced data, 1 workout: "1 workout from {email} isn’t backed up."
- Other account's unsynced data, 0 workouts (only settings or records): "Some changes from {email} aren’t backed up."
- Other account with no email known: "another account" stands in for {email}; the button is [Sign in to that account].
- Guest → account sheet, 0 workouts (only settings or records): "Add this phone’s data to {email}?"
- Guest → account sheet with no email known: "your account" stands in for {email} — "Add {n} workouts from this phone to your account?" (1 → "workout"), 0 workouts → "Add this phone’s data to your account?"
- Backup line under one minute (or a phone clock that moved back): "Last backed up just now" (overrides the system's "now" / "59 seconds ago").
- Apostrophes in the apps are curly (’).

### Sign-out during a workout (the owner, 2026-11-25)
- `SignOutCheck.hasActiveWorkout`; account with a workout in progress and everything backed up: title "You have a workout in progress." body "Signing out will finish it and save what you’ve logged." buttons [Finish and sign out] (`SIGN_OUT_FINISH_WORKOUT` = `sign_out_finish_workout`, dialog `SIGN_OUT_WORKOUT_DIALOG` = `sign_out_workout_dialog`) [Cancel] (`SIGN_OUT_CANCEL`).
- [Finish and sign out] → `SessionStore.finishWorkoutAndCheck()`: the normal finish (end time, calories), one backup, then D1 (backed up → `signOut()`, else the not-backed-up dialog). `signOut()` itself finishes a workout still open first.
- Workout in progress AND something not backed up: the not-backed-up dialog wins; its body gets the extra line "Your workout in progress will be finished first."
- Guests: unchanged — no backup, no extra dialog; the existing guest warning already says the workouts on this phone will be lost.
