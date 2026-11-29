// Every word the Privacy & data screen, the delete dialog, the deleting notice and the companion reset alert show
// (docs/plans/M17-interfaces.md §4), in one place so Android and iOS show exactly the same text (M17 B5). The apps
// read these; they never build copy or format the dates themselves.
package app.yeahbuddy.privacy

import app.yeahbuddy.memory.MemoryDates
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Instant

object PrivacyText {
    // ---- group "Consent" ----
    const val CONSENT_GROUP = "Consent"
    const val HEALTH_AI_TITLE = "AI use of health details"
    const val HEALTH_AI_SUBTITLE = "Injuries, pain and diet in chat and memory"
    const val ANALYTICS_TITLE = "Usage analytics"
    const val ANALYTICS_SUBTITLE = "Anonymous, to improve the app"
    const val AD_TRACKING_TITLE = "Ad tracking"
    const val MARKETING_TITLE = "Marketing emails"
    const val MARKETING_SUBTITLE = "Tips and offers. Service emails always arrive."

    /** iOS manages ad tracking in its own Settings (ATT), so its row says so. */
    fun adTrackingSubtitle(ios: Boolean) = if (ios) "Managed in iOS Settings" else "Measures our ads. Never sold."

    // ---- group "Your data" ----
    const val DATA_GROUP = "Your data"
    const val EXPORT_TITLE = "Export my data"
    const val EXPORT_TRAILING = "JSON"
    const val EXPORT_PREPARING = "Preparing your file…"
    const val EXPORT_READY = "Download your data"
    const val EXPORT_FAILED = "Export failed. Try again."

    /** Android only: the file went to Downloads (iOS opens the share sheet instead). */
    const val EXPORT_SAVED = "Saved to Downloads"
    const val OFFLINE = "You're offline. Connect and try again."

    /** "Ready until 4 Dec": the last day the export can be downloaded, in the user's [zone]. */
    fun exportReadyUntil(downloadUntil: Instant, zone: TimeZone) = "Ready until ${MemoryDates.day(downloadUntil, zone)}"

    // ---- delete account ----
    const val DELETE_TITLE = "Delete account"

    /** The row's subtitle names the store the subscription was bought in. */
    fun deleteSubtitle(ios: Boolean) =
        "Removes workouts, chats and memories within 30 days. Cancel your subscription in " +
            "${if (ios) "the App Store" else "Google Play"} first."

    const val DELETE_DIALOG_TITLE = "Delete your account?"
    const val DELETE_DIALOG_BODY = "Your workouts, chats and memories are removed within 30 days, and you're signed " +
        "out on every device. This can't be undone. Deleting doesn't cancel a subscription."

    /** A guest's dialog adds this under the body: nothing of theirs is on a server to come back to. */
    const val DELETE_GUEST_NOTE = "You're not signed in, so your workouts are only on this phone. Deleting removes " +
        "them for good."

    /** Under the delete row when the server refused (not offline); the row can be tapped again. */
    const val DELETE_FAILED = "Couldn't delete your account. Try again."

    /** Destructive button; [CANCEL] is the default one. */
    const val DELETE_CONFIRM = "Delete account"
    const val CANCEL = "Cancel"

    /**
     * Signing in during the 30 days on a phone that never saw the deletion's date (the server's 401 has none): the
     * notice's first sentence only.
     */
    const val DELETING_NOTICE = "This account is being deleted."

    /** After deleting, and on sign-in during the 30 days: "… It'll be gone by 27 Dec 2026." */
    fun deletingNotice(dueAt: Instant, zone: TimeZone) =
        "$DELETING_NOTICE It'll be gone by ${MemoryDates.day(dueAt, zone)} " +
            "${dueAt.toLocalDateTime(zone).year}."

    // ---- companion reset alert ----
    fun resetTitle(name: String) = "Reset ${name.trim()}?"

    const val RESET_BODY = "Chat history, name and style are deleted. Your workout log stays."
    const val RESET_KEEP_MEMORY = "Reset companion"
    const val RESET_DELETE_MEMORY = "Reset and delete memory"
}
