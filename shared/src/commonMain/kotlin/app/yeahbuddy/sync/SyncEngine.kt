// One sync run: check whose data this is, PUSH the outbox, then PULL every page since the saved cursor. Push always
// goes first, so a pulled row never overwrites a local edit that hasn't left the phone yet (and the pull skips rows
// that still have one). Runs are single-flight: a request that arrives while a run is going waits for it and then
// causes exactly one more run, however many requests piled up. Errors end the run with a SyncOutcome; the scheduler
// (step 6) decides when to try again. Nothing here logs row data: only counts, codes and field names.
package app.yeahbuddy.sync

import app.yeahbuddy.crash.CrashReporter
import app.yeahbuddy.db.YeahBuddyDatabase
import app.yeahbuddy.model.sync.PullResult
import app.yeahbuddy.model.sync.PushRequest
import app.yeahbuddy.model.sync.RejectedChange
import app.yeahbuddy.model.sync.SyncChange
import app.yeahbuddy.network.ApiClient
import app.yeahbuddy.network.ApiResult
import app.yeahbuddy.network.AppError
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/** A pulled row was skipped because a field had a value this app doesn't know. Carries the field name only. */
class UnknownSyncValueException(field: String) : IllegalStateException("Pulled row skipped: unknown $field")

/** A pulled row the phone database refused (a CHECK, say) was skipped. Carries the entity and error class only. */
class SkippedSyncRowException(entity: String, errorClass: String) :
    IllegalStateException("Pulled $entity skipped: $errorClass")

/** The server rejected a pushed change; its outbox entry was dropped. Carries the entity and the error code only. */
class RejectedSyncChangeException(entity: String, code: String) :
    IllegalStateException("Pushed $entity rejected: $code")

/** Lets ownership changes (wipe, "Add to account") wait for a running sync and keep the next one out meanwhile. */
interface SyncGate {
    suspend fun <T> exclusive(block: suspend () -> T): T
}

class SyncEngine internal constructor(
    private val api: ApiClient,
    private val local: SyncLocalStore,
    private val clock: Clock,
    private val crash: CrashReporter,
    /** The uid Firebase is signed in as right now: every request carries its token (AuthGateway.currentUser). */
    private val currentUid: suspend () -> String?,
    private val batcher: OutboxBatcher = OutboxBatcher(),
    private val pullLimit: Int = PULL_LIMIT,
) : SyncRunner,
    SyncGate {
    constructor(
        api: ApiClient,
        db: YeahBuddyDatabase,
        clock: Clock,
        crash: CrashReporter,
        currentUid: suspend () -> String?,
        io: CoroutineDispatcher = Dispatchers.IO,
    ) : this(api, SyncLocalStore(db, io), clock, crash, currentUid)

    private data class Request(val uid: String?, val isGuest: Boolean)

    private val runLock = Mutex()
    private val requestLock = Mutex()
    private var next: Request? = null // the newest request no run has picked up yet
    private var last: SyncOutcome? = null
    private var failures = 0

    /**
     * Syncs this phone's data for the signed-in [uid] ([isGuest]: an anonymous account). If a run is going, waits for
     * it; requests made meanwhile share one more run, and its outcome.
     */
    override suspend fun sync(uid: String?, isGuest: Boolean): SyncOutcome {
        requestLock.withLock { next = Request(uid, isGuest) }
        return runLock.withLock {
            val request = requestLock.withLock { next.also { next = null } }
            when {
                request != null -> run(request)
                else -> last ?: run(Request(uid, isGuest)) // an earlier run took this request and was cancelled
            }.also { last = it }
        }
    }

    /** Runs [block] once no sync run is going; no run starts until it is done. */
    override suspend fun <T> exclusive(block: suspend () -> T): T = runLock.withLock { block() }

    @Suppress("TooGenericExceptionCaught") // boundary: a local DB failure must end the run, not crash the scheduler
    private suspend fun run(request: Request): SyncOutcome = try {
        runOnce(request)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        crash.record(e) // SQLite errors name the constraint, never the values
        failed()
    }

    private suspend fun runOnce(request: Request): SyncOutcome {
        // An account switch signs Firebase in as the next user before the session (and so the owner check) catches
        // up; every request carries the token of whoever is signed in NOW, so that is who must own the data.
        if (!signedInAs(request.uid)) return SyncOutcome.NotAllowed
        val state = local.state()
        val permission = SyncOwnership.canSync(state.owner_uid, state.legacy_unowned, request.uid, request.isGuest)
        if (permission == SyncPermission.ADOPT) local.adopt(checkNotNull(request.uid))
        return if (permission == SyncPermission.DENIED) SyncOutcome.NotAllowed else pushThenPull(request.uid)
    }

    private suspend fun signedInAs(uid: String?): Boolean = currentUid() == uid

    private suspend fun pushThenPull(uid: String?): SyncOutcome = when (val pushed = push(uid)) {
        is Step.Stopped -> stopped(pushed.error)

        Step.SwitchedAccount -> SyncOutcome.NotAllowed

        is Step.Done -> when (val pulled = pull(uid)) {
            is Step.Stopped -> stopped(pulled.error)

            Step.SwitchedAccount -> SyncOutcome.NotAllowed

            is Step.Done -> {
                failures = 0
                SyncOutcome.Success(pushed.count, pulled.count)
            }
        }
    }

    private sealed interface Step {
        data class Done(val count: Int) : Step

        data class Stopped(val error: AppError) : Step

        /** Firebase is signed in as someone else now: stop before sending their token or applying rows. */
        data object SwitchedAccount : Step
    }

    // Everything in the outbox right now, one coalesced change per row, in batches. Each answered change drops the
    // outbox entries it stands for (applied, skipped and rejected alike: retrying a rejected one never helps).
    @Suppress("ReturnCount") // each early exit is one way a run stops; a state machine would hide them
    private suspend fun push(uid: String?): Step {
        val rows = batcher.coalesce(local.outbox())
        val (present, gone) = rows.zip(local.changesFor(rows)).partition { it.second != null }
        // An entry whose row is gone has nothing to send (rows are tombstoned, never deleted, so this is a safety net).
        gone.flatMap { it.first.outboxIds }.takeIf { it.isNotEmpty() }?.let { local.dropOutbox(it) }
        var queue: List<Pair<PendingRow, SyncChange>> = present.map { (row, change) -> row to checkNotNull(change) }
        var limit = OutboxBatcher.MAX_CHANGES
        var pushed = 0
        while (queue.isNotEmpty()) {
            if (!signedInAs(uid)) return Step.SwitchedAccount
            val size = batcher.nextBatchSize(queue.map { it.second }, limit)
            val batch = queue.take(size)
            when (val result = api.syncPush(PushRequest(batch.map { it.second }))) {
                is ApiResult.Ok -> {
                    val answered = with(result.value) { applied + skipped + rejected.map { it.changeId } }.toSet()
                    reportRejected(batch, result.value.rejected)
                    local.dropOutbox(batch.filter { it.second.changeId in answered }.flatMap { it.first.outboxIds })
                    pushed += batch.count { it.second.changeId in answered }
                    queue = queue.drop(size)
                }

                is ApiResult.Failure -> {
                    if (!result.error.isTooLarge() || size == 1) return Step.Stopped(result.error)
                    limit = batcher.halve(size)
                }
            }
        }
        return Step.Done(pushed)
    }

    // Pages since the saved cursor until the server says there is no more. Each page and its cursor are saved together.
    private suspend fun pull(uid: String?): Step {
        val run = PullRun(since = local.state().cursor)
        var end: Step? = null
        while (end == null) end = pullPage(uid, run)
        return end
    }

    // One page: how the pull ended, or null to fetch the next one. The account is checked before asking and again
    // before applying.
    private suspend fun pullPage(uid: String?, run: PullRun): Step? {
        if (!signedInAs(uid)) return Step.SwitchedAccount
        return when (val answer = api.syncPull(run.since, pullLimit)) {
            is ApiResult.Failure -> Step.Stopped(answer.error)
            is ApiResult.Ok -> if (signedInAs(uid)) next(run, answer.value) else Step.SwitchedAccount
        }
    }

    private class PullRun(var since: Long) {
        var pulled = 0
        var resynced = false
    }

    /** What [page] means for the pull: how it ended, or null to fetch the next page (from [run]'s new `since`). */
    private suspend fun next(run: PullRun, page: PullResult): Step? = when {
        page.fullResyncRequired && run.resynced -> unexpected("Resync asked twice")

        page.fullResyncRequired -> {
            local.resetForFullResync() // the push before this pull already sent every unsent row
            run.resynced = true
            run.since = 0
            null
        }

        else -> {
            run.pulled += apply(page)
            when {
                !page.hasMore -> Step.Done(run.pulled)
                page.cursor <= run.since -> unexpected("Cursor stuck")
                else -> null.also { run.since = page.cursor }
            }
        }
    }

    /** Applies one page (rows + cursor in one transaction); returns how many rows were written. */
    private suspend fun apply(page: PullResult): Int {
        val applied = local.applyPage(page, clock.now().toEpochMilliseconds())
        applied.unknownFields.forEach { crash.record(UnknownSyncValueException(it)) }
        applied.refused.distinct().forEach { (entity, error) -> crash.record(SkippedSyncRowException(entity, error)) }
        return applied.applied
    }

    // One report per entity and code per batch: enough to notice, never the row's data.
    private fun reportRejected(batch: List<Pair<PendingRow, SyncChange>>, rejected: List<RejectedChange>) {
        val entityOf = batch.associate { (row, change) -> change.changeId to row.entity.wireName }
        rejected.mapNotNull { r -> entityOf[r.changeId]?.let { it to r.code } }.distinct()
            .forEach { (entity, code) -> crash.record(RejectedSyncChangeException(entity, code)) }
    }

    private fun unexpected(what: String) = Step.Stopped(AppError.Unexpected(IllegalStateException(what)))

    private fun stopped(error: AppError): SyncOutcome = when {
        error !is AppError.Api -> failed()

        error.httpStatus in SESSION_STATUSES -> SyncOutcome.NeedsSession(error.httpStatus, error.code)

        error.httpStatus == HTTP_TOO_MANY_REQUESTS ->
            SyncOutcome.RateLimited(error.retryAfterSeconds?.seconds ?: DEFAULT_RETRY_AFTER)

        else -> failed()
    }

    /** 30 s after the first failure in a row, doubling each time, at most 15 min. */
    private fun failed(): SyncOutcome {
        failures++
        val backoff = FIRST_BACKOFF * (1 shl (failures - 1).coerceAtMost(MAX_DOUBLINGS))
        return SyncOutcome.Failed(minOf(backoff, MAX_BACKOFF))
    }

    private fun AppError.isTooLarge() = this is AppError.Api && httpStatus == HTTP_PAYLOAD_TOO_LARGE

    companion object {
        /** Rows per table per pull page (the server's default). */
        const val PULL_LIMIT = 500
        val FIRST_BACKOFF: Duration = 30.seconds
        val MAX_BACKOFF: Duration = 15.minutes
        private val DEFAULT_RETRY_AFTER = 1.minutes
        private const val MAX_DOUBLINGS = 5 // 30 s · 2^5 = 16 min, already past the cap

        /** 401 token gone, 403 blocked or being deleted, 404 no users row yet: the session flow's job. */
        private val SESSION_STATUSES = setOf(401, 403, 404)
        private const val HTTP_PAYLOAD_TOO_LARGE = 413
        private const val HTTP_TOO_MANY_REQUESTS = 429
    }
}
