// M06: decides WHEN to sync (SyncEngine decides how). Every trigger ends up as one signal for a single loop, so two
// triggers at once never start two runs and the timers can't race:
// - an account may sync (session ready, after the ownership check) → now; app came to the front → now;
// - a workout was finished → now; offline → online while changes are waiting → now;
// - a change was saved (the outbox grew) → 5 s after the last one ("debounce": 30 quick edits make one sync);
// - a failed run → again after its backoff (30 s doubling to 15 min); 429 → after Retry-After, which no trigger may
//   jump ahead of. A backoff after an ordinary failure is skipped by the "now" triggers (back online, app opened).
// It also publishes what the UI shows: how many changes wait, and when the last full sync went through.
package app.yeahbuddy.sync

import app.yeahbuddy.platform.BackgroundSync
import app.yeahbuddy.platform.Connectivity
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.onTimeout
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.ComparableTimeMark
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlin.time.TimeSource

/** What the UI can show about sync ("Last backed up 5 min ago", "3 changes waiting"). */
data class SyncStatus(
    /** Outbox entries not yet on the server. */
    val pending: Long = 0,
    /** When the last full sync (push + every pull page) went through; null = never on this phone. */
    val lastSuccessAt: Instant? = null,
    val running: Boolean = false,
)

/** What a platform background job reports: WorkManager `Result.success()/retry()`, iOS `setTaskCompleted`. */
enum class BackgroundSyncResult { SUCCESS, RETRY }

/** "Please sync": lets a repository ask without knowing the scheduler (WorkoutRepository after finish). */
fun interface SyncNudge {
    /** [immediate] = now (a finished workout); else 5 s after the last change. */
    fun requestSync(immediate: Boolean)

    companion object {
        val None = SyncNudge { }
    }
}

/** Runs one sync for an account; SyncEngine in the app, a fake in tests. */
fun interface SyncRunner {
    suspend fun sync(uid: String?, isGuest: Boolean): SyncOutcome
}

/** What the phone database says: unsent changes (outbox size) and the last full sync (UTC epoch millis). */
data class LocalSyncProgress(val pending: Long, val lastSuccessAtMs: Long?)

class SyncScheduler(
    private val runner: SyncRunner,
    /** The account allowed to sync this phone's data (LocalDataOwner); null = nobody (signed out, conflict). */
    accounts: Flow<SyncAccount?>,
    /** Re-emitted whenever the outbox or sync_state changes. */
    progress: Flow<LocalSyncProgress>,
    connectivity: Connectivity,
    private val background: BackgroundSync,
    private val scope: CoroutineScope,
    private val timeSource: TimeSource.WithComparableMarks = TimeSource.Monotonic,
) : SyncNudge {

    private sealed interface Signal {
        /** Run now (unless a 429's Retry-After is still running); [reply] gets the outcome. */
        data class Run(val reply: CompletableDeferred<SyncOutcome>? = null) : Signal

        /** The outbox grew: run once it has been quiet for [DEBOUNCE]. */
        data object Changed : Signal

        /** The account changed (or went away): drop every timer. */
        data object Reset : Signal

        /** The timer ran out. */
        data object Due : Signal
    }

    /** The loop's timers; only the loop touches them. */
    private class Timers {
        var dueAt: ComparableTimeMark? = null // the next run
        var backoffUntil: ComparableTimeMark? = null // a failed run: debounced runs wait for it
        var rateLimitedUntil: ComparableTimeMark? = null // a 429: every run waits for it

        fun clear() {
            dueAt = null
            backoffUntil = null
            rateLimitedUntil = null
        }
    }

    private val signals = Channel<Signal>(Channel.UNLIMITED)
    private val account = MutableStateFlow<SyncAccount?>(null)
    private val online = MutableStateFlow(true)
    private val timers = Timers()
    private var lastPending: Long? = null
    private val _status = MutableStateFlow(SyncStatus())
    val status: StateFlow<SyncStatus> = _status.asStateFlow()

    init {
        connectivity.watch { online.value = it }
        scope.launch { loop() }
        scope.launch { accounts.collect(::onAccount) }
        scope.launch { progress.collect(::onProgress) }
        scope.launch { watchOnline() }
    }

    /** The app came to the front (Android ProcessLifecycleOwner ON_START, iOS scenePhase .active). */
    fun onForeground() = send(Signal.Run())

    override fun requestSync(immediate: Boolean) {
        if (immediate) background.scheduleNow()
        send(if (immediate) Signal.Run() else Signal.Changed)
    }

    /** Runs one sync now and returns how it ended ([SyncOutcome.NotAllowed] when nobody may sync). */
    suspend fun syncNow(): SyncOutcome {
        val reply = CompletableDeferred<SyncOutcome>()
        send(Signal.Run(reply))
        return reply.await()
    }

    /**
     * For the platform background jobs: waits up to [SESSION_WAIT] for the session (a cold start signs in first),
     * then runs one sync. Nobody may sync → [BackgroundSyncResult.SUCCESS]: retrying would never help.
     */
    suspend fun syncInBackground(): BackgroundSyncResult {
        val ready = withTimeoutOrNull(SESSION_WAIT) { account.first { it != null } }
        val outcome = if (ready == null) SyncOutcome.NotAllowed else syncNow()
        return when (outcome) {
            is SyncOutcome.Failed, is SyncOutcome.RateLimited -> BackgroundSyncResult.RETRY
            else -> BackgroundSyncResult.SUCCESS
        }
    }

    private fun send(signal: Signal) {
        signals.trySend(signal) // an unlimited channel never refuses
    }

    private fun onAccount(next: SyncAccount?) {
        val before = account.value
        account.value = next
        send(Signal.Reset)
        if (next == null) {
            // Only when an account goes away: the "nobody yet" of a cold start must not cancel the background job
            // that started this process (it waits for the session itself).
            if (before != null) background.cancelAll()
        } else {
            background.schedulePeriodic()
            send(Signal.Run())
        }
    }

    private fun onProgress(progress: LocalSyncProgress) {
        val count = progress.pending
        _status.update {
            it.copy(pending = count, lastSuccessAt = progress.lastSuccessAtMs?.let(Instant::fromEpochMilliseconds))
        }
        val grew = lastPending?.let { count > it } == true
        lastPending = count
        if (grew && account.value != null) {
            background.scheduleSoon()
            send(Signal.Changed)
        }
    }

    // Only the moment the phone comes back online counts, and only when something is waiting.
    private suspend fun watchOnline() {
        var was = online.value
        online.collect { now ->
            if (now && !was && _status.value.pending > 0) send(Signal.Run())
            was = now
        }
    }

    private suspend fun loop() {
        while (true) handle(next())
    }

    @OptIn(ExperimentalCoroutinesApi::class) // select's onTimeout: atomic, so a signal is never lost to the timer
    private suspend fun next(): Signal {
        val due = timers.dueAt ?: return signals.receive()
        return select {
            signals.onReceive { it }
            onTimeout(-due.elapsedNow()) { Signal.Due }
        }
    }

    private suspend fun handle(signal: Signal) {
        when (signal) {
            Signal.Reset -> timers.clear()
            Signal.Changed -> debounce()
            Signal.Due -> run(reply = null)
            is Signal.Run -> runUnlessRateLimited(signal.reply)
        }
    }

    private fun debounce() {
        if (account.value == null) return
        timers.dueAt =
            listOfNotNull(timeSource.markNow() + DEBOUNCE, timers.backoffUntil, timers.rateLimitedUntil).max()
    }

    private suspend fun runUnlessRateLimited(reply: CompletableDeferred<SyncOutcome>?) {
        val until = timers.rateLimitedUntil?.takeIf { it.hasNotPassedNow() }
        if (until == null) {
            run(reply)
        } else {
            timers.dueAt = until
            reply?.complete(SyncOutcome.RateLimited(-until.elapsedNow()))
        }
    }

    private suspend fun run(reply: CompletableDeferred<SyncOutcome>?) {
        timers.dueAt = null
        val who = account.value
        val outcome = if (who == null) {
            SyncOutcome.NotAllowed
        } else {
            _status.update { it.copy(running = true) }
            runner.sync(who.uid, who.isGuest).also { _status.update { it.copy(running = false) } }
        }
        after(outcome)
        reply?.complete(outcome)
    }

    private fun after(outcome: SyncOutcome) {
        val now = timeSource.markNow()
        when (outcome) {
            is SyncOutcome.Failed -> retryAt(now + outcome.backoff)

            is SyncOutcome.RateLimited -> {
                timers.rateLimitedUntil = now + outcome.retryAfter
                timers.dueAt = timers.rateLimitedUntil
            }

            // Success; NotAllowed and NeedsSession: the session flow (or a new account) starts the next run.
            else -> timers.clear()
        }
    }

    private fun retryAt(at: ComparableTimeMark) {
        timers.backoffUntil = at
        timers.dueAt = at
    }

    companion object {
        /** Quiet time after the last change before a sync. */
        val DEBOUNCE: Duration = 5.seconds

        /** How long a background job waits for the session to sign in. */
        val SESSION_WAIT: Duration = 20.seconds
    }
}
