// M06: whose workouts are on this phone, and what happens when someone else signs in. One phone database belongs to
// one account at a time (sync_state.owner_uid); sync only runs for that account. When a session is ready:
// - it is the owner (or nobody owns the data yet and this account may take it: its own guest's, or M05's) → sync;
// - the phone holds no workout data at all → this account owns it now → sync;
// - another account's data, all backed up → replace it silently (it comes back when that account signs in) (D3);
// - another account's data that isn't backed up → ask: [Sign in as a@x.com] / [Delete them and continue] (D3);
// - a guest's data (or data from before signing in) and an account → ask: [Add to account] / [Delete] (D2).
// Until the user answers, nothing syncs. Without this, B signing in would upload A's workouts into B's account.
package app.yeahbuddy.sync

import app.cash.sqldelight.Query
import app.yeahbuddy.core.IdGenerator
import app.yeahbuddy.db.Sync_state
import app.yeahbuddy.db.YeahBuddyDatabase
import app.yeahbuddy.model.account.AuthProvider
import app.yeahbuddy.model.sync.SyncEntity
import app.yeahbuddy.security.SecureKeys
import app.yeahbuddy.security.SecureStore
import app.yeahbuddy.session.PreviousAccount
import app.yeahbuddy.session.SignOutCheck
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlin.time.Clock

/** The account allowed to sync this phone's data right now. */
data class SyncAccount(val uid: String, val isGuest: Boolean)

/** Who the session says is signed in. */
data class SessionUser(val uid: String, val isGuest: Boolean, val email: String?, val provider: String)

/** Show the ownership sheet: sync is paused until the user picks a button. */
sealed interface OwnershipConflict {
    /**
     * D2: workouts made as a guest (or before signing in), and an account signed in. "Add [workouts] workouts from
     * this phone to [accountEmail]?" [Add to account] → [LocalDataOwner.addToAccount], [Delete from this phone] →
     * [LocalDataOwner.deleteLocal].
     */
    data class GuestData(val workouts: Int, val accountEmail: String?) : OwnershipConflict

    /**
     * D3: another account's workouts that aren't backed up. "[unsyncedWorkouts] workouts from [previousEmail] aren't
     * backed up." [Sign in as …] → SessionStore.switchToPreviousAccount, [Delete them and continue] →
     * [LocalDataOwner.deleteLocal].
     */
    data class OtherAccount(val unsyncedWorkouts: Int, val previousEmail: String?) : OwnershipConflict
}

/** What [OwnershipRule.decide] says to do when a session is ready. */
internal enum class OwnershipDecision { SYNC, CLAIM, REPLACE, ASK_GUEST_DATA, ASK_OTHER_ACCOUNT }

/** The account last seen owning the data: tells a guest's data (D2) from another account's (D3). */
@Serializable
internal data class OwnerProfile(val uid: String, val provider: String, val email: String? = null) {
    val isAccount: Boolean get() = provider != AuthProvider.ANONYMOUS
}

internal object OwnershipRule {
    /** [previous] must be the profile of `state.owner_uid` (or null when unknown). */
    fun decide(
        state: Sync_state,
        user: SessionUser,
        hasData: Boolean,
        unsyncedChanges: Long,
        previous: OwnerProfile?,
    ): OwnershipDecision {
        val permission = SyncOwnership.canSync(state.owner_uid, state.legacy_unowned, user.uid, user.isGuest)
        val otherAccount = state.owner_uid != null && previous?.isAccount == true
        return when {
            permission == SyncPermission.ALLOWED -> OwnershipDecision.SYNC
            permission == SyncPermission.ADOPT -> OwnershipDecision.CLAIM
            !hasData -> OwnershipDecision.REPLACE
            otherAccount && unsyncedChanges == 0L -> OwnershipDecision.REPLACE
            otherAccount -> OwnershipDecision.ASK_OTHER_ACCOUNT
            else -> OwnershipDecision.ASK_GUEST_DATA
        }
    }
}

@Suppress("TooManyFunctions") // one function per ownership moment; the SQL steps are private
class LocalDataOwner(
    private val db: YeahBuddyDatabase,
    private val secureStore: SecureStore,
    private val ids: IdGenerator,
    private val clock: Clock,
    private val gate: SyncGate,
    private val io: CoroutineDispatcher = Dispatchers.IO,
) {
    private val sync = db.syncQueries
    private val training = db.trainingQueries
    private val lock = Mutex() // one ownership change at a time
    private var session: SessionUser? = null

    private val _conflict = MutableStateFlow<OwnershipConflict?>(null)

    /** Non-null → show the ownership sheet (it can't be dismissed: sync waits for the answer). */
    val conflict: StateFlow<OwnershipConflict?> = _conflict.asStateFlow()

    private val _syncAccount = MutableStateFlow<SyncAccount?>(null)

    /** The account allowed to sync now; SyncScheduler runs only while this is set. */
    val syncAccount: StateFlow<SyncAccount?> = _syncAccount.asStateFlow()

    /** The local guest just got its Firebase guest [uid]: what it logged offline is that guest's. */
    suspend fun onGuestCreated(uid: String) = lock.withLock {
        val adopted = change {
            val state = sync.state().executeAsOne()
            val permission = SyncOwnership.canSync(state.owner_uid, state.legacy_unowned, uid, isGuest = true)
            (permission == SyncPermission.ADOPT).also { if (it) sync.setOwner(uid) }
        }
        if (adopted) saveProfile(OwnerProfile(uid, AuthProvider.ANONYMOUS))
    }

    /** The server knows [user] (after POST /v1/me): may it sync this phone's data, or must the user decide? */
    suspend fun onSessionReady(user: SessionUser) = lock.withLock {
        session = user
        val stored = readProfile()
        var previous: OwnerProfile? = null
        val decision = change {
            val state = sync.state().executeAsOne()
            previous = stored?.takeIf { it.uid == state.owner_uid }
            val hasData = sync.hasLocalData().executeAsOne()
            val unsynced = training.countOutbox().executeAsOne()
            OwnershipRule.decide(state, user, hasData, unsynced, previous).also { apply(it, user.uid) }
        }
        when (decision) {
            OwnershipDecision.ASK_GUEST_DATA, OwnershipDecision.ASK_OTHER_ACCOUNT -> ask(decision, user, previous)
            else -> own(user)
        }
    }

    /** Signed out, or the session ended: nobody syncs until the next session is ready. */
    fun onSessionEnded() {
        session = null
        _syncAccount.value = null
        _conflict.value = null
    }

    /**
     * A sign-in that can switch Firebase to another account: waits for a running sync, keeps the next one out until
     * [block] is done. Afterwards SyncEngine refuses every run until this owner check has seen the new session.
     */
    suspend fun <T> whileSyncPaused(block: suspend () -> T): T = gate.exclusive { block() }

    /**
     * "Start over" on "Please sign in again" (D3, with nobody signing in next): the ended account's workouts must not
     * reach the next local guest. All backed up → removed now (the workout in progress too) and true; not backed up
     * → the D3 sheet and false (the welcome screens wait for the answer). A guest's or unknown owner's data stays.
     */
    suspend fun releaseForStartOver(): Boolean = lock.withLock {
        val stored = readProfile()
        val ask = change {
            val owner = sync.state().executeAsOne().owner_uid
            val previous = stored?.takeIf { it.uid == owner && it.isAccount }
            when {
                previous == null -> null
                training.countOutbox().executeAsOne() == 0L -> false.also { sync.wipe() }
                else -> true
            }
        }
        when (ask) {
            true -> {
                _conflict.value = OwnershipConflict.OtherAccount(unsyncedWorkouts(), stored?.email)
                false
            }

            false -> {
                secureStore.delete(SecureKeys.SYNC_OWNER)
                true
            }

            null -> true
        }
    }

    /** D2 [Add to account]: every local row is copied under a new id into the signed-in account, then synced. */
    suspend fun addToAccount() = lock.withLock {
        val user = session?.takeIf { _conflict.value is OwnershipConflict.GuestData } ?: return@withLock
        change { db.transaction { copyIntoAccount(user.uid) } }
        own(user)
    }

    /** D2 [Delete from this phone] / D3 [Delete them and continue]: wipe the workouts, then sync this account. */
    // With no session (the sheet came from "Start over"), the phone belongs to nobody afterwards.
    suspend fun deleteLocal() = lock.withLock {
        val user = session ?: return@withLock wipeLocked()
        change { db.transaction { replaceWith(user.uid) } }
        own(user)
    }

    /** Sign-out (D1): every workout row, unsent change and the running session go; the phone belongs to nobody. */
    suspend fun wipe() = lock.withLock { wipeLocked() }

    /** M17: [uid]'s account is being deleted: its workouts go; a guest's or another account's stay. */
    suspend fun wipeIfOwnedBy(uid: String) = lock.withLock {
        if (withContext(io) { sync.state().executeAsOne().owner_uid } == uid) wipeLocked()
    }

    /**
     * M17: POST /v1/me answered `created: true` for [uid]. When this phone already synced [uid]'s data, the server lost
     * it (an inactive guest's rows are purged after 30 days): every row is queued for upload again and the pull
     * starts over, so nothing is lost. True when that happened.
     */
    suspend fun repushIfSyncedBefore(uid: String): Boolean = lock.withLock {
        change {
            val state = sync.state().executeAsOne()
            (state.owner_uid == uid && state.last_success_at != null).also { if (it) db.transaction { requeueAll() } }
        }
    }

    private suspend fun wipeLocked() {
        change { sync.wipe() }
        secureStore.delete(SecureKeys.SYNC_OWNER)
        _syncAccount.value = null
        _conflict.value = null
    }

    /** What is only on this phone: workouts with unsent changes, and every unsent change. */
    suspend fun unsynced(): SignOutCheck = withContext(io) {
        SignOutCheck(
            unsyncedWorkouts = sync.unsyncedWorkoutCount().executeAsOne().toInt(),
            unsyncedChanges = training.countOutbox().executeAsOne().toInt(),
        )
    }

    /**
     * The account owning this phone's workouts when it isn't the one signed in (null = it is, or the data is a
     * guest's, nobody's, or of an unknown owner).
     */
    suspend fun previousAccount(): PreviousAccount? {
        val owner = withContext(io) { sync.state().executeAsOne().owner_uid }
        return readProfile()?.takeIf { it.uid == owner && it.isAccount && it.uid != session?.uid }
            ?.let { PreviousAccount(it.email, it.provider) }
    }

    // Waits for a running sync (none starts meanwhile), then runs [block] on the database thread.
    private suspend fun <T> change(block: () -> T): T = gate.exclusive { withContext(io) { block() } }

    private fun apply(decision: OwnershipDecision, uid: String) {
        when (decision) {
            OwnershipDecision.CLAIM -> sync.setOwner(uid)
            OwnershipDecision.REPLACE -> replaceWith(uid)
            else -> Unit // SYNC: already the owner; ASK_*: nothing changes until the user answers
        }
    }

    private fun replaceWith(uid: String) {
        sync.wipe()
        sync.setOwner(uid)
    }

    private suspend fun own(user: SessionUser) {
        saveProfile(OwnerProfile(user.uid, user.provider, user.email))
        _conflict.value = null
        _syncAccount.value = SyncAccount(user.uid, user.isGuest)
    }

    private suspend fun ask(decision: OwnershipDecision, user: SessionUser, previous: OwnerProfile?) {
        _syncAccount.value = null
        _conflict.value = withContext(io) {
            if (decision == OwnershipDecision.ASK_GUEST_DATA) {
                OwnershipConflict.GuestData(sync.liveWorkoutCount().executeAsOne().toInt(), user.email)
            } else {
                OwnershipConflict.OtherAccount(sync.unsyncedWorkoutCount().executeAsOne().toInt(), previous?.email)
            }
        }
    }

    private suspend fun unsyncedWorkouts() = withContext(io) { sync.unsyncedWorkoutCount().executeAsOne().toInt() }

    // ---- "Add to account": new ids for every row, links remapped, an outbox entry per row ----

    private class IdRow(val id: String, val deleted: Boolean)

    private class NewRow(val table: String, val id: String, val deleted: Boolean)

    private fun copyIntoAccount(uid: String) {
        val rows = remap(SyncEntity.WORKOUT, sync.workoutIds(::IdRow)) { new, old -> sync.remapWorkout(new, old) } +
            remap(SyncEntity.WORKOUT_EXERCISE, sync.workoutExerciseIds(::IdRow)) { new, old ->
                sync.remapWorkoutExercise(new, old)
            } +
            remap(SyncEntity.SET, sync.setIds(::IdRow)) { new, old -> sync.remapSet(new, old) } +
            remap(SyncEntity.PERSONAL_RECORD, sync.recordIds(::IdRow)) { new, old -> sync.remapRecord(new, old) } +
            remap(SyncEntity.USER_EXERCISE_SETTING, sync.settingIds(::IdRow)) { new, old ->
                sync.remapSetting(new, old)
            }
        sync.clearOutbox()
        queue(rows)
        sync.claimForNewOwner(uid)
    }

    private fun requeueAll() {
        val rows = listOf(
            SyncEntity.WORKOUT to sync.workoutIds(::IdRow),
            SyncEntity.WORKOUT_EXERCISE to sync.workoutExerciseIds(::IdRow),
            SyncEntity.SET to sync.setIds(::IdRow),
            SyncEntity.PERSONAL_RECORD to sync.recordIds(::IdRow),
            SyncEntity.USER_EXERCISE_SETTING to sync.settingIds(::IdRow),
        ).flatMap { (entity, ids) -> ids.executeAsList().map { NewRow(entity.localTable, it.id, it.deleted) } }
        sync.clearOutbox()
        queue(rows)
        sync.restartForRepush()
    }

    private fun queue(rows: List<NewRow>) {
        val now = clock.now().toEpochMilliseconds()
        rows.forEach {
            training.insertOutbox(ids.newId(), it.table, it.id, if (it.deleted) OP_DELETE else OP_UPSERT, now)
        }
    }

    private fun remap(entity: SyncEntity, rows: Query<IdRow>, move: (newId: String, oldId: String) -> Unit) =
        rows.executeAsList().map { row ->
            NewRow(entity.localTable, ids.newId(), row.deleted).also { move(it.id, row.id) }
        }

    // ---- owner profile (SecureStore: it holds an email) ----

    private suspend fun readProfile(): OwnerProfile? = secureStore.read(SecureKeys.SYNC_OWNER)?.let {
        runCatching { JSON.decodeFromString<OwnerProfile>(it) }.getOrNull()
    }

    private suspend fun saveProfile(profile: OwnerProfile) =
        secureStore.write(SecureKeys.SYNC_OWNER, JSON.encodeToString(OwnerProfile.serializer(), profile))

    private companion object {
        const val OP_UPSERT = "upsert"
        const val OP_DELETE = "delete"
        val JSON = Json { ignoreUnknownKeys = true }
    }
}
