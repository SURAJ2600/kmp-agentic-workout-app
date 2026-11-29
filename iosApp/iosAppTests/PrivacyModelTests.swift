// The Swift glue around the shared PrivacyStore (M17): the screen's rows follow the Store's state (and a tap's change
// is read at once, so a closed dialog never comes back), taps and the screen's visible/hidden calls reach the Store,
// and the three events do iOS's part: s-consent, iOS Settings, and the downloaded export through the share sheet back
// to the Store. Plus the welcome pages' one-time notice on RootModel. The rules themselves (which rows, which text,
// polling, delete) are tested in :shared (PrivacyStoreTest).
import Foundation
import Shared
import Testing
@testable import YeahBuddy

@MainActor
struct PrivacyModelTests {
    private final class Recorder {
        var settingsOpened = 0
        var consentOpened = 0
        var written: [String] = []
    }

    private let recorder = Recorder()

    private func model(
        _ source: FakePrivacySource,
        write: ((ExportFile) throws -> URL)? = nil
    ) -> PrivacyModel {
        let recorder = recorder
        let model = PrivacyModel(
            store: source,
            openSettings: { recorder.settingsOpened += 1 },
            writeExport: write ?? { file in
                recorder.written.append(file.fileName)
                return URL(fileURLWithPath: NSTemporaryDirectory()).appending(path: file.fileName)
            }
        )
        model.onOpenConsent = { recorder.consentOpened += 1 }
        return model
    }

    private var exportFile: ExportFile {
        ExportFile(fileName: "yeahbuddy-export.json", bytes: KotlinByteArray(size: 2))
    }

    // MARK: - Rows

    @Test func rows_render_from_the_stores_state() async {
        let source = FakePrivacySource(PrivacyPreviewData.state(on: [ConsentKinds.shared.HEALTH_AI]))
        let model = model(source)
        let observing = Task { await model.observeState() }

        let toggles = model.state.toggles
        #expect(toggles.map(\.kind) == [
            ConsentKinds.shared.HEALTH_AI, ConsentKinds.shared.ANALYTICS, ConsentKinds.shared.AD_TRACKING,
            ConsentKinds.shared.MARKETING_EMAIL,
        ])
        #expect(toggles.map(\.checked) == [true, false, false, false])
        // iOS: ad tracking is a row to iOS Settings, with the shared text.
        #expect(toggles[2].opensSettings)
        #expect(toggles[2].subtitle == PrivacyText.shared.adTrackingSubtitle(ios: true))
        #expect(model.state.export.title == PrivacyText.shared.EXPORT_TITLE)
        #expect(model.state.deleteSubtitle == PrivacyText.shared.deleteSubtitle(ios: true))

        source.emit(PrivacyPreviewData.state(export: PrivacyPreviewData.preparing))
        await waitUntil { model.state.export.busy }

        #expect(model.state.export.status == PrivacyText.shared.EXPORT_PREPARING)
        observing.cancel()
    }

    // MARK: - Taps

    @Test func taps_and_visibility_reach_the_store() {
        let source = FakePrivacySource()
        let model = model(source)

        model.visible()
        model.toggle(ConsentKinds.shared.ANALYTICS, on: true)
        model.export()
        model.confirmWithdraw()
        model.cancelWithdraw()
        model.hidden()

        #expect(source.calls == [
            "visible", "toggle:analytics:true", "export", "confirmWithdraw", "cancelWithdraw", "hidden",
        ])
    }

    @Test func delete_asks_then_confirm_reaches_the_store() {
        let source = FakePrivacySource()
        let model = model(source)

        source.next = PrivacyPreviewData.state(confirmDelete: true) // the Store opens the dialog synchronously
        model.delete()
        #expect(model.state.confirmDelete)

        source.next = PrivacyPreviewData.state(deleting: true)
        model.confirmDelete()

        #expect(source.calls == ["delete", "confirmDelete"])
        #expect(!model.state.confirmDelete) // read at once: the alert doesn't come back
        #expect(model.state.deleting)
    }

    @Test func delete_message_adds_the_guest_line_only_for_a_guest() {
        let note = PrivacyText.shared.DELETE_GUEST_NOTE
        let account = model(FakePrivacySource(PrivacyPreviewData.state(confirmDelete: true)))
        let guest = model(FakePrivacySource(PrivacyPreviewData.state(confirmDelete: true, deleteGuestNote: note)))

        #expect(account.deleteMessage == PrivacyText.shared.DELETE_DIALOG_BODY)
        #expect(guest.deleteMessage == PrivacyText.shared.DELETE_DIALOG_BODY + "\n\n" + note)
    }

    @Test func delete_cancel_closes_the_dialog() {
        let source = FakePrivacySource(PrivacyPreviewData.state(confirmDelete: true))
        let model = model(source)

        source.next = PrivacyPreviewData.state(confirmDelete: false)
        model.cancelDelete()

        #expect(source.calls == ["cancelDelete"])
        #expect(!model.state.confirmDelete)
    }

    // MARK: - Events

    @Test func health_on_opens_consent_and_ad_tracking_opens_settings() async {
        let source = FakePrivacySource()
        let model = model(source)
        let observing = Task { await model.observeEvents() }

        source.send(PrivacyEventOpenHealthConsent.shared)
        source.send(PrivacyEventOpenAdSettings.shared)
        await waitUntil { recorder.settingsOpened == 1 }

        #expect(recorder.consentOpened == 1)
        #expect(recorder.settingsOpened == 1)
        observing.cancel()
    }

    @Test func save_export_opens_the_share_sheet_then_tells_the_store_it_was_saved() async {
        let source = FakePrivacySource()
        let model = model(source)
        let observing = Task { await model.observeEvents() }

        source.send(PrivacyEventSaveExport(file: exportFile))
        await waitUntil { model.share != nil }

        #expect(recorder.written == ["yeahbuddy-export.json"])
        #expect(model.share?.url.lastPathComponent == "yeahbuddy-export.json")
        #expect(source.calls.isEmpty) // waiting for the user

        model.shareFinished(completed: true)
        model.shareFinished(completed: false) // the sheet's dismissal reports too: only the first counts

        #expect(model.share == nil)
        #expect(source.calls == ["saved:true"])
        observing.cancel()
    }

    @Test func a_cancelled_share_sheet_leaves_the_download_offered() async {
        let source = FakePrivacySource()
        let model = model(source)
        let observing = Task { await model.observeEvents() }

        source.send(PrivacyEventSaveExport(file: exportFile))
        await waitUntil { model.share != nil }
        model.shareFinished(completed: false)

        #expect(source.calls == ["saved:false"])
        observing.cancel()
    }

    @Test func an_export_that_cant_be_written_is_reported_not_saved() async {
        struct DiskFull: Swift.Error {}
        let source = FakePrivacySource()
        let model = model(source, write: { _ in throw DiskFull() })
        let observing = Task { await model.observeEvents() }

        source.send(PrivacyEventSaveExport(file: exportFile))
        await waitUntil { !source.calls.isEmpty }

        #expect(model.share == nil)
        #expect(source.calls == ["saved:false"])
        observing.cancel()
    }

    @Test func the_real_writer_puts_the_bytes_in_a_temporary_file() throws {
        let bytes = KotlinByteArray(size: 3)
        bytes.set(index: 0, value: 0x7B) // {
        bytes.set(index: 1, value: 0x7D) // }
        bytes.set(index: 2, value: 0x0A)
        let url = try PrivacyModel.writeTemporaryFile(ExportFile(fileName: "privacy-test.json", bytes: bytes))
        defer { try? FileManager.default.removeItem(at: url) }

        #expect(try Data(contentsOf: url) == Data([0x7B, 0x7D, 0x0A]))
    }

    @Test func the_store_is_closed_with_its_model() {
        let source = FakePrivacySource()
        var model: PrivacyModel? = model(source)
        _ = model
        model = nil

        #expect(source.closeCount == 1)
    }

    // MARK: - Welcome notice (RootModel)

    @Test func welcome_shows_the_deleting_notice_once() async {
        let source = FakeSessionSource(SessionStateWelcome.shared)
        let root = RootModel(
            session: source,
            showUid: false,
            makeAuthModel: { AuthModel(store: FakeAuthSource()) },
            makeConsentModel: { ConsentModel(store: FakeConsentSource()) }
        )
        let observing = Task { await root.observeWelcomeNotice() }
        #expect(root.welcomeNotice == nil)

        let notice = PrivacyText.shared.DELETING_NOTICE
        source.emitNotice(notice)
        await waitUntil { root.welcomeNotice != nil }
        #expect(root.welcomeNotice == notice)

        root.getStarted() // leaving the welcome pages: seen
        root.openSignIn()

        #expect(source.dismissNoticeCount == 2)
        #expect(source.getStartedCount == 1)
        observing.cancel()
    }
}
