// Every word the memory screens and chips show (docs/plans/M11-interfaces.md §7), in one place so Android and iOS
// show exactly the same text (M11 B6). Dates come in already formatted ("16 Nov", "Fri"); the apps never build copy.
package app.yeahbuddy.memory

import app.yeahbuddy.model.memory.MemoryCategory

@Suppress("TooManyFunctions") // one function per sentence that carries a value
object MemoryText {
    // ---- chat chip ----
    fun chipSaved(text: String) = "Saved: $text"

    fun chipUpdated(text: String) = "Updated: $text"

    fun chipForgot(text: String) = "Forgot: $text"

    const val UNDO = "Undo"
    const val UNDONE = "Undone"

    /** Screen-reader label of a chip. */
    fun chipA11y(text: String) = "Saved to memory: $text"

    const val UNDO_STALE = "This memory changed since. Open Memory to edit it."
    const val UNDO_FAILED = "Couldn't undo. Try again."

    // ---- privacy ----

    /** Privacy & data › Consent footer (M04 copy) with the user's coach; no name yet reads "your coach". */
    fun privacyFooter(name: String?): String {
        val coach = name?.trim()?.ifEmpty { null } ?: "your coach"
        return "Turning off AI use keeps the logger; $coach stops storing health details."
    }

    // ---- profile row ----
    const val PROFILE_ROW = "Memory"

    /** "8 items" / "1 item". */
    fun itemCount(n: Int) = if (n == 1) "1 item" else "$n items"

    // ---- viewer ----
    const val TITLE = "Memory"

    /** "Rex plans with these. …"; a blank name (no coach yet) reads "Your coach plans with these. …". */
    fun intro(name: String) = "${name.trim().ifEmpty { "Your coach" }} plans with these. Edit or delete anything."

    /** Group titles in [MemoryCategory.GROUP_ORDER] order. */
    val GROUP_TITLES: Map<String, String> = mapOf(
        MemoryCategory.INJURY to "Injuries",
        MemoryCategory.GOAL to "Goals",
        MemoryCategory.EQUIPMENT to "Equipment",
        MemoryCategory.PREFERENCE to "Preferences",
        MemoryCategory.DIET to "Diet",
        MemoryCategory.OTHER to "Other",
    )

    fun fromChat(date: String) = "From chat, $date"

    fun fromSetup(date: String) = "From setup, $date"

    fun fromPhoto(date: String) = "From a gym photo, $date"

    fun editedByYou(date: String) = "Edited by you, $date"

    fun tidiedUp(date: String) = "Tidied up by your coach, $date"

    /** "Until Fri" (ends within 6 days) or "Until 12 Dec" (Q25). */
    fun until(day: String) = "Until $day"

    const val EMPTY = "Nothing saved yet. Tell your coach about injuries, gear or goals and they'll show up here."

    // ---- edit sheet ----
    const val EDIT_TITLE = "Edit memory"
    const val CATEGORY = "Category"
    const val SAVE = "Save"
    const val DELETE = "Delete"

    fun editA11y(text: String) = "Edit $text"

    fun deleteA11y(text: String) = "Delete $text"

    // ---- errors ----
    const val DELETED = "This memory was deleted."
    const val CHANGED_ELSEWHERE = "It changed on another device. Showing the latest."

    // ---- delete all ----
    const val CLEAR_ALL = "Delete all memory"
    const val CLEAR_ALL_TITLE = "Delete everything your coach remembers?"
    const val CLEAR_ALL_BODY =
        "Injuries, goals, equipment and preferences are removed on all your devices. Your workouts and chat stay."
    const val CLEAR_ALL_CONFIRM = "Delete all"
    const val CANCEL = "Cancel"

    // ---- consent gate ----
    const val CONSENT_GATE = "Your coach's memory is hidden until you allow AI use of health details."
    const val CONSENT_REVIEW = "Review consent"

    // ---- offline / unavailable ----
    const val OFFLINE = "You're offline. Memory needs a connection."
    const val RETRY = "Retry"
    const val UNAVAILABLE = "Memory isn't available on this build yet."

    /** Any other failure, above Retry (Q24). */
    const val LOAD_FAILED = "Couldn't load your memory."

    // ---- privacy ----

    /** Replaces `privacy_withdraw_body` (Android) and its iOS twin. */
    const val WITHDRAW_BODY = "Your height, weight, age and sex, and everything your coach remembers about you, are " +
        "deleted from this phone and from our servers. Your workouts and other setup answers stay. You can turn this " +
        "on again anytime."
}
