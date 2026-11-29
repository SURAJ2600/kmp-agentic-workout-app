// Every word the companion screens show (docs/plans/M10-interfaces.md §7), and the small formatting rules around them,
// in one place so Android and iOS show exactly the same text (M10 B6). The apps read these; they never build copy.
package app.yeahbuddy.companion

import app.yeahbuddy.model.companion.ReportReason
import app.yeahbuddy.model.companion.SwapReason

@Suppress("TooManyFunctions") // one function per sentence that carries a value
object CompanionText {
    /** Used wherever the coach's name is shown before the user typed one. */
    const val DEFAULT_NAME = "Your coach"

    // ---- consent ----
    const val CONSENT_EXTRA = "Your coach sends your messages and health details (like injuries) to our AI provider " +
        "to answer. The provider keeps nothing and never trains on them."
    const val CONSENT_DECLINED_TITLE = "Your coach needs your OK"
    const val CONSENT_DECLINED_BODY =
        "To plan around injuries, the coach uses your health details. Logging works without it."
    const val CONSENT_REVIEW = "Review consent"

    // ---- setup ----
    const val SETUP_TITLE = "Create your companion"
    const val EDIT_TITLE = "Edit companion"
    const val NAME_LABEL = "Name"
    const val NAME_PLACEHOLDER = "e.g. Rex"
    const val FACE_LABEL = "Face"
    const val STYLE_LABEL = "Coach style"
    const val SAVE = "Save companion"

    /** Not in the M10 copy list (flagged in the S6 report): a save or load that failed. */
    const val SETUP_FAILED = "Couldn't save your companion. Try again."
    const val SETUP_LOAD_FAILED = "Couldn't load the personas. Try again."

    /** "🦖 Rex: Let's get moving." (a blank name reads "Your coach"). */
    fun preview(emoji: String, name: String, sampleLine: String): String = "$emoji ${displayName(name)}: $sampleLine"

    // ---- Profile › Coach (opens "Edit companion") ----
    const val PROFILE_COACH_ROW = "Coach"

    // ---- M17 Reset companion (s-companion-settings): the last row on "Edit companion", then a 3-choice alert ----
    const val RESET_ROW = "Reset companion"
    const val RESET_HINT = "Clears name, style and chat. Memory is kept unless you choose."

    fun resetTitle(name: String) = "Reset ${displayName(name)}?"

    const val RESET_BODY = "Chat history, name and style are deleted. Your workout log stays."
    const val RESET_KEEP_MEMORY = "Reset companion"
    const val RESET_DELETE_MEMORY = "Reset and delete memory"
    const val RESET_CANCEL = "Cancel"
    const val RESET_FAILED = "Couldn't reset your companion. Try again."

    /** "🦖 Rex · Friend"; "🦖 Rex" while the style's name isn't known yet. */
    fun coachRowValue(emoji: String, name: String, styleName: String?): String =
        "$emoji ${displayName(name)}" + (styleName?.trim()?.ifEmpty { null }?.let { " · $it" } ?: "")

    // ---- chat ----
    val SUGGESTIONS = listOf("What should I train today?", "Plan a 30-minute workout", "How did my last week go?")
    const val EDIT_COMPANION = "Edit companion"

    /** Not in the M10 copy list (flagged in the S8 report): screen-reader labels of the icon-only buttons. */
    const val SEND = "Send"
    const val MENU = "Companion menu"

    /** Not in the M10 copy list (QA M10 bug 2): under a message that didn't go through; a tap sends it again. */
    const val NOT_SENT = "Not sent. Tap to retry."

    fun inputPlaceholder(name: String) = "Message ${displayName(name)}"

    fun typing(name: String) = "${displayName(name)} is thinking…"

    /** Shown under the input from [ChatRules.COUNTER_FROM] characters: "1850 / 2000". */
    fun inputCounter(length: Int, max: Int) = "$length / $max"

    // ---- plan card ----
    const val START = "Start"
    const val DISMISS = "Dismiss"
    const val STARTED = "Started"

    /** Not in the M10 copy list (flagged in the S8 report): a card longer than [ChatRules.PLAN_ROWS_SHOWN] rows. */
    const val SHOW_ALL = "Show all"
    const val NO_EXERCISES_HERE = "These exercises aren't on this phone yet. Refresh the library."

    /** "5 exercises · about 40 min" ("1 exercise" for one; no minutes when unknown). */
    fun planSummary(exercises: Int, minutes: Int?): String {
        val count = if (exercises == 1) "1 exercise" else "$exercises exercises"
        return if (minutes == null) count else "$count · about $minutes min"
    }

    /** "3 × 8–12", "3 × 10" when both ends are equal, plus " · 60 kg" when the next weight is known. */
    fun planRow(sets: Int, repMin: Int, repMax: Int, weight: String?): String {
        val reps = if (repMin == repMax) "$repMin" else "$repMin–$repMax"
        return "$sets × $reps" + (weight?.let { " · $it" } ?: "")
    }

    fun caution(text: String) = "Careful: $text"

    /**
     * A swapped row (D25, M11) shows the exercise Start uses, with this grey line naming the one it replaced (the owner,
     * 2026-11-26): "Safer swap for Barbell Full Squat (knee)" / "Swap for Barbell Bench Press (gear you have)".
     * [area] null (cards saved before M11) leaves it out. No "Careful" on that row: the risky exercise is gone.
     */
    fun swapNote(replaced: String, reason: String?, area: String?): String = when (reason) {
        SwapReason.EQUIPMENT -> "Swap for $replaced (gear you have)"
        else -> "Safer swap for $replaced" + (area?.let { " ($it)" } ?: "")
    }

    // ---- banners ----
    const val RETRY = "Retry"

    fun offline(name: String) = "You're offline. ${displayName(name)} needs a connection."

    fun paused(name: String) = "${displayName(name)} is taking a short break. Try again in a minute."

    fun rateLimited(seconds: Long) = "That's a lot of messages — wait $seconds s."

    const val RECONNECTING = "Reconnecting…"
    const val OTHER_DEVICE = "Your coach is still answering on another device."

    fun failed(name: String) = "${displayName(name)} couldn't answer just now."

    const val UNAVAILABLE = "The coach isn't available on this build yet."

    // ---- report ----
    const val REPORT_TITLE = "Report this reply"
    const val REPORT_COMMENT = "Add a comment (optional)"
    const val REPORT_SEND = "Send report"
    const val REPORT_THANKS = "Thanks — we'll review it."
    const val REPORTED = "Reported"

    /** The five reasons in the order the sheet lists them, with their labels. */
    val REPORT_REASONS: List<Pair<String, String>> = listOf(
        ReportReason.UNSAFE to "Unsafe",
        ReportReason.WRONG to "Wrong",
        ReportReason.OFFENSIVE to "Offensive",
        ReportReason.NOT_HELPFUL to "Not helpful",
        ReportReason.OTHER to "Other",
    )

    // ---- notices the server writes (kept here so tests and the apps can recognise them) ----
    const val SELF_HARM_NOTICE = "I can't help with that here. If you're thinking about hurting yourself, please " +
        "reach out now — call 112 in the EU or your local emergency number, or contact a crisis line."
    const val CONTENT_FILTER_NOTICE = "I can't answer that one. Let's get back to training."

    fun displayName(name: String): String = name.trim().ifEmpty { DEFAULT_NAME }
}

/** Limits and show/hide thresholds of the chat input. */
object ChatRules {
    /** The counter appears from this many characters. */
    const val COUNTER_FROM = 1800

    /** A plan card shows this many exercise rows, then "Show all" (M10 §4 small screens). */
    const val PLAN_ROWS_SHOWN = 6

    /** Messages per history page. */
    const val PAGE_SIZE = 30
}
