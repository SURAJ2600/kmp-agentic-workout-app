// The Profile tab's model (body stats behind the health consent, one sheet for consent then editor, units, saving,
// withdrawing), the Training editor's rules and the appearance controller (ports Android's ProfileViewModel cases).
import Shared
import Testing
import UIKit
@testable import YeahBuddy

@MainActor
struct ProfileModelTests {
    private final class Consents {
        var made: [FakeHealthConsentSource] = []
        @MainActor func make() -> HealthConsentModel {
            let source = FakeHealthConsentSource()
            made.append(source)
            return HealthConsentModel(store: source)
        }
    }

    private let consents = Consents()

    /// The "Edit companion" sources the Coach row made, newest last.
    private final class Coaches {
        var made: [FakeCompanionSetupSource] = []
        @MainActor func make() -> CompanionSetupModel {
            let source = FakeCompanionSetupSource()
            made.append(source)
            return CompanionSetupModel(store: source)
        }
    }

    private let coaches = Coaches()

    private func model(_ state: ProfileUiState = .make()) -> (ProfileModel, FakeProfileSource) {
        let source = FakeProfileSource(state)
        let model = ProfileModel(
            store: source,
            makeHealthConsent: { [consents] in consents.make() },
            makeCoach: { [coaches] in coaches.make() }
        )
        return (model, source)
    }

    private func coachModel(_ sheet: ProfileSheet?) -> CompanionSetupModel? {
        if case let .coach(model) = sheet {
            return model
        }
        return nil
    }

    private func isBodyStats(_ sheet: ProfileSheet?) -> Bool {
        if case .bodyStats = sheet {
            return true
        }
        return false
    }

    private func consentModel(_ sheet: ProfileSheet?) -> HealthConsentModel? {
        if case let .consent(model) = sheet {
            return model
        }
        return nil
    }

    @Test func bodyStats_withCurrentConsent_openTheEditor() {
        let (model, source) = model(.make(consent: .granted))

        model.openBodyStats()

        #expect(isBodyStats(model.sheet))
        #expect(source.calls.isEmpty)
    }

    @Test func bodyStats_withoutConsent_askTheStore_whichAsksForConsent_thenTheEditor() async {
        let (model, source) = model(.make(consent: .notAsked))
        let observing = Task { await model.observeEvents() }
        await Task.yield()

        model.openBodyStats()
        #expect(source.calls == ["bodyStatsOpened"])
        source.send(ProfileEventShowHealthConsent.shared)
        await waitUntil { consentModel(model.sheet) != nil }

        consentModel(model.sheet)?.onAnswer(true) // agreed
        #expect(isBodyStats(model.sheet))
        observing.cancel()
    }

    @Test func consentNotNow_closesTheSheet_withoutTheEditor() async {
        let (model, source) = model(.make(consent: .declined))
        let observing = Task { await model.observeEvents() }
        await Task.yield()

        source.send(ProfileEventShowHealthConsent.shared)
        await waitUntil { consentModel(model.sheet) != nil }
        consentModel(model.sheet)?.onAnswer(false)

        #expect(model.sheet == nil)
        observing.cancel()
    }

    @Test func privacySwitchOn_showsConsent_butNotTheEditorAfter() {
        let (model, _) = model(.make(consent: .declined))

        model.turnOnHealthConsent()
        model.turnOnHealthConsent() // a second tap doesn't stack another screen
        consentModel(model.sheet)?.onAnswer(true)

        #expect(model.sheet == nil)
        #expect(consents.made.count == 1)
    }

    @Test func saved_closesTheEditor_andSaysSaved() async {
        let (model, source) = model()
        let observing = Task { await model.observeEvents() }
        await Task.yield()
        model.openBodyStats()

        source.send(ProfileEventSaved.shared)
        await waitUntil { model.notice == .saved }

        #expect(model.sheet == nil)
        #expect(model.noticeCount == 1)
        observing.cancel()
    }

    @Test func invalidAndWithdrawn_areNoticed_everyTime() async {
        let (model, source) = model()
        let observing = Task { await model.observeEvents() }
        await Task.yield()

        source.send(ProfileEventInvalid(field: "weightKg"))
        await waitUntil { model.notice == .invalid(field: "weightKg") }
        source.send(ProfileEventInvalid(field: "weightKg"))
        await waitUntil { model.noticeCount == 2 }
        source.send(ProfileEventHealthConsentWithdrawn.shared)
        await waitUntil { model.notice == .withdrawn }

        #expect(model.noticeCount == 3)
        observing.cancel()
    }

    @Test func bodyStatsInPoundsAndFeet_areSavedInKgAndCm_withoutDrift() {
        let (model, source) = model(.make(weightUnit: Units.shared.LB, heightUnit: HeightUnits.shared.FT_IN))

        model.saveBodyStats(BodyStatsInput(
            weight: BodyUnits.shared.displayWeight(kg: 78, units: Units.shared.LB), // untouched
            heightCm: nil, feet: 6, inches: 0, age: 30, sex: "female"
        ))

        #expect(source.savedBody?.weightKg == 78)
        #expect(source.savedBody?.heightCm == 182.9) // 6′0″
        #expect(source.savedBody?.age == 30)
        #expect(source.savedBody?.sex == "female")
    }

    @Test func emptyBoxes_leaveTheValuesAsTheyAre() {
        let (model, source) = model()

        model.saveBodyStats(BodyStatsInput())

        #expect(source.savedBody?.weightKg == nil)
        #expect(source.savedBody?.heightCm == nil)
        #expect(source.savedBody?.age == nil)
    }

    @Test func coachRow_followsTheStore_shownWithACoach_hiddenWithout() async {
        let hidden = ProfileCoachRow(show: false, value: "")
        let (model, source) = model(.make(coachRow: hidden))
        let observing = Task { await model.observeState() }
        await Task.yield()
        #expect(model.state.coachRow.show == false)

        source.emit(.make(coachRow: ProfileCoachRow(show: true, value: "🦖 Rex · Friend")))
        await waitUntil { model.state.coachRow.show }

        #expect(model.state.coachRow.value == "🦖 Rex · Friend")
        observing.cancel()
    }

    @Test func coach_withCurrentConsent_opensEditCompanion() {
        let (model, source) = model(.make(consent: .granted))

        model.openCoach()

        #expect(coachModel(model.sheet) != nil)
        #expect(source.calls.isEmpty)
    }

    @Test func coach_withoutConsent_asksTheStore_thenConsent_thenEditCompanion() async {
        let (model, source) = model(.make(consent: .needsReconsent))
        let observing = Task { await model.observeEvents() }
        await Task.yield()

        model.openCoach()
        #expect(source.calls == ["bodyStatsOpened"])
        #expect(coachModel(model.sheet) == nil)
        source.send(ProfileEventShowHealthConsent.shared)
        await waitUntil { consentModel(model.sheet) != nil }

        consentModel(model.sheet)?.onAnswer(true) // agreed
        #expect(coachModel(model.sheet) != nil)
        #expect(!isBodyStats(model.sheet))
        observing.cancel()
    }

    @Test func coach_consentNotNow_closesTheSheet_andBodyStatsAskAgainForTheEditor() async {
        let (model, source) = model(.make(consent: .declined))
        let observing = Task { await model.observeEvents() }
        await Task.yield()

        model.openCoach()
        source.send(ProfileEventShowHealthConsent.shared)
        await waitUntil { consentModel(model.sheet) != nil }
        consentModel(model.sheet)?.onAnswer(false)
        #expect(model.sheet == nil)

        model.openBodyStats() // the next consent is for body stats again, not the coach
        source.send(ProfileEventShowHealthConsent.shared)
        await waitUntil { consentModel(model.sheet) != nil }
        consentModel(model.sheet)?.onAnswer(true)
        #expect(isBodyStats(model.sheet))
        observing.cancel()
    }

    @Test func coachSaved_closesTheSheet_andRefreshesTheRow() async throws {
        let (model, source) = model(.make(consent: .granted))
        model.openCoach()
        let edit = try #require(coachModel(model.sheet))
        let observing = Task { await edit.observeEvents() }
        await Task.yield()

        coaches.made.last?.sendSaved()
        await waitUntil { model.sheet == nil }

        #expect(model.sheet == nil)
        #expect(source.calls == ["refreshCoach"])
        observing.cancel()
    }

    @Test func shown_asksTheStoreToReadCoachAndMemoryAgain() {
        let (model, source) = model()

        model.onShown()

        #expect(source.calls == ["onShown"]) // QA: Profile kept "0 items" and "your coach" after a chat
    }

    @Test func unitsAndWithdraw_areForwarded() {
        let (model, source) = model()

        model.setWeightUnit(Units.shared.LB)
        model.setHeightUnit(HeightUnits.shared.FT_IN)
        model.withdrawHealthConsent()

        #expect(source.calls == ["weightUnit:lb", "heightUnit:ft_in", "withdraw"])
    }

    @Test func profileRows_showValues_andOffWithoutConsent() {
        #expect(ProfileSummary.bodyStats(.make()) == "78 kg · 180 cm")
        #expect(ProfileSummary.bodyStats(.make(weightKg: nil, heightCm: nil)) == "Not set")
        #expect(ProfileSummary.bodyStats(.make(consent: .needsReconsent)) == "Off")
        #expect(ProfileSummary.units(weight: Units.shared.LB, height: HeightUnits.shared.FT_IN) == "lb · ft in")
    }
}

@MainActor
struct TrainingDraftTests {
    private var draft: TrainingDraft {
        TrainingDraft(profile: ProfileUiState.make().profile)
    }

    @Test func startsFromTheSavedProfile() {
        #expect(draft.goal == "build_muscle")
        #expect(draft.daysPerWeek == 4)
        #expect(draft.trainingDays == [1, 3, 5, 6])
        #expect(draft.isValid)
    }

    @Test func fewerDays_dropTheLastPickedWeekdays() {
        var draft = draft

        draft.setDaysPerWeek(2)

        #expect(draft.trainingDays == [1, 3])
        #expect(draft.isValid)
    }

    @Test func weekdays_mustMatchTheCount_orBeNone() {
        var draft = draft

        draft.toggleDay(7) // already 4 of 4: ignored
        #expect(draft.trainingDays == [1, 3, 5, 6])
        draft.toggleDay(6)
        #expect(!draft.isValid) // 3 of 4
        draft.toggleDay(1)
        draft.toggleDay(3)
        draft.toggleDay(5)
        #expect(draft.isValid) // none picked
        // Sent as an empty list = "clear my weekdays" (nil would leave the old ones in place).
        #expect(draft.settings.trainingDays?.map(\.intValue) == [])
        #expect(draft.settings.daysPerWeek?.intValue == 4)
    }
}

@MainActor
struct AppearanceControllerTests {
    @Test func styles_mapToTheWindowSetting() {
        #expect(AppearanceController.style(for: .system) == .unspecified) // follows the system again at once
        #expect(AppearanceController.style(for: .dark) == .dark)
        #expect(AppearanceController.style(for: .light) == .light)
    }

    @Test func observe_appliesTheSavedChoice_thenEveryChange() async {
        let source = FakeAppearanceSource(.dark)
        var applied: [UIUserInterfaceStyle] = []
        let controller = AppearanceController(source: source, applyStyle: { applied.append($0) })
        let observing = Task { await controller.observe() }
        await waitUntil { applied == [.dark] }

        controller.select(.system)
        await waitUntil { applied.count == 2 }

        #expect(applied == [.dark, .unspecified])
        #expect(controller.appearance == .system)
        #expect(source.selected == [.system])
        observing.cancel()
    }
}
