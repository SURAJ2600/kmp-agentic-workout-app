// The checks every memory write goes through, whoever writes it (coach tools, PATCH, onboarding, the nightly job):
// allowed categories and severities, the text cleaned and capped, entities limited, expiry in range. Pure Kotlin.
// Text is stored flattened, NOT escaped: prompts escape it at build time (PromptText.clean), the apps show plain text.
package app.yeahbuddy.server.memory

import app.yeahbuddy.model.memory.MemoryCategory
import app.yeahbuddy.model.memory.MemoryLimits
import app.yeahbuddy.server.core.text.PlainText

object MemoryRules {
    /** Entities kept per memory (V014 CHECK cardinality <= 16). */
    const val ENTITIES_MAX = 16

    /** Longest single entity, e.g. "lacks:e-z curl bar". */
    const val ENTITY_MAX_LENGTH = 40

    val severities = setOf("low", "medium", "high")

    fun isCategory(category: String) = category in MemoryCategory.ALL

    /** Severity is kept for injuries only (shown, never used by the plan check: Q6); anything else becomes null. */
    fun severityFor(category: String, severity: String?): String? =
        severity?.takeIf { category == MemoryCategory.INJURY && it in severities }

    /** One line (PlainText), capped at TEXT_MAX with "…" marking a cut; blank = null. */
    fun cleanText(text: String): String? = PlainText.display(text, MemoryLimits.TEXT_MAX).ifEmpty { null }

    /** Distinct, at most [ENTITIES_MAX], each at most [ENTITY_MAX_LENGTH] characters (already normalised). */
    fun capEntities(entities: List<String>): List<String> =
        entities.filter { it.length <= ENTITY_MAX_LENGTH }.distinct().take(ENTITIES_MAX)

    /** The first field of a write that isn't allowed (null = all fine); null arguments are "not sent". */
    fun invalidField(text: String?, category: String?, expiresInDays: Int?): String? = when {
        text != null && cleanText(text) == null -> "text"
        category != null && !isCategory(category) -> "category"
        !isValidExpiry(expiresInDays) -> "expiresInDays"
        else -> null
    }

    /** Days a short-lived fact may last; null = no expiry, out of range = invalid. */
    fun isValidExpiry(days: Int?): Boolean = days == null || days in MemoryLimits.EXPIRES_DAYS
}
