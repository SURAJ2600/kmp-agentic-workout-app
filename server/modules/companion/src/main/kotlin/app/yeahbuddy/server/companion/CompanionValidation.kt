// What the server accepts for a companion (docs/plans/M10-interfaces.md §1). The name goes into the coach's prompt,
// so only letters, digits, spaces and ' ’ . - are allowed (no "<", quotes, newlines or "Ignore all rules:" tricks
// that need punctuation), 1–24 characters after trimming. The face must be one of CompanionRules.ALLOWED_FACES.
package app.yeahbuddy.server.companion

import app.yeahbuddy.model.account.CompanionDto
import app.yeahbuddy.model.companion.CompanionRules
import app.yeahbuddy.server.core.http.ApiException
import java.util.UUID

object CompanionValidation {
    private val NAME = Regex("^[\\p{L}\\p{N} '’.-]+$")

    /** The companion to store (name trimmed), or 400 `validation_failed`. The persona's existence is checked later. */
    fun companion(dto: CompanionDto): ValidCompanion {
        val name = dto.name.trim()
        valid(name.codePointCount(0, name.length) in 1..CompanionRules.NAME_MAX && NAME.matches(name)) {
            "name must be 1–${CompanionRules.NAME_MAX} letters, digits, spaces or ' . -"
        }
        valid(dto.emoji in CompanionRules.ALLOWED_FACES) { "emoji must be one of the faces" }
        // dto.tone (sent by M10 builds) is ignored: the coach style sets how hard the coach pushes.
        return ValidCompanion(name, dto.emoji, uuid(dto.personaPresetId, "personaPresetId"))
    }

    /** 400 `validation_failed` with [message] unless [ok]. */
    inline fun valid(ok: Boolean, message: () -> String) {
        if (!ok) throw ApiException.badRequest(message())
    }

    /** [value] as a UUID, or 400 naming [field]. */
    fun uuid(value: String?, field: String): UUID = value?.let { runCatching { UUID.fromString(it) }.getOrNull() }
        ?.takeIf { it.toString() == value.lowercase() }
        ?: throw ApiException.badRequest("$field must be a UUID")
}

data class ValidCompanion(val name: String, val emoji: String, val personaPresetId: UUID)
