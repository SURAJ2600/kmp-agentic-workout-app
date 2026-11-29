// Privacy & data (s-privacy, M17 S6) as a user sees it, on the JVM with Robolectric: four switches drawn from the
// shared state (each one a whole-row switch with its title and on/off for TalkBack), the export row in its states
// (spinner while preparing, the status line, the JSON tag), turning AI use off asking first, and Delete account:
// red, at least 48 dp, behind "Delete your account?" whose Cancel sends nothing.
package app.yeahbuddy.android.ui.profile

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import app.yeahbuddy.android.ui.theme.YeahBuddyTheme
import app.yeahbuddy.memory.MemoryText
import app.yeahbuddy.model.account.ConsentKinds
import app.yeahbuddy.privacy.ExportPhase
import app.yeahbuddy.privacy.PrivacyRows
import app.yeahbuddy.privacy.PrivacyText
import app.yeahbuddy.privacy.PrivacyUiState
import app.yeahbuddy.testing.TestIds
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Instant

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h891dp")
class PrivacyDetailTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val calls = mutableListOf<String>()
    private val actions = PrivacyActions(
        onToggle = { kind, on -> calls += "$kind:$on" },
        onConfirmWithdraw = { calls += "withdraw" },
        onCancelWithdraw = { calls += "keep" },
        onExport = { calls += "export" },
        onDelete = { calls += "delete" },
        onConfirmDelete = { calls += "confirmDelete" },
        onCancelDelete = { calls += "cancelDelete" },
    )
    private val base = PreviewPrivacy.state.copy(consentFooter = MemoryText.privacyFooter("Bolt"))

    private fun show(state: PrivacyUiState) = compose.setContent {
        YeahBuddyTheme { PrivacyDetail(state, actions, onBack = {}) }
    }

    @Test
    fun given_healthOnly_when_shown_then_fourSwitches_withTheirTextAndState_andTheCoachsName() {
        show(base)

        compose.onNodeWithTag(TestIds.PRIVACY_HEALTH_SWITCH).assertIsOn()
        compose.onNodeWithTag(TestIds.PRIVACY_ANALYTICS_SWITCH).assertIsOff()
        compose.onNodeWithTag(TestIds.PRIVACY_AD_SWITCH).assertIsOff()
        compose.onNodeWithTag(TestIds.PRIVACY_MARKETING_SWITCH).assertIsOff()
        compose.onNodeWithText(PrivacyText.ANALYTICS_SUBTITLE).assertExists()
        compose.onNodeWithText("Measures our ads. Never sold.").assertExists()
        compose.onNodeWithText("Bolt stops storing health details", substring = true).assertExists()
    }

    @Test
    fun given_analyticsOff_when_itsRowIsTapped_then_theStoreIsAskedToTurnItOn() {
        show(base)

        compose.onNodeWithTag(TestIds.PRIVACY_ANALYTICS_SWITCH).performClick()
        compose.onNodeWithTag(TestIds.PRIVACY_HEALTH_SWITCH).performClick()

        assertEquals(listOf("${ConsentKinds.ANALYTICS}:true", "${ConsentKinds.HEALTH_AI}:false"), calls)
    }

    @Test
    fun given_theWithdrawDialog_when_shown_then_itSaysWhatIsDeleted_andOnlyConfirmWithdraws() {
        show(base.copy(confirmWithdraw = true))

        compose.onNodeWithText("deleted from this phone and from our servers", substring = true).assertExists()
        compose.onNodeWithText("Keep on").performClick()
        compose.onNodeWithTag(TestIds.PRIVACY_WITHDRAW_CONFIRM).performClick()

        assertEquals(listOf("keep", "withdraw"), calls)
    }

    @Test
    fun given_noExport_when_shown_then_exportMyDataJson_andATapExports() {
        show(base)

        compose.onNodeWithText(PrivacyText.EXPORT_TITLE).assertExists()
        compose.onNodeWithText(PrivacyText.EXPORT_TRAILING).assertExists()
        compose.onNodeWithTag(TestIds.PRIVACY_EXPORT_STATUS).assertDoesNotExist()
        compose.onNodeWithTag(TestIds.PRIVACY_EXPORT_ROW).performClick()

        assertEquals(listOf("export"), calls)
    }

    @Test
    fun given_preparing_when_shown_then_theStatusLine_andTheRowIgnoresTaps() {
        show(base.copy(export = PrivacyRows.export(ExportPhase.PREPARING)))

        compose.onNodeWithTag(TestIds.PRIVACY_EXPORT_STATUS, useUnmergedTree = true)
            .assertTextEquals("Preparing your file…")
        compose.onNodeWithTag(TestIds.PRIVACY_EXPORT_ROW).assertIsNotEnabled().performClick()

        assertEquals(emptyList(), calls)
    }

    @Test
    fun given_ready_when_shown_then_downloadYourData_readyUntil_andATapDownloads() {
        val until = Instant.parse("2026-12-04T09:30:00Z")
        show(base.copy(export = PrivacyRows.export(ExportPhase.READY, until))) // UTC

        compose.onNodeWithText(PrivacyText.EXPORT_READY).assertExists()
        compose.onNodeWithTag(
            TestIds.PRIVACY_EXPORT_STATUS,
            useUnmergedTree = true,
        ).assertTextEquals("Ready until 4 Dec")
        compose.onNodeWithTag(TestIds.PRIVACY_EXPORT_ROW).performClick()

        assertEquals(listOf("export"), calls)
    }

    @Test
    fun given_saved_when_shown_then_savedToDownloads() {
        show(base.copy(export = PrivacyRows.export(ExportPhase.SAVED)))
        compose.onNodeWithTag(
            TestIds.PRIVACY_EXPORT_STATUS,
            useUnmergedTree = true,
        ).assertTextEquals("Saved to Downloads")
    }

    @Test
    fun given_theDeleteRow_when_shown_then_redTitleAndSubtitle_atLeast48dp_andATapAsks() {
        show(base)

        compose.onNodeWithTag(TestIds.PRIVACY_DELETE_ROW).performScrollTo().assertHeightIsAtLeast(48.dp)
        compose.onNodeWithText(PrivacyText.DELETE_TITLE).assertExists()
        compose.onNodeWithText(base.deleteSubtitle).assertExists()
        compose.onNodeWithTag(TestIds.PRIVACY_DELETE_ROW).performClick()

        assertEquals(listOf("delete"), calls)
    }

    @Test
    fun given_theDeleteDialog_when_cancelled_then_onlyCancel_andConfirmSendsTheDelete() {
        show(base.copy(confirmDelete = true))

        compose.onNodeWithText(PrivacyText.DELETE_DIALOG_TITLE).assertExists()
        compose.onNodeWithText(PrivacyText.DELETE_DIALOG_BODY).assertExists()
        compose.onNodeWithTag(TestIds.PRIVACY_DELETE_CANCEL).assertTextEquals(PrivacyText.CANCEL).performClick()
        compose.onNodeWithTag(
            TestIds.PRIVACY_DELETE_CONFIRM,
        ).assertTextEquals(PrivacyText.DELETE_CONFIRM).performClick()

        assertEquals(listOf("cancelDelete", "confirmDelete"), calls)
    }

    @Test
    fun given_aGuest_when_theDeleteDialogShows_then_itAddsTheOnlyOnThisPhoneLine() {
        show(base.copy(confirmDelete = true, deleteGuestNote = PrivacyText.DELETE_GUEST_NOTE))

        compose.onNodeWithText(PrivacyText.DELETE_DIALOG_BODY).assertExists()
        compose.onNodeWithText(PrivacyText.DELETE_GUEST_NOTE).assertExists()
    }

    @Test
    fun given_deleting_when_shown_then_theRowIsDisabled() {
        show(base.copy(deleting = true))
        compose.onNodeWithTag(TestIds.PRIVACY_DELETE_ROW).performScrollTo().assertIsNotEnabled()
    }

    @Test
    fun given_aFailedDeleteOffline_when_shown_then_youreOfflineUnderTheRow() {
        show(base.copy(deleteStatus = PrivacyText.OFFLINE))

        compose.onNodeWithText(PrivacyText.OFFLINE).performScrollTo().assertExists()
    }
}
