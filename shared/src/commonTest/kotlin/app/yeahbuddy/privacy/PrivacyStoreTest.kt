// Privacy & data (M17 S5) over the real session, profile repository and a fake API, in virtual time: the four switches
// (opt-in, recorded and kept after reopening), the export row through every state with polling every 3 s only while
// the screen shows and the export is open (resumed on reopen: rule 8), offline and failed exports, the save hand-off,
// and Delete account behind its dialog. Writes survive the screen closing right after the tap.
package app.yeahbuddy.privacy

import app.yeahbuddy.auth.AuthUser
import app.yeahbuddy.model.account.AuthProvider
import app.yeahbuddy.model.account.ConsentDto
import app.yeahbuddy.model.account.ConsentKinds
import app.yeahbuddy.model.account.ConsentUpdateItem
import app.yeahbuddy.model.account.ConsentUpdateRequest
import app.yeahbuddy.model.account.DataRequestStatus
import app.yeahbuddy.profile.ProfileRepository
import app.yeahbuddy.session.SessionState
import app.yeahbuddy.session.SessionStore
import app.yeahbuddy.testing.FakeBackend
import app.yeahbuddy.testing.ProfileTestGraph
import app.yeahbuddy.testing.TestClock
import app.yeahbuddy.testing.TestIds
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.TimeZone
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PrivacyStoreTest {
    private var graph = ProfileTestGraph(AuthUser("u1", AuthProvider.GOOGLE, "sam@example.test"), unconfined = true)
        .apply { auth.consentGiven("u1") }
    private val backend get() = graph.backend
    private val events = mutableListOf<PrivacyEvent>()
    private val saved = mutableListOf<ExportFile>()
    private var saveOutcome = ExportSaveOutcome.SAVED

    private lateinit var profiles: ProfileRepository
    private lateinit var session: SessionStore

    private fun TestScope.signedIn() {
        profiles = graph.repository(backgroundScope)
        session = graph.session(backgroundScope, profiles)
        runCurrent()
    }

    /** Opens the screen ([screen]: its own scope, cancelled when it closes). */
    private fun TestScope.privacy(screen: CoroutineScope = backgroundScope, ios: Boolean = false): PrivacyStore {
        if (!::session.isInitialized) signedIn()
        return PrivacyStore(
            session = session,
            profiles = profiles,
            repo = PrivacyRepository(backend.api(graph.auth.auth)) { "export-key" },
            saver = { file ->
                saved += file
                saveOutcome
            },
            appScope = backgroundScope,
            ios = ios,
            coachName = { "Rex" },
            zones = { TimeZone.UTC },
            clock = TestClock(ProfileTestGraph.NOW.toEpochMilliseconds(), testScheduler),
            scope = screen,
        ).also { store ->
            backgroundScope.launch { store.events.collect { events += it } }
            store.onVisible()
            runCurrent()
        }
    }

    /** A screen's own scope, on the test's clock; cancelling it is closing the screen. */
    private fun TestScope.screenScope() = CoroutineScope(StandardTestDispatcher(testScheduler) + Job())

    private val PrivacyStore.ui get() = state.value
    private val PrivacyStore.exportRow get() = state.value.export

    private fun polls() = backend.routes().count { it == "GET /v1/me/data-requests" }

    private fun TestScope.wait(seconds: Int) {
        advanceTimeBy(seconds * 1_000L + 1)
        runCurrent()
    }

    private fun sentConsents(): List<ConsentUpdateItem> =
        backend.bodiesOf("PUT /v1/me/consents").flatMap { Json.decodeFromString<ConsentUpdateRequest>(it).items }

    // ---- switches ----

    @Test
    fun given_nothingAnswered_when_opened_then_fourSwitchesInOrder_allOff_withTheApprovedText() = runTest {
        val ui = privacy().ui

        assertEquals(
            listOf(
                ConsentKinds.HEALTH_AI,
                ConsentKinds.ANALYTICS,
                ConsentKinds.AD_TRACKING,
                ConsentKinds.MARKETING_EMAIL,
            ),
            ui.toggles.map { it.kind },
        )
        assertEquals(
            listOf("AI use of health details", "Usage analytics", "Ad tracking", "Marketing emails"),
            ui.toggles.map { it.title },
        )
        assertEquals(
            listOf(
                "Injuries, pain and diet in chat and memory",
                "Anonymous, to improve the app",
                "Measures our ads. Never sold.",
                "Tips and offers. Service emails always arrive.",
            ),
            ui.toggles.map { it.subtitle },
        )
        assertTrue(ui.toggles.none { it.checked }) // opt-in: never answered = off
        assertEquals(
            listOf(
                TestIds.PRIVACY_HEALTH_SWITCH,
                TestIds.PRIVACY_ANALYTICS_SWITCH,
                TestIds.PRIVACY_AD_SWITCH,
                TestIds.PRIVACY_MARKETING_SWITCH,
            ),
            ui.toggles.map { it.testId },
        )
        assertEquals("Consent" to "Your data", ui.consentGroup to ui.dataGroup)
        assertEquals(
            "Removes workouts, chats and memories within 30 days. Cancel your subscription in Google Play first.",
            ui.deleteSubtitle,
        )
        assertTrue(ui.consentFooter.contains("Rex"))
    }

    @Test
    fun given_analyticsTurnedOn_when_theScreenClosesAtOnce_andIsReopened_then_itWasRecorded_andIsStillOn() = runTest {
        val screen = screenScope()
        privacy(screen).onToggle(ConsentKinds.ANALYTICS, on = true)
        screen.cancel() // closed right after the tap
        runCurrent()

        assertEquals(listOf(ConsentUpdateItem("analytics", true, "analytics-2026-11")), sentConsents())
        val reopened = privacy()
        assertTrue(reopened.ui.toggles.single { it.kind == ConsentKinds.ANALYTICS }.checked)
        assertFalse(reopened.ui.toggles.single { it.kind == ConsentKinds.MARKETING_EMAIL }.checked)
    }

    @Test
    fun given_marketingGrantedOnAnotherPhone_when_opened_then_theHistoryIsReadAgain_andItIsOn() = runTest {
        backend.consents += ConsentDto(
            ConsentKinds.MARKETING_EMAIL,
            granted = true,
            policyVersion = "marketing-2026-11",
            createdAt = FakeBackend.created,
        )

        val store = privacy()

        assertTrue(store.ui.toggles.single { it.kind == ConsentKinds.MARKETING_EMAIL }.checked)
    }

    @Test
    fun given_theHealthSwitch_when_turnedOn_then_consentOpens_andWhenTurnedOff_itAsksFirst_thenWithdraws() = runTest {
        val store = privacy()

        store.onToggle(ConsentKinds.HEALTH_AI, on = true)
        runCurrent()
        assertEquals(listOf<PrivacyEvent>(PrivacyEvent.OpenHealthConsent), events)
        assertEquals(emptyList(), sentConsents())

        store.onToggle(ConsentKinds.HEALTH_AI, on = false)
        assertTrue(store.ui.confirmWithdraw)
        assertEquals(emptyList(), sentConsents())

        store.onConfirmWithdraw()
        runCurrent()
        assertFalse(store.ui.confirmWithdraw)
        assertEquals(listOf(ConsentUpdateItem("health_ai", false, "health-ai-2026-11")), sentConsents())
    }

    @Test
    fun given_iOS_when_adTrackingIsTapped_then_iOSSettingsOpen_andNothingIsRecorded() = runTest {
        val store = privacy(ios = true)
        val ad = store.ui.toggles.single { it.kind == ConsentKinds.AD_TRACKING }

        store.onToggle(ConsentKinds.AD_TRACKING, on = true)
        runCurrent()

        assertTrue(ad.opensSettings)
        assertEquals("Managed in iOS Settings", ad.subtitle)
        assertTrue(store.ui.deleteSubtitle.contains("the App Store"))
        assertEquals(listOf<PrivacyEvent>(PrivacyEvent.OpenAdSettings), events)
        assertEquals(emptyList(), sentConsents())
    }

    // ---- export ----

    @Test
    fun given_noExport_when_exportTapped_then_preparing_pollsEvery3s_thenReady_thenSavedToDownloads() = runTest {
        val store = privacy()
        assertEquals(PrivacyExportRow("Export my data", "JSON", null, busy = false), store.exportRow)

        store.onExport()
        runCurrent()
        assertEquals(PrivacyExportRow("Export my data", null, "Preparing your file…", busy = true), store.exportRow)
        assertEquals(
            listOf("export-key"),
            backend.requests.filter { (r, _) -> r.url.encodedPath.endsWith("export") }
                .map { (r, _) -> r.headers["Idempotency-Key"] },
        )
        val before = polls()

        wait(3)
        assertEquals(before + 1, polls()) // still queued: asked again after 3 s
        backend.finishExport()
        wait(3)

        assertEquals(PrivacyExportRow("Download your data", null, "Ready until 4 Dec", busy = false), store.exportRow)
        wait(9)
        assertEquals(before + 2, polls()) // done: polling stopped

        store.onExport()
        runCurrent()
        assertEquals(FakeBackend.EXPORT_FILE_NAME, saved.single().fileName)
        assertEquals(FakeBackend.EXPORT_BODY, saved.single().bytes.decodeToString())
        assertEquals("Saved to Downloads", store.exportRow.status)
    }

    @Test
    fun given_anExportPreparing_when_theScreenIsHidden_then_pollingStops_andShowingItAgainResumes() = runTest {
        val store = privacy()
        store.onExport()
        runCurrent()

        store.onHidden()
        val hidden = polls()
        wait(30)
        assertEquals(hidden, polls())

        backend.finishExport()
        store.onVisible()
        runCurrent()
        assertEquals("Download your data", store.exportRow.title)
    }

    @Test
    fun given_anExportStartedBefore_when_theScreenIsReopened_then_itShowsPreparing_andPollsUntilDone() = runTest {
        val first = screenScope()
        privacy(first).onExport()
        runCurrent()
        first.cancel() // the app was closed while preparing

        val reopened = privacy()
        assertEquals("Preparing your file…", reopened.exportRow.status)
        backend.finishExport()
        wait(3)

        assertEquals("Ready until 4 Dec", reopened.exportRow.status)
        assertEquals(1, backend.routes().count { it == "POST /v1/me/export" })
    }

    @Test
    fun given_theExportFailed_when_shown_then_exportFailedTryAgain_andATapStartsANewOne() = runTest {
        val store = privacy()
        store.onExport()
        runCurrent()
        backend.finishExport(DataRequestStatus.FAILED)
        wait(3)

        assertEquals(
            PrivacyExportRow("Export my data", "JSON", "Export failed. Try again.", busy = false),
            store.exportRow,
        )

        store.onExport()
        runCurrent()
        assertEquals(2, backend.routes().count { it == "POST /v1/me/export" })
        assertEquals("Preparing your file…", store.exportRow.status)
    }

    @Test
    fun given_offline_when_exportTapped_then_youreOffline_andNothingWasQueued() = runTest {
        val store = privacy()
        backend.offlineNext("POST /v1/me/export")

        store.onExport()
        runCurrent()

        assertEquals("You're offline. Connect and try again.", store.exportRow.status)
        assertFalse(store.exportRow.busy)
        assertEquals(emptyList(), backend.dataRequests.toList())
    }

    @Test
    fun given_aPhoneThatAsksWhereToSave_when_downloaded_then_theScreenGetsTheFile_andItsAnswerShows() = runTest {
        saveOutcome = ExportSaveOutcome.NEEDS_PICKER
        val store = privacy()
        store.onExport()
        runCurrent()
        backend.finishExport()
        wait(3)

        store.onExport()
        runCurrent()
        val save = assertIs<PrivacyEvent.SaveExport>(events.single())
        assertEquals(FakeBackend.EXPORT_FILE_NAME, save.file.fileName)
        assertTrue(store.exportRow.busy)

        store.onExportSaved(saved = true)
        assertEquals("Saved to Downloads", store.exportRow.status)
    }

    // ---- delete account ----

    @Test
    fun given_deleteTapped_when_cancelled_then_nothingIsSent() = runTest {
        val store = privacy()

        store.onDelete()
        assertTrue(store.ui.confirmDelete)
        assertEquals(
            listOf("Delete your account?", "Delete account", "Cancel"),
            listOf(store.ui.dialogTitle, store.ui.dialogConfirm, store.ui.dialogCancel),
        )
        store.onCancelDelete()
        store.onConfirmDelete() // a late tap after Cancel does nothing
        runCurrent()

        assertFalse(store.ui.confirmDelete)
        assertFalse("DELETE /v1/me" in backend.routes())
    }

    @Test
    fun given_deleteConfirmed_when_accepted_then_welcomeWithTheNotice() = runTest {
        val store = privacy()

        store.onDelete()
        store.onConfirmDelete()
        runCurrent()

        assertEquals(SessionState.Welcome, session.state.value)
        assertEquals("This account is being deleted. It'll be gone by 18 Dec 2026.", session.welcomeNotice.value)
    }

    @Test
    fun given_offline_when_deleteConfirmed_then_youreOffline_andStillSignedIn() = runTest {
        val store = privacy()
        backend.offlineNext("DELETE /v1/me")

        store.onDelete()
        store.onConfirmDelete()
        runCurrent()

        assertEquals("You're offline. Connect and try again.", store.ui.deleteStatus)
        assertFalse(store.ui.deleting)
        assertIs<SessionState.Ready>(session.state.value)
        assertNull(session.welcomeNotice.value)
    }

    @Test
    fun given_aServerError_when_deleteConfirmed_then_couldntDeleteTryAgain_andTheRowIsEnabled() = runTest {
        val store = privacy()
        backend.failNext("DELETE /v1/me", HttpStatusCode.InternalServerError)

        store.onDelete()
        store.onConfirmDelete()
        runCurrent()

        assertEquals("Couldn't delete your account. Try again.", store.ui.deleteStatus)
        assertFalse(store.ui.deleting)
        assertIs<SessionState.Ready>(session.state.value)
    }

    @Test
    fun given_anAccount_when_deleteTapped_then_theDialogHasNoGuestNote() = runTest {
        val store = privacy()

        store.onDelete()

        assertNull(store.ui.deleteGuestNote)
    }

    @Test
    fun given_aGuest_when_deleteTapped_then_theDialogSaysTheWorkoutsAreOnlyOnThisPhone() = runTest {
        graph = ProfileTestGraph(AuthUser("guest-1", AuthProvider.ANONYMOUS), unconfined = true)
        val store = privacy()

        store.onDelete()

        assertEquals(
            "You're not signed in, so your workouts are only on this phone. Deleting removes them for good.",
            store.ui.deleteGuestNote,
        )
    }
}
