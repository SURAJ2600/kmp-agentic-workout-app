// Sample chat states for previews and screen tests (the shared stores build the real ones).
package app.yeahbuddy.android.ui.companion

import app.yeahbuddy.companion.ChatBanner
import app.yeahbuddy.companion.ChatBannerKind
import app.yeahbuddy.companion.ChatHeader
import app.yeahbuddy.companion.ChatItem
import app.yeahbuddy.companion.ChatUiState
import app.yeahbuddy.companion.CompanionText
import app.yeahbuddy.companion.PlanCardStatus
import app.yeahbuddy.companion.PlanCardUi
import app.yeahbuddy.companion.PlanRowUi
import app.yeahbuddy.model.companion.SwapReason

internal object ChatPreviewData {
    val header = ChatHeader(emoji = "🦖", name = "Bolt", personaName = "Coach")

    val plan = PlanCardUi(
        cardId = "c1",
        title = "Legs day",
        summary = CompanionText.planSummary(4, 40),
        rows = listOf(
            PlanRowUi("e1", "Barbell squat", CompanionText.planRow(3, 8, 12, "60 kg"), "60 kg", null),
            PlanRowUi("e2", "Romanian deadlift", CompanionText.planRow(3, 8, 12, null), null, null),
            PlanRowUi(
                "e3",
                "Glute bridge",
                CompanionText.planRow(3, 10, 10, null),
                null,
                caution = null,
                swapNote = CompanionText.swapNote("Walking lunge", SwapReason.INJURY, "knee"),
            ),
            PlanRowUi("e4", "Calf raise", CompanionText.planRow(3, 12, 15, null), null, null),
        ),
        status = PlanCardStatus.PROPOSED,
    )

    val conversation = ChatUiState(
        header = header,
        messages = listOf(
            ChatItem.User("m1", "What should I train today?", failed = false),
            ChatItem.Assistant(
                "r1",
                "Here's your plan. Tap Start when you're ready.",
                streaming = false,
                blocked = false,
                reported = false,
                canReport = true,
            ),
            ChatItem.Plan(plan),
        ),
        inputPlaceholder = CompanionText.inputPlaceholder("Bolt"),
        typingText = CompanionText.typing("Bolt"),
        loading = false,
    )

    val empty = conversation.copy(messages = emptyList(), suggestions = CompanionText.SUGGESTIONS)

    val paused = conversation.copy(banner = ChatBanner(ChatBannerKind.PAUSED, CompanionText.paused("Bolt")))
}
