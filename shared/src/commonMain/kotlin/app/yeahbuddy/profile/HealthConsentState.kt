// Where the user stands on the health-data consent (screen s-consent, kind health_ai). Decides whether the app
// may ask injury and body questions, show body stats, and whether to ask again after the consent text changed.
package app.yeahbuddy.profile

import app.yeahbuddy.model.account.ConsentDto
import app.yeahbuddy.model.account.ConsentKinds
import app.yeahbuddy.model.account.HealthAiPolicy
import kotlinx.serialization.Serializable

@Serializable
enum class HealthConsentState {
    /** Never answered (the server's history says so, or there is no account yet). "Not now" records a decline. */
    NOT_ASKED,

    /** Agreed to the current text ([HealthAiPolicy.VERSION]): health data may be stored and shown. */
    GRANTED,

    /** Said no, or withdrew. Health data was wiped on the server. */
    DECLINED,

    /**
     * Agreed to an older text. The stored health data is kept but unused (hidden) until they agree again; "Not now"
     * records nothing and wipes nothing (only Privacy › AI use off withdraws).
     */
    NEEDS_RECONSENT,

    /**
     * Not current, and the history couldn't be read yet (offline, server error): it may be "never asked", a "no",
     * or an older text whose data the server keeps. "Not now" records nothing (a "no" could wipe kept data); the
     * next sync asks the history again.
     */
    UNKNOWN,
    ;

    val isCurrent: Boolean get() = this == GRANTED

    companion object {
        /** From the server's consent history (GET /v1/me/consents): the latest health_ai row decides. */
        fun from(consents: List<ConsentDto>): HealthConsentState {
            val latest = consents.filter { it.kind == ConsentKinds.HEALTH_AI }.maxByOrNull { it.createdAt }
            return when {
                latest == null -> NOT_ASKED
                !latest.granted -> DECLINED
                latest.policyVersion == HealthAiPolicy.VERSION -> GRANTED
                else -> NEEDS_RECONSENT
            }
        }
    }
}
