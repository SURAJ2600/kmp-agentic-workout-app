// What the user may use right now (OpenAPI schema `Access`), returned inside `Me`. In M02 the server sends a
// static default (state none, zero credits); subscriptions and credits arrive in M08/M09.
package app.yeahbuddy.model.account

import kotlinx.serialization.Serializable
import kotlin.time.Instant

@Serializable
data class AccessDto(
    /** One of [AccessState]. */
    val state: String,
    /** One of [AccessSource]. */
    val source: String,
    val showPaywall: Boolean,
    /** True if `health_ai` consent is missing. */
    val consentRequired: Boolean,
    val credits: CreditsDto,
    /** Guests must link an account before purchasing. */
    val isGuest: Boolean? = null,
    val plan: AccessPlanDto? = null,
    val periodEndAt: Instant? = null,
    val willRenew: Boolean? = null,
    val grantEndsAt: Instant? = null,
    val checkedAt: Instant? = null,
)

/** OpenAPI schema `CreditsToday`. */
@Serializable
data class CreditsDto(
    val dailyAllowance: Int,
    val usedToday: Int,
    val remainingToday: Int,
    /** Next local midnight, in UTC. */
    val resetsAt: Instant,
)

/** OpenAPI `Access.plan`. */
@Serializable
data class AccessPlanDto(
    val productId: String,
    /** P1W | P1M | P1Y */
    val period: String,
    /** app_store | play_store */
    val store: String,
)

/** `Access.state`. */
object AccessState {
    const val NONE = "none"
    const val TRIAL = "trial"
    const val ACTIVE = "active"
    const val GRACE = "grace"
    const val BILLING_ISSUE = "billing_issue"
    const val CANCELLED_ACTIVE = "cancelled_active"
    const val GRANT = "grant"
    const val PAUSED = "paused"
    const val BLOCKED = "blocked"
}

/** `Access.source`. */
object AccessSource {
    const val STORE = "store"
    const val GRANT = "grant"
    const val NONE = "none"
}
