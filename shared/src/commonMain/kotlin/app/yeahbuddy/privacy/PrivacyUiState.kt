// M17: everything Privacy & data shows (s-privacy), worked out here so Android and iOS only draw it (B5): the four
// consent switches, the export row in each of its states, the delete row and which dialog is open.
package app.yeahbuddy.privacy

import app.yeahbuddy.model.account.ConsentKinds
import app.yeahbuddy.testing.TestIds
import kotlinx.datetime.TimeZone
import kotlin.time.Instant

/** One consent switch. [kind] is one of [ConsentKinds]. */
data class PrivacyToggle(
    val kind: String,
    val title: String,
    val subtitle: String,
    val checked: Boolean,
    val testId: String,
    /** iOS ad tracking follows ATT: the row opens iOS Settings instead of switching. */
    val opensSettings: Boolean = false,
)

/** Where the export is. */
enum class ExportPhase {
    /** No export, or the last one expired: "Export my data · JSON". */
    IDLE,

    /** The request is on its way. */
    STARTING,

    /** Queued or running on the server: polled every 3 s while the screen shows. */
    PREPARING,

    /** Done and downloadable until `downloadUntil`. */
    READY,
    DOWNLOADING,

    /** Downloaded and saved on this phone. */
    SAVED,
    FAILED,
}

/** The export row: [title], the [trailing] "JSON" tag, a [status] line under it; [busy] = spinner, taps ignored. */
data class PrivacyExportRow(val title: String, val trailing: String?, val status: String?, val busy: Boolean)

data class PrivacyUiState(
    val toggles: List<PrivacyToggle> = emptyList(),
    /** Under the consent group; names the user's coach. */
    val consentFooter: String = "",
    val export: PrivacyExportRow = PrivacyRows.export(ExportPhase.IDLE),
    val deleteSubtitle: String = "",
    /** Under the delete row after a failed try ("You're offline…", "Couldn't delete…"); null = none. */
    val deleteStatus: String? = null,
    /** DELETE /v1/me is on its way: the row and the dialog's button are disabled. */
    val deleting: Boolean = false,
    /** Show "Delete your account?" (Cancel is the default button). */
    val confirmDelete: Boolean = false,
    /** A guest's extra dialog line under the body; null for an account. */
    val deleteGuestNote: String? = null,
    /** Show the "turn off AI use of health details" dialog. */
    val confirmWithdraw: Boolean = false,
) {
    val consentGroup: String get() = PrivacyText.CONSENT_GROUP
    val dataGroup: String get() = PrivacyText.DATA_GROUP
    val deleteTitle: String get() = PrivacyText.DELETE_TITLE
    val dialogTitle: String get() = PrivacyText.DELETE_DIALOG_TITLE
    val dialogBody: String get() = PrivacyText.DELETE_DIALOG_BODY
    val dialogConfirm: String get() = PrivacyText.DELETE_CONFIRM
    val dialogCancel: String get() = PrivacyText.CANCEL
}

/** The pure rules behind [PrivacyUiState]: which text each switch and each export state shows. */
object PrivacyRows {
    /** The four switches, in the design's order. [on] = the kinds that are on. */
    fun toggles(on: Set<String>, ios: Boolean): List<PrivacyToggle> = listOf(
        PrivacyToggle(
            ConsentKinds.HEALTH_AI,
            PrivacyText.HEALTH_AI_TITLE,
            PrivacyText.HEALTH_AI_SUBTITLE,
            ConsentKinds.HEALTH_AI in on,
            TestIds.PRIVACY_HEALTH_SWITCH,
        ),
        PrivacyToggle(
            ConsentKinds.ANALYTICS,
            PrivacyText.ANALYTICS_TITLE,
            PrivacyText.ANALYTICS_SUBTITLE,
            ConsentKinds.ANALYTICS in on,
            TestIds.PRIVACY_ANALYTICS_SWITCH,
        ),
        PrivacyToggle(
            ConsentKinds.AD_TRACKING,
            PrivacyText.AD_TRACKING_TITLE,
            PrivacyText.adTrackingSubtitle(ios),
            ConsentKinds.AD_TRACKING in on,
            TestIds.PRIVACY_AD_SWITCH,
            opensSettings = ios,
        ),
        PrivacyToggle(
            ConsentKinds.MARKETING_EMAIL,
            PrivacyText.MARKETING_TITLE,
            PrivacyText.MARKETING_SUBTITLE,
            ConsentKinds.MARKETING_EMAIL in on,
            TestIds.PRIVACY_MARKETING_SWITCH,
        ),
    )

    /**
     * The export row. [downloadUntil] (with [zone]) dates a ready file; [offline] replaces the status with "You're
     * offline…"; [ios] has no "Saved to Downloads" (the share sheet saved it wherever the user chose).
     */
    fun export(
        phase: ExportPhase,
        downloadUntil: Instant? = null,
        zone: TimeZone = TimeZone.UTC,
        offline: Boolean = false,
        ios: Boolean = false,
    ): PrivacyExportRow {
        val readyUntil = downloadUntil?.let { PrivacyText.exportReadyUntil(it, zone) }
        val row = when (phase) {
            ExportPhase.IDLE -> PrivacyExportRow(PrivacyText.EXPORT_TITLE, PrivacyText.EXPORT_TRAILING, null, false)

            ExportPhase.STARTING, ExportPhase.PREPARING ->
                PrivacyExportRow(PrivacyText.EXPORT_TITLE, null, PrivacyText.EXPORT_PREPARING, busy = true)

            ExportPhase.READY -> PrivacyExportRow(PrivacyText.EXPORT_READY, null, readyUntil, busy = false)

            ExportPhase.DOWNLOADING -> PrivacyExportRow(PrivacyText.EXPORT_READY, null, readyUntil, busy = true)

            ExportPhase.SAVED ->
                PrivacyExportRow(
                    PrivacyText.EXPORT_READY,
                    null,
                    if (ios) readyUntil else PrivacyText.EXPORT_SAVED,
                    false,
                )

            ExportPhase.FAILED ->
                PrivacyExportRow(
                    PrivacyText.EXPORT_TITLE,
                    PrivacyText.EXPORT_TRAILING,
                    PrivacyText.EXPORT_FAILED,
                    false,
                )
        }
        return if (offline) row.copy(status = PrivacyText.OFFLINE) else row
    }
}
