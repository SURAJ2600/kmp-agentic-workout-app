// What one sync run ended with, so the scheduler (step 6) knows whether to wait, back off or hand over to the session
// flow. Never carries row data: only counts, statuses and durations.
package app.yeahbuddy.sync

import kotlin.time.Duration

sealed interface SyncOutcome {
    /** Everything pending was pushed and every page pulled. [pushed] counts changes the server answered for. */
    data class Success(val pushed: Int, val pulled: Int) : SyncOutcome

    /** The ownership check failed ([SyncOwnership]): nothing was sent or applied. */
    data object NotAllowed : SyncOutcome

    /**
     * The server refused the account: 401 (token gone), 403 (blocked or being deleted) or 404 (no users row yet, wait
     * for POST /v1/me). Don't retry on a timer; the session flow takes over.
     */
    data class NeedsSession(val httpStatus: Int, val code: String) : SyncOutcome

    /** 429: try again after [retryAfter]. */
    data class RateLimited(val retryAfter: Duration) : SyncOutcome

    /** Offline, a timeout, a 5xx or an unreadable answer: try again after [backoff] (30 s, doubling up to 15 min). */
    data class Failed(val backoff: Duration) : SyncOutcome
}
