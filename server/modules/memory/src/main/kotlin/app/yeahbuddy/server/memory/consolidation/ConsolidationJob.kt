// Nightly memory consolidation for one user (plan M11 S5, §3c/§3d). Like a WorkManager Worker's doWork(): the
// worker service decides WHEN (POST /jobs/memory/nightly at 03:00 UTC from M19, a script locally); this decides WHAT.
//
//   claim lease -> read memories + user messages after the mark (consent checked) -> ONE gateway call
//   (memory_upkeep, billed to the system) -> ConsolidationOps rules -> apply in one transaction (lock, consent
//   re-checked, revisions, markers) -> mark moved to the newest message read
//
// Money (plan §4 row 2): only AiGateway.complete, which brings the kill switch, the route, the spend reservation and
// the soft limit that pauses background work. AiBlocked PAUSES THE WHOLE RUN: every later user is skipped without a
// call and keeps their mark. Nothing is retried; the messages are simply read again next night.
// Logs: uid, outcome and counts only, never text or category.
package app.yeahbuddy.server.memory.consolidation

import app.yeahbuddy.server.ai.AiBlocked
import app.yeahbuddy.server.ai.AiCallContext
import app.yeahbuddy.server.ai.AiGateway
import app.yeahbuddy.server.ai.AiGatewayException
import app.yeahbuddy.server.ai.AiTask
import app.yeahbuddy.server.ai.BilledTo
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import org.slf4j.LoggerFactory

enum class ConsolidationOutcome(val wire: String) {
    OK("ok"),

    /** No user message after the mark. */
    NOTHING_NEW("nothing_new"),
    CONSENT_REQUIRED("consent_required"),

    /** Another run holds this user. */
    BUSY("busy"),

    /** The gateway said no (kill switch or soft spend limit): this run stops here. */
    PAUSED("paused"),

    /** An earlier user in this run was paused: no call made. */
    SKIPPED("skipped"),
    MODEL_FAILED("model_failed"),

    /** The reply wasn't `{"ops":[…]}`: nothing applied, the mark still moves (no paying twice for the same chat). */
    INVALID_OUTPUT("invalid_output"),

    /** A clear-all or withdrawal happened while the model was thinking: the batch was thrown away. */
    STALE("stale"),
}

data class ConsolidationResult(val outcome: ConsolidationOutcome, val ops: Int = 0)

class ConsolidationJob(private val store: ConsolidationStore, private val gateway: AiGateway) {

    private val log = LoggerFactory.getLogger(ConsolidationJob::class.java)

    /** Why the current run stopped (an AiBlocked reason), or null while it may go on. */
    @Volatile
    var pausedBy: String? = null
        private set

    /** Starts a run: forgets an earlier pause and returns up to [maxUsers] users who are due. */
    suspend fun startRun(maxUsers: Int): List<String> {
        pausedBy = null
        return store.dueUsers(maxUsers)
    }

    suspend fun consolidate(uid: String): ConsolidationResult {
        val result = when {
            pausedBy != null -> ConsolidationResult(ConsolidationOutcome.SKIPPED)
            !store.claim(uid) -> ConsolidationResult(ConsolidationOutcome.BUSY)
            else -> claimed(uid)
        }
        log.info("memory_consolidate user={} outcome={} ops={}", uid, result.outcome.wire, result.ops)
        return result
    }

    /** [uid] is ours until released: apply() lets go (and moves the mark); every other end keeps the mark. */
    private suspend fun claimed(uid: String): ConsolidationResult {
        var result: ConsolidationResult? = null
        try {
            result = consolidateClaimed(uid)
            return result
        } finally { // also when cancelled (shutdown) or a DB error was thrown
            if (result?.outcome !in APPLIED) {
                withContext(NonCancellable) { store.release(uid, result?.outcome?.wire ?: "failed") }
            }
        }
    }

    private suspend fun consolidateClaimed(uid: String): ConsolidationResult {
        val input = store.input(uid)
        return when {
            input == null -> ConsolidationResult(ConsolidationOutcome.CONSENT_REQUIRED)
            input.messages.isEmpty() -> ConsolidationResult(ConsolidationOutcome.NOTHING_NEW)
            else -> askAndApply(uid, input)
        }
    }

    /** The run's ONE model call for [uid], then the rules and the apply. */
    private suspend fun askAndApply(uid: String, input: ConsolidationInput): ConsolidationResult = try {
        val reply = gateway.complete(
            AiCallContext(AiTask.MEMORY_UPKEEP, BilledTo.SYSTEM, uid),
            ConsolidationPrompt.request(input),
        )
        apply(uid, input, reply.text)
    } catch (e: AiBlocked) {
        pausedBy = e.why
        ConsolidationResult(ConsolidationOutcome.PAUSED)
    } catch (_: AiGatewayException) {
        ConsolidationResult(ConsolidationOutcome.MODEL_FAILED)
    }

    private suspend fun apply(uid: String, input: ConsolidationInput, reply: String): ConsolidationResult {
        val ops = ConsolidationOps.parse(reply)
        val outcome = if (ops == null) ConsolidationOutcome.INVALID_OUTPUT else ConsolidationOutcome.OK
        val plan = ops?.let { ConsolidationOps.plan(it, input) }.orEmpty()
        return when (val applied = store.apply(uid, input, plan, outcome.wire)) {
            is Applied.Done -> ConsolidationResult(outcome, applied.ops)
            Applied.ConsentRequired -> ConsolidationResult(ConsolidationOutcome.CONSENT_REQUIRED)
            Applied.Stale -> ConsolidationResult(ConsolidationOutcome.STALE)
        }
    }

    private companion object {
        val APPLIED = setOf(ConsolidationOutcome.OK, ConsolidationOutcome.INVALID_OUTPUT)
    }
}
