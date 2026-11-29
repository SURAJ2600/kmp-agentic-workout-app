// The Swift glue around the shared companion Stores (M10): the gate's screen follows the Store, taps reach the Store
// with the right values, one-shot events become a notice / the consent sheet, and each Store is closed with its
// model. The rules themselves (gate decisions, validation, turns, banners) are tested in :shared.
import Shared
import Testing
@testable import YeahBuddy
#if canImport(FoundationModels)
    import FoundationModels
#endif

@MainActor
struct CompanionGateModelTests {
    @Test func screen_follows_every_gate_state() async {
        let source = FakeCompanionGateSource()
        let model = CompanionGateModel(store: source)
        let observing = Task { await model.observeState() }
        #expect(model.screen == .loading)

        let cases: [(CompanionGate, CompanionScreen)] = [
            (CompanionGateGuest.shared, .guest),
            (CompanionGateNeedsConsent.shared, .consent),
            (CompanionGateNeedsSetup.shared, .setup),
            (CompanionGatePaused(text: "Rex is taking a short break."), .notice("Rex is taking a short break.")),
            (
                CompanionGateUnavailable(text: CompanionText.shared.UNAVAILABLE),
                .notice(CompanionText.shared.UNAVAILABLE)
            ),
            (CompanionGateOffline(text: "You're offline."), .notice("You're offline.")),
            (CompanionGateReady.shared, .chat),
        ]
        for (gate, screen) in cases {
            source.emit(gate)
            await waitUntil { model.screen == screen }
            #expect(model.screen == screen)
        }
        observing.cancel()
    }

    @Test func refresh_reaches_the_store() {
        let source = FakeCompanionGateSource()
        let model = CompanionGateModel(store: source)

        model.refresh()

        #expect(source.refreshCount == 1)
    }

    @Test func given_modelReleased_then_storeClosed() {
        let source = FakeCompanionGateSource()
        var model: CompanionGateModel? = CompanionGateModel(store: source)
        _ = model
        model = nil

        #expect(source.closeCount == 1)
    }
}

@MainActor
struct CompanionSetupModelTests {
    @Test func state_mirrors_the_store() async {
        let source = FakeCompanionSetupSource(CompanionPreviewData.setup(name: "", canSave: false))
        let model = CompanionSetupModel(store: source)
        let observing = Task { await model.observeState() }
        #expect(model.state.canSave == false)

        source.emit(CompanionPreviewData.setup(name: "Bolt", canSave: true))
        await waitUntil { model.state.name == "Bolt" }

        #expect(model.state.canSave)
        #expect(model.state.previewLine.hasPrefix("🦖 Bolt: "))
        observing.cancel()
    }

    @Test func taps_reach_the_store() {
        let source = FakeCompanionSetupSource()
        let model = CompanionSetupModel(store: source)

        model.setName("Bolt")
        model.setEmoji("🐺")
        model.setPersona("p-friend")
        model.save()

        #expect(source.calls == ["name:Bolt", "emoji:🐺", "persona:p-friend", "save"])
    }

    @Test func reset_taps_reach_the_store() {
        let source = FakeCompanionSetupSource(CompanionPreviewData.setup(isEdit: true))
        let model = CompanionSetupModel(store: source)
        #expect(model.state.canReset)
        #expect(model.state.resetTitle == "Reset Rex?")

        model.resetAlert(true)
        model.resetAlert(false)
        model.reset(deleteMemory: false)
        model.reset(deleteMemory: true)

        #expect(source.calls == ["resetAlert:true", "resetAlert:false", "reset:false", "reset:true"])
    }

    @Test func first_setup_has_no_reset() {
        let model = CompanionSetupModel(store: FakeCompanionSetupSource())

        #expect(!model.state.canReset)
        #expect(!model.state.isEdit)
    }

    @Test func saved_event_calls_onSaved_once() async {
        let source = FakeCompanionSetupSource()
        let model = CompanionSetupModel(store: source)
        var savedCount = 0
        model.onSaved = { savedCount += 1 }
        let observing = Task { await model.observeEvents() }

        source.sendSaved()
        await waitUntil { savedCount == 1 }

        #expect(savedCount == 1)
        observing.cancel()
    }

    @Test func given_modelReleased_then_storeClosed() {
        let source = FakeCompanionSetupSource()
        var model: CompanionSetupModel? = CompanionSetupModel(store: source)
        _ = model
        model = nil

        #expect(source.closeCount == 1)
    }
}

@MainActor
struct CompanionChatModelTests {
    @Test func state_mirrors_the_store() async {
        let source = FakeCompanionChatSource(CompanionPreviewData.emptyChat())
        let model = CompanionChatModel(store: source)
        let observing = Task { await model.observeState() }
        #expect(model.state.suggestions.count == 3)

        let failed = ChatBanner(
            kind: .failed,
            text: CompanionText.shared.failed(name: "Rex"),
            actionLabel: CompanionText.shared.RETRY,
            retryMessageId: "m2"
        )
        source.emit(CompanionPreviewData.chat(banner: failed, input: "Hi"))
        await waitUntil { model.state.banner != nil }

        #expect(model.state.messages.count == 5)
        #expect(model.state.banner?.retryMessageId == "m2")
        #expect(model.state.input == "Hi")
        observing.cancel()
    }

    @Test func taps_reach_the_store() {
        let source = FakeCompanionChatSource()
        let model = CompanionChatModel(store: source)

        model.setInput("What should I train?")
        model.send()
        model.suggestion(2)
        model.retry("m2")
        model.startPlan("card-1")
        model.dismissPlan("card-1")
        model.undoMemory("mc-1")
        model.loadOlder()
        model.refreshHeader()

        #expect(source.calls == [
            "input:What should I train?", "send", "suggestion:2", "retry:m2", "start:card-1", "dismiss:card-1",
            "undo:mc-1", "older", "header",
        ])
    }

    @Test func report_opens_the_sheet_then_sends_and_closes_it() {
        let source = FakeCompanionChatSource()
        let model = CompanionChatModel(store: source)

        model.askReport("r1")
        #expect(model.reportTarget?.messageId == "r1")

        model.sendReport(reason: ReportReason.shared.WRONG, comment: "")

        #expect(model.reportTarget == nil)
        #expect(source.calls == ["report:r1:wrong:nil"]) // an empty comment is no comment
    }

    @Test func report_comment_is_passed_on() {
        let source = FakeCompanionChatSource()
        let model = CompanionChatModel(store: source)

        model.askReport("r1")
        model.sendReport(reason: ReportReason.shared.OTHER, comment: "Too heavy")

        #expect(source.calls == ["report:r1:other:Too heavy"])
    }

    @Test func send_report_without_an_open_sheet_does_nothing() {
        let source = FakeCompanionChatSource()
        let model = CompanionChatModel(store: source)

        model.sendReport(reason: ReportReason.shared.WRONG, comment: "")

        #expect(source.calls.isEmpty)
    }

    @Test func events_become_a_notice_or_the_consent_sheet() async {
        let source = FakeCompanionChatSource()
        let model = CompanionChatModel(store: source)
        let observing = Task { await model.observeEvents() }

        source.send(ChatEventReportSent(message: CompanionText.shared.REPORT_THANKS))
        await waitUntil { model.notice != nil }
        #expect(model.notice == CompanionText.shared.REPORT_THANKS)
        #expect(model.noticeCount == 1)

        source.send(ChatEventExercisesMissing(message: CompanionText.shared.NO_EXERCISES_HERE))
        await waitUntil { model.noticeCount == 2 }
        #expect(model.notice == CompanionText.shared.NO_EXERCISES_HERE)

        source.send(ChatEventMemoryNotice(message: MemoryText.shared.UNDO_STALE))
        await waitUntil { model.noticeCount == 3 }
        #expect(model.notice == MemoryText.shared.UNDO_STALE)

        source.send(ChatEventOpenConsent.shared)
        await waitUntil { model.isConsentRequested }
        #expect(model.isConsentRequested)

        model.noticeShown()
        #expect(model.notice == nil)
        observing.cancel()
    }

    @Test func given_modelReleased_then_storeClosed() {
        let source = FakeCompanionChatSource()
        var model: CompanionChatModel? = CompanionChatModel(store: source)
        _ = model
        model = nil

        #expect(source.closeCount == 1)
    }
}

@MainActor
struct FoundationModelsBridgeTests {
    @Test func availability_answers_once() {
        let bridge = FoundationModelsBridge()
        var answers: [OnDeviceAvailability] = []

        bridge.availability { answers.append($0) }

        #expect(answers.count == 1) // this Mac's simulator has no Apple Intelligence: usually .unavailable
    }

    #if canImport(FoundationModels)
        @Test func foundation_models_availability_in_shared_words() {
            guard #available(iOS 26, *) else { return }
            #expect(OnDeviceAvailabilityMapping.map(.available) == .available)
            #expect(OnDeviceAvailabilityMapping.map(.unavailable(.modelNotReady)) == .downloading)
            #expect(OnDeviceAvailabilityMapping.map(.unavailable(.deviceNotEligible)) == .unavailable)
            #expect(OnDeviceAvailabilityMapping.map(.unavailable(.appleIntelligenceNotEnabled)) == .unavailable)
        }
    #endif
}
