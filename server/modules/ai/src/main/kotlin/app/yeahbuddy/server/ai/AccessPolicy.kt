// Who may spend AI money, and how much: the seam M08 (credits / subscriptions) plugs into. The gateway asks the
// policy before the first model attempt (reserve), then either settles the ticket with the real cost after the
// ai_calls row exists (the M08 ledger points at that row) or releases it when nothing was delivered.
package app.yeahbuddy.server.ai

import java.time.Instant
import java.util.UUID

interface AccessPolicy {
    suspend fun reserve(request: AccessRequest): AccessDecision
}

/** [userId] always comes from the verified token (call.user.uid), never from a request body. */
data class AccessRequest(val userId: String, val task: AiTask, val estimatedCostMicros: Long, val messageId: UUID?)

sealed interface AccessDecision {
    /** [maxCostMicros] may lower the route's max cost for this call (e.g. the user's remaining credits). */
    data class Granted(val ticket: AccessTicket, val maxCostMicros: Long? = null) : AccessDecision

    data class Denied(val reason: DenyReason, val resetsAt: Instant? = null) : AccessDecision
}

enum class DenyReason(val apiCode: String) {
    SUBSCRIPTION_REQUIRED("subscription_required"),
    CREDITS_EXHAUSTED("credits_exhausted"),
}

/** One granted call. Exactly one of [settle] or [release] is called, even when the caller is cancelled. */
interface AccessTicket {
    fun creditsFor(costMicros: Long): Int

    /**
     * Called AFTER the ai_calls insert, with that row's id (M08 ledger foreign key). The gateway marks the ticket
     * settled BEFORE calling this, so a throw here never leads to [release] as well; M08's implementation must
     * therefore be safe to retry / reconcile on its own (idempotent on [aiCallId]) rather than rely on a release.
     */
    suspend fun settle(costMicros: Long, aiCallId: UUID)

    suspend fun release()
}
