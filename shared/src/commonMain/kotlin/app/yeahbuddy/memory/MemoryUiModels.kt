// What the memory viewer (s-memory) draws (docs/plans/M11-interfaces.md §6). Plain immutable data: Android's ViewModel
// and iOS's @Observable wrapper mirror it. Every text and show/hide rule is decided here (M11 B6), so both apps match.
package app.yeahbuddy.memory

import app.yeahbuddy.model.memory.MemoryCategory
import app.yeahbuddy.model.memory.MemoryDto
import app.yeahbuddy.model.memory.MemorySource
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.daysUntil
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Instant

/** Why the list is (not) shown. */
enum class MemoryGate {
    /** The list (or the empty text) is shown. */
    READY,

    /** No current health consent: the list is hidden; "Review consent" and "Delete all memory" are offered (Q13). */
    NEEDS_CONSENT,

    /** No connection: "You're offline…" with Retry (no phone cache). */
    OFFLINE,

    /** The server doesn't have /v1/memories yet (an older server): "Memory isn't available on this build yet." */
    UNAVAILABLE,

    /** Any other failure: Retry. */
    ERROR,
}

data class MemoryUiState(
    val loading: Boolean = true,
    val gate: MemoryGate = MemoryGate.READY,
    /** "Rex plans with these. Edit or delete anything." */
    val intro: String = "",
    /** "8 items"; null = hidden (not loaded, or none). */
    val countText: String? = null,
    /** Non-empty groups in [MemoryCategory.GROUP_ORDER]. */
    val groups: List<MemoryGroupUi> = emptyList(),
    /** Shown instead of the groups when nothing is saved. */
    val emptyText: String? = null,
    /** "Delete all memory": with any memory, and on the consent gate (Q13). */
    val showClearAll: Boolean = false,
    /** The edit sheet; null = closed. */
    val editing: MemoryEditUi? = null,
    /** The "Delete everything your coach remembers?" dialog. */
    val confirmClearAll: Boolean = false,
    /** An edit is being saved (Save is off). */
    val busy: Boolean = false,
) {
    /** The gate's message; null on READY. */
    val gateText: String?
        get() = when (gate) {
            MemoryGate.NEEDS_CONSENT -> MemoryText.CONSENT_GATE
            MemoryGate.OFFLINE -> MemoryText.OFFLINE
            MemoryGate.UNAVAILABLE -> MemoryText.UNAVAILABLE
            MemoryGate.ERROR -> MemoryText.LOAD_FAILED
            MemoryGate.READY -> null
        }

    /** The gate's button: "Review consent" (send [MemoryStore.onReviewConsent]) or "Retry" ([MemoryStore.refresh]). */
    val gateActionText: String?
        get() = when (gate) {
            MemoryGate.NEEDS_CONSENT -> MemoryText.CONSENT_REVIEW
            MemoryGate.OFFLINE, MemoryGate.ERROR -> MemoryText.RETRY
            MemoryGate.READY, MemoryGate.UNAVAILABLE -> null
        }
}

/** [category] is one of [MemoryCategory.GROUP_ORDER] (test id `memory_group_<category>`). */
data class MemoryGroupUi(val category: String, val title: String, val items: List<MemoryItemUi>)

data class MemoryItemUi(
    val id: String,
    val text: String,
    /** "From chat, 16 Nov". */
    val sourceText: String,
    /** "Until Fri" / "Until 12 Dec" for a short-lived fact; null = no end. */
    val untilText: String?,
    /** Screen-reader labels: "Edit Left knee injured" / "Delete Left knee injured". */
    val editLabel: String,
    val deleteLabel: String,
)

/** The edit sheet. [category] is one of [MemoryCategory.GROUP_ORDER]; [error] shows under the text field. */
data class MemoryEditUi(
    val id: String,
    val text: String,
    val category: String,
    val canSave: Boolean,
    val error: String? = null,
)

sealed interface MemoryEvent {
    /** Show [text] as a toast or snackbar ("This memory was deleted.", …). */
    data class Toast(val text: String) : MemoryEvent

    /** "Review consent" on the gate: open the health consent screen. */
    data object OpenConsent : MemoryEvent
}

/** Memories → the viewer's groups, captions and labels. */
internal object MemoryViewer {
    /** A category's group: "schedule" (Q16) and anything this app doesn't know are listed under Other. */
    fun groupOf(category: String): String = category.takeIf { it in MemoryCategory.GROUP_ORDER } ?: MemoryCategory.OTHER

    /** [today]: the user's date, for "Until …". */
    fun groups(memories: List<MemoryDto>, today: LocalDate, zone: TimeZone): List<MemoryGroupUi> {
        val byGroup = memories.groupBy { groupOf(it.category) }
        return MemoryCategory.GROUP_ORDER.mapNotNull { category ->
            byGroup[category]?.let { items ->
                MemoryGroupUi(category, MemoryText.GROUP_TITLES.getValue(category), items.map { item(it, today, zone) })
            }
        }
    }

    private fun item(m: MemoryDto, today: LocalDate, zone: TimeZone) = MemoryItemUi(
        id = m.id,
        text = m.text,
        sourceText = caption(m, zone),
        untilText = m.expiresAt?.let { MemoryDates.until(it, today, zone) },
        editLabel = MemoryText.editA11y(m.text),
        deleteLabel = MemoryText.deleteA11y(m.text),
    )

    /** Q14: an edit by the user wins over where it came from; an edit's date is the last change. */
    fun caption(m: MemoryDto, zone: TimeZone): String {
        val created = MemoryDates.day(m.createdAt, zone)
        val updated = MemoryDates.day(m.updatedAt, zone)
        return when {
            m.editedByUser || m.source == MemorySource.USER_EDIT -> MemoryText.editedByYou(updated)
            m.source == MemorySource.CONSOLIDATION -> MemoryText.tidiedUp(updated)
            m.source == MemorySource.ONBOARDING -> MemoryText.fromSetup(created)
            m.source == MemorySource.PHOTO -> MemoryText.fromPhoto(created)
            else -> MemoryText.fromChat(created)
        }
    }
}

/** English dates the copy uses ("16 Nov", "Fri"); the app's text is English only. */
internal object MemoryDates {
    /** Up to this many days away an end reads as a weekday ("Until Fri"); later as a date ("Until 12 Dec"), Q25. */
    private const val WEEKDAY_DAYS = 6

    private val MONTHS = listOf("Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec")
    private val WEEKDAYS = listOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun")

    /** "16 Nov". */
    fun day(at: Instant, zone: TimeZone): String = day(at.toLocalDateTime(zone).date)

    /** "Until Fri" when [at] is at most 6 calendar days after [today] in [zone], else "Until 12 Dec". */
    fun until(at: Instant, today: LocalDate, zone: TimeZone): String {
        val date = at.toLocalDateTime(zone).date
        return MemoryText.until(
            if (today.daysUntil(date) <=
                WEEKDAY_DAYS
            ) {
                WEEKDAYS[date.dayOfWeek.ordinal]
            } else {
                day(date)
            },
        )
    }

    private fun day(date: LocalDate) = "${date.day} ${MONTHS[date.month.ordinal]}"
}
