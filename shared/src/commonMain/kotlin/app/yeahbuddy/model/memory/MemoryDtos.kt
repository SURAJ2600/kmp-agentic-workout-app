// M11 memory REST bodies (docs/plans/M11-interfaces.md §1) and the values they carry. The server and both apps use
// these, so a category, source or limit has exactly one spelling.
package app.yeahbuddy.model.memory

import kotlinx.serialization.Serializable
import kotlin.time.Instant

/** What a memory is about. The viewer shows [GROUP_ORDER]; a [SCHEDULE] memory is listed under [OTHER] (Q16). */
object MemoryCategory {
    const val INJURY = "injury"
    const val GOAL = "goal"
    const val EQUIPMENT = "equipment"
    const val PREFERENCE = "preference"
    const val DIET = "diet"
    const val SCHEDULE = "schedule"
    const val OTHER = "other"

    val ALL = listOf(INJURY, GOAL, EQUIPMENT, PREFERENCE, DIET, SCHEDULE, OTHER)
    val GROUP_ORDER = listOf(INJURY, GOAL, EQUIPMENT, PREFERENCE, DIET, OTHER)
}

/** Where a memory came from (drives the viewer's "From chat, 16 Nov" caption). */
object MemorySource {
    const val ONBOARDING = "onboarding"
    const val CHAT = "chat"
    const val PHOTO = "photo"
    const val USER_EDIT = "user_edit"
    const val CONSOLIDATION = "consolidation"
}

object MemoryLimits {
    /** Longest memory text, in characters. */
    const val TEXT_MAX = 300

    /** Active memories per user (Q17); the coach is told "memory full" past this. */
    const val ACTIVE_MAX = 200

    /** How long a change can be undone, and a forgotten memory kept before it is deleted (Q8, Q9). */
    const val UNDO_DAYS = 7

    /** Days a short-lived fact may last (Q18). */
    val EXPIRES_DAYS = 1..30
}

/** One remembered fact as `GET /v1/memories` and `PATCH` return it. */
@Serializable
data class MemoryDto(
    val id: String,
    /** One of [MemoryCategory]. */
    val category: String,
    val text: String,
    /** "low" | "medium" | "high" for injuries; shown only (Q6). */
    val severity: String? = null,
    /** One of [MemorySource]. */
    val source: String,
    val editedByUser: Boolean,
    /** Set on a short-lived fact: the viewer shows "Until Fri". */
    val expiresAt: Instant? = null,
    /** Sent back in [MemoryPatchRequest] so a stale edit gets 409. */
    val revision: Int,
    val createdAt: Instant,
    val updatedAt: Instant,
)

@Serializable
data class MemoryListResponse(val items: List<MemoryDto>, val count: Int)

/** `PATCH /v1/memories/{id}`: only the fields that change are sent. */
@Serializable
data class MemoryPatchRequest(val revision: Int, val text: String? = null, val category: String? = null)

/** `POST /v1/memories/{id}/undo`: [eventId] is the memory card's id. */
@Serializable
data class MemoryUndoRequest(val eventId: String)

/** [memory] is the restored memory, or null when the undo removed it (undo of a save). */
@Serializable
data class MemoryUndoResponse(val undone: Boolean, val memory: MemoryDto? = null)
