// What the chat screen draws (docs/plans/M10-interfaces.md §6). Plain immutable data: Android's ViewModel and iOS's
// @Observable wrapper just mirror it. Every text and show/hide decision is already made here (M10 B6).
package app.yeahbuddy.companion

import app.yeahbuddy.memory.MemoryText

/** The bar on top: face, name, persona. [showCredits] stays false until M08 sells credits (M10 D2). */
data class ChatHeader(val emoji: String, val name: String, val personaName: String?, val showCredits: Boolean = false)

data class ChatUiState(
    val header: ChatHeader,
    /** Oldest first. */
    val messages: List<ChatItem> = emptyList(),
    val input: String = "",
    val canSend: Boolean = false,
    /** A turn is running (Send is off; Retry and the chips too). */
    val sending: Boolean = false,
    /** Show "{name} is thinking…": a turn runs and no reply text came yet. */
    val typing: Boolean = false,
    val banner: ChatBanner? = null,
    /** The starter chips: only on an empty chat (M10 D14). */
    val suggestions: List<String> = emptyList(),
    /** "1850 / 2000" from 1,800 characters; null = hidden. */
    val inputCounter: String? = null,
    /** "Message Rex". */
    val inputPlaceholder: String = "",
    /** "Rex is thinking…". */
    val typingText: String = "",
    /** The first page of history is loading. */
    val loading: Boolean = true,
    /** Older messages exist: call onLoadOlder() near the top. */
    val canLoadOlder: Boolean = false,
)

sealed interface ChatItem {
    /** Stable list key. */
    val key: String

    /** [failed]: it didn't go through; the FAILED banner's Retry (or a tap on it) sends it again. */
    data class User(val id: String, val text: String, val failed: Boolean) : ChatItem {
        override val key: String get() = id
    }

    /**
     * A reply. [streaming]: text is still arriving (announce it to TalkBack/VoiceOver only once it is false).
     * [blocked]: a moderation notice. [canReport]: long-press / the accessibility action may offer "Report"; [reported]
     * shows the "Reported" caption instead.
     */
    data class Assistant(
        val id: String,
        val text: String,
        val streaming: Boolean,
        val blocked: Boolean,
        val reported: Boolean,
        val canReport: Boolean,
    ) : ChatItem {
        override val key: String get() = id
    }

    data class Plan(val card: PlanCardUi) : ChatItem {
        override val key: String get() = "card:" + card.cardId
    }

    /** M11: the coach saved, changed or forgot a memory during the reply above. */
    data class Memory(val chip: MemoryChipUi) : ChatItem {
        override val key: String get() = "mem:" + chip.cardId
    }
}

enum class ChipState { IDLE, UNDOING, UNDONE }

/** A memory chip under a reply ("Saved: Left knee injured") with Undo (Q9). */
data class MemoryChipUi(
    /** The memory event id (what undo sends). */
    val cardId: String,
    val memoryId: String,
    /** "Saved: Left knee injured". */
    val text: String,
    /** Read once by TalkBack/VoiceOver: "Saved to memory: Left knee injured". */
    val a11yText: String,
    val state: ChipState,
    /** The server still allows it (the memory's newest change, ≤ 7 days, consent current). */
    val canUndo: Boolean,
) {
    /** The "Undo" button (MemoryText.UNDO): off while one is on its way and once it is done. */
    val showUndo: Boolean get() = canUndo && state == ChipState.IDLE

    /** "Undone" once it was. */
    val statusText: String? get() = MemoryText.UNDONE.takeIf { state == ChipState.UNDONE }
}

enum class PlanCardStatus { PROPOSED, STARTING, STARTED }

/** A proposed workout under a reply. Dismissed cards are not listed. */
data class PlanCardUi(
    val cardId: String,
    val title: String,
    /** "5 exercises · about 40 min". */
    val summary: String,
    val rows: List<PlanRowUi>,
    val status: PlanCardStatus,
) {
    /** Start (accent) and Dismiss: until it was started. */
    val showActions: Boolean get() = status != PlanCardStatus.STARTED

    /** Off while a start is on its way (a double tap does nothing). */
    val actionsEnabled: Boolean get() = status == PlanCardStatus.PROPOSED

    /** "Started" once it was. */
    val statusText: String? get() = CompanionText.STARTED.takeIf { status == PlanCardStatus.STARTED }
}

data class PlanRowUi(
    val exerciseId: String,
    /** The exercise Start uses: a swapped row's alternative. */
    val name: String,
    /** "3 × 8–12 · 60 kg" (the weight only when the progression rule knows it). */
    val detail: String,
    /** "60 kg" from the phone's next target; null = unknown (first time). */
    val weightText: String?,
    /** "Careful: may load your knee" on a row kept with its risk (no safe swap); null = none. */
    val caution: String?,
    /** Grey "Safer swap for Barbell Full Squat (knee)" under a swapped row (CompanionText.swapNote); null = no swap. */
    val swapNote: String? = null,
)

enum class ChatBannerKind { OFFLINE, PAUSED, RATE_LIMITED, RECONNECTING, OTHER_DEVICE, FAILED, UNAVAILABLE }

/** [retryMessageId]: the FAILED banner's "Retry" ([actionLabel]) sends that user message again. */
data class ChatBanner(
    val kind: ChatBannerKind,
    val text: String,
    val actionLabel: String? = null,
    val retryMessageId: String? = null,
)

sealed interface ChatEvent {
    /** The report went through: show [message] as a toast. */
    data class ReportSent(val message: String) : ChatEvent

    /** The server needs the health consent again: open the consent screen. */
    data object OpenConsent : ChatEvent

    /** None of the plan's exercises is on this phone: show [message] (a toast or snackbar). */
    data class ExercisesMissing(val message: String) : ChatEvent

    /** A memory chip's Undo didn't go through: show [message] (a toast or snackbar). */
    data class MemoryNotice(val message: String) : ChatEvent
}
