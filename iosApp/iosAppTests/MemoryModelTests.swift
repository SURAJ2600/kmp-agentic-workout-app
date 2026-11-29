// The Swift glue around the shared MemoryStore (M11): the viewer's state follows the Store (and a tap's change is
// read at once, so a closed sheet or dialog never comes back), taps reach the Store with the right values, events
// become a notice or "open s-consent", and the Store is closed with its model. Plus Profile's side: the Memory row's
// count after the viewer closes, and s-consent from "Review consent" making the viewer read again. The rules
// themselves (groups, captions, gates, canSave, delete-all) are tested in :shared (MemoryStoreTest).
import Shared
import Testing
@testable import YeahBuddy

@MainActor
struct MemoryModelTests {
    private let edit = MemoryEditUi(
        id: "m1", text: "Left knee — no deep knee bends", category: MemoryCategory_.shared.INJURY, canSave: false,
        error: nil
    )

    @Test func state_follows_the_store() async {
        let source = FakeMemorySource(MemoryPreviewData.state())
        let model = MemoryModel(store: source)
        let observing = Task { await model.observeState() }
        #expect(model.state.groups.count == 3)

        source.emit(MemoryPreviewData.state(gate: .offline))
        await waitUntil { model.state.gate == .offline }

        #expect(model.state.gateText == MemoryText.shared.OFFLINE)
        #expect(model.state.gateActionText == MemoryText.shared.RETRY)
        #expect(model.state.groups.isEmpty)
        observing.cancel()
    }

    @Test func taps_reach_the_store() {
        let source = FakeMemorySource()
        let model = MemoryModel(store: source)

        model.refresh()
        model.edit("m1")
        model.setEditText("Right knee")
        model.setEditCategory(MemoryCategory_.shared.DIET)
        model.saveEdit()
        model.cancelEdit()
        model.delete("m2")
        model.clearAll()
        model.confirmClearAll()
        model.cancelClearAll()
        model.reviewConsent()

        #expect(source.calls == [
            "refresh", "edit:m1", "text:Right knee", "category:diet", "save", "cancelEdit", "delete:m2",
            "clearAll", "confirmClearAll", "cancelClearAll", "reviewConsent",
        ])
    }

    @Test func a_tap_reads_the_stores_new_state_at_once() {
        let source = FakeMemorySource(MemoryPreviewData.state(editing: edit))
        let model = MemoryModel(store: source)
        #expect(model.state.editing != nil)

        source.next = MemoryPreviewData.state(editing: nil) // the Store closes the sheet synchronously
        model.cancelEdit()
        #expect(model.state.editing == nil)

        source.next = MemoryPreviewData.state(confirmClearAll: true)
        model.clearAll()
        #expect(model.state.confirmClearAll)

        source.next = MemoryPreviewData.state(confirmClearAll: false)
        model.confirmClearAll()
        #expect(!model.state.confirmClearAll) // the dialog's binding now reads false: it isn't shown again
    }

    @Test func typing_is_mirrored_without_waiting_for_the_stream() {
        let source = FakeMemorySource(MemoryPreviewData.state(editing: edit))
        let model = MemoryModel(store: source)

        source.next = MemoryPreviewData.state(editing: MemoryEditUi(
            id: "m1", text: "Left knee", category: MemoryCategory_.shared.INJURY, canSave: true, error: nil
        ))
        model.setEditText("Left knee")

        #expect(model.state.editing?.text == "Left knee")
        #expect(model.state.editing?.canSave == true)
    }

    @Test func toast_becomes_a_notice_every_time() async {
        let source = FakeMemorySource()
        let model = MemoryModel(store: source)
        let observing = Task { await model.observeEvents() }

        source.send(MemoryEventToast(text: MemoryText.shared.DELETED))
        await waitUntil { model.noticeCount == 1 }
        #expect(model.notice == MemoryText.shared.DELETED)

        source.send(MemoryEventToast(text: MemoryText.shared.DELETED))
        await waitUntil { model.noticeCount == 2 }
        #expect(model.notice == MemoryText.shared.DELETED)

        model.noticeShown()
        #expect(model.notice == nil)
        observing.cancel()
    }

    @Test func open_consent_event_calls_back() async {
        let source = FakeMemorySource(MemoryPreviewData.state(gate: .needsConsent))
        let model = MemoryModel(store: source)
        var opened = 0
        model.onOpenConsent = { opened += 1 }
        let observing = Task { await model.observeEvents() }

        source.send(MemoryEventOpenConsent.shared)
        await waitUntil { opened == 1 }

        #expect(opened == 1)
        #expect(model.notice == nil)
        observing.cancel()
    }

    @Test func given_modelReleased_then_storeClosed() {
        let source = FakeMemorySource()
        var model: MemoryModel? = MemoryModel(store: source)
        _ = model
        model = nil

        #expect(source.closeCount == 1)
    }
}

@MainActor
struct ProfileMemoryTests {
    private func consentModel(_ sheet: ProfileSheet?) -> HealthConsentModel? {
        if case let .consent(model) = sheet {
            return model
        }
        return nil
    }

    private func model() -> (ProfileModel, FakeProfileSource) {
        let source = FakeProfileSource(.make(consent: .notAsked))
        let model = ProfileModel(
            store: source,
            makeHealthConsent: { HealthConsentModel(store: FakeHealthConsentSource()) },
            makeMemory: { MemoryModel(store: FakeMemorySource()) }
        )
        return (model, source)
    }

    @Test func viewer_closed_counts_the_row_again() {
        let (model, source) = model()

        model.refreshMemory()

        #expect(source.calls == ["refreshMemory"])
    }

    @Test func review_consent_agreed_makes_the_viewer_read_again() {
        let (model, _) = model()

        model.reviewMemoryConsent()
        consentModel(model.sheet)?.onAnswer(true)

        #expect(model.sheet == nil) // not the body-stats editor
        #expect(model.memoryReloads == 1)
    }

    @Test func review_consent_not_now_leaves_the_viewer() {
        let (model, _) = model()

        model.reviewMemoryConsent()
        consentModel(model.sheet)?.onAnswer(false)

        #expect(model.sheet == nil)
        #expect(model.memoryReloads == 0)
    }

    @Test func body_stats_consent_does_not_reload_memory() {
        let (model, _) = model()

        model.turnOnHealthConsent()
        consentModel(model.sheet)?.onAnswer(true)

        #expect(model.memoryReloads == 0)
    }

    @Test func the_viewer_model_is_new_each_time() {
        let (model, _) = model()

        let first = model.makeMemory?()
        let second = model.makeMemory?()

        #expect(first != nil)
        #expect(first !== second)
    }
}
