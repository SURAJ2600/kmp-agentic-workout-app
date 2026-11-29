// One consent decision (OpenAPI schema `Consent`) and the list GET/PUT /v1/me/consents answer with.
// Every change is stored as a new row on the server; the latest one per kind is the current state.
package app.yeahbuddy.model.account

import kotlinx.serialization.Serializable
import kotlin.time.Instant

@Serializable
data class ConsentDto(
    /** One of [ConsentKinds]. */
    val kind: String,
    val granted: Boolean,
    /** Which version of the text the user saw, e.g. "terms-2026-11". */
    val policyVersion: String,
    val createdAt: Instant,
)

/** Body of GET and PUT /v1/me/consents. */
@Serializable
data class ConsentListResponse(val items: List<ConsentDto>)

/** OpenAPI schema `ConsentKind`, plus [AGE_CONFIRMED] (V005; not in docs/6-openapi.yaml yet). */
object ConsentKinds {
    const val HEALTH_AI = "health_ai"
    const val ANALYTICS = "analytics"
    const val AD_TRACKING = "ad_tracking"
    const val PUSH = "push"
    const val TERMS = "terms"
    const val PRIVACY = "privacy"
    const val MARKETING_EMAIL = "marketing_email"

    /** "I'm 16 or older", ticked on the consent step after sign-up. */
    const val AGE_CONFIRMED = "age_confirmed"
}

/**
 * The health-data consent text (screen s-consent) the apps show now. A `health_ai` grant counts only when its
 * policyVersion equals [VERSION]: bump it when the text changes and every user is asked again before more health
 * data is stored (old data is kept but unused until they agree). Shared, so the server checks the same value.
 */
object HealthAiPolicy {
    const val VERSION = "health-ai-2026-11"
}
