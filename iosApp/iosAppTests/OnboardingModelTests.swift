// The iOS side of onboarding: the gate at the root (onboarding instead of the app, the re-consent prompt), the
// onboarding model (taps forwarded, lb / ft-in converted without drift, the consent step's model) and the health
// consent model (ports Android's OnboardingViewModel / HealthConsentScreen cases).
import Foundation
import Shared
import Testing
@testable import YeahBuddy

@MainActor
struct OnboardingGateModelTests {
    private final class Factory {
        var onboardingMade = 0
        var consentsMade: [FakeHealthConsentSource] = []

        @MainActor func onboarding() -> OnboardingModel {
            onboardingMade += 1
            return OnboardingModel(
                store: FakeOnboardingSource(),
                makeHealthConsent: { HealthConsentModel(store: FakeHealthConsentSource()) },
                setWeightUnit: { _ in }
            )
        }

        @MainActor func consent() -> HealthConsentModel {
            let source = FakeHealthConsentSource()
            consentsMade.append(source)
            return HealthConsentModel(store: source)
        }
    }

    private let factory = Factory()

    private func gate(_ source: FakeOnboardingGateSource) -> OnboardingGateModel {
        OnboardingGateModel(
            source: source,
            makeOnboarding: { [factory] in factory.onboarding() },
            makeHealthConsent: { [factory] in factory.consent() }
        )
    }

    @Test func newGuest_seesOnboarding_untilTheGateTurnsFalse() async {
        let source = FakeOnboardingGateSource(needsOnboarding: true)
        let gate = gate(source)
        let observing = Task { await gate.observeNeedsOnboarding() }
        #expect(gate.needsOnboarding)

        source.emitNeedsOnboarding(false) // answers saved
        await waitUntil { !gate.needsOnboarding }

        #expect(gate.onboarding == nil)
        #expect(factory.onboardingMade == 1)
        observing.cancel()
    }

    @Test func returningUser_seesTheApp() {
        #expect(!gate(FakeOnboardingGateSource(needsOnboarding: false)).needsOnboarding)
        #expect(factory.onboardingMade == 0)
    }

    @Test func gateTrueTwice_keepsTheSameRun() async {
        let source = FakeOnboardingGateSource(needsOnboarding: true)
        let gate = gate(source)
        let observing = Task { await gate.observeNeedsOnboarding() }
        let first = gate.onboarding

        source.emitNeedsOnboarding(true)
        await Task.yield()

        #expect(gate.onboarding === first) // answers so far aren't lost
        #expect(factory.onboardingMade == 1)
        observing.cancel()
    }

    @Test func reconsentPrompt_showsAFreshModel_andGoesWhenTheGateSaysSo() async {
        let source = FakeOnboardingGateSource(showReconsent: true)
        let gate = gate(source)
        let observing = Task { await gate.observeReconsent() }
        #expect(gate.visibleReconsent != nil)

        source.emitShowReconsent(false) // agreed, or "Not now"
        await waitUntil { gate.reconsent == nil }

        #expect(gate.visibleReconsent == nil)
        observing.cancel()
    }

    @Test func swipingThePromptAway_isNotNow_andHidesItAtOnce() {
        let source = FakeOnboardingGateSource(showReconsent: true)
        let gate = gate(source)

        gate.reconsentDismissed()
        gate.reconsentDismissed() // SwiftUI may report it twice: one "Not now"

        #expect(gate.visibleReconsent == nil)
        #expect(gate.reconsent != nil) // kept until its store recorded the answer
        #expect(factory.consentsMade.first?.calls == ["notNow"])
    }
}

@MainActor
struct OnboardingModelTests {
    private func model(
        _ state: OnboardingUiState = .make(),
        units: @escaping @MainActor (String) -> Void = { _ in }
    ) -> (OnboardingModel, FakeOnboardingSource) {
        let source = FakeOnboardingSource(state)
        let model = OnboardingModel(
            store: source,
            makeHealthConsent: { HealthConsentModel(store: FakeHealthConsentSource()) },
            setWeightUnit: units
        )
        return (model, source)
    }

    @Test func questionNumbers_countSixQuestions_consentIsNotOne() {
        #expect(OnboardingModel.questionNumber(for: .goal) == 1)
        #expect(OnboardingModel.questionNumber(for: .location) == 4)
        #expect(OnboardingModel.questionNumber(for: .injuries) == 5)
        #expect(OnboardingModel.questionNumber(for: .bodyStats) == OnboardingModel.questionCount)
    }

    @Test func answers_areForwardedToTheStore() {
        let (model, source) = model()

        model.selectGoal("build_muscle")
        model.selectExperience("1_3y")
        model.setDaysPerWeek(4)
        model.toggleTrainingDay(1)
        model.selectSessionMinutes(75)
        model.selectLocation("full_gym")
        model.toggleInjury(bodyArea: "knee", side: "left")
        model.setAge(29)
        model.setAge(nil)
        model.selectSex(nil)
        model.next()
        model.skip()
        model.back()

        #expect(source.calls == [
            "goal:build_muscle", "experience:1_3y", "days:4", "day:1", "minutes:75", "location:full_gym",
            "injury:knee:left", "age:29", "age:-", "sex:-", "next", "skip", "back",
        ])
    }

    @Test func weightInPounds_isSentInKg() {
        let (model, source) = model(.make(step: .bodyStats, weightUnit: Units.shared.LB))

        model.setWeight(100)

        #expect(source.weightKg == 45.36)
    }

    @Test func untouchedWeight_doesNotDrift_whenShownInPounds() {
        let answers = OnboardingAnswers(
            goal: nil, experience: nil, daysPerWeek: nil, trainingDays: [], sessionMinutes: nil, locationType: nil,
            injuries: [], heightCm: 180, weightKg: 78, age: nil, sex: nil
        )
        let (model, source) = model(.make(step: .bodyStats, answers: answers, weightUnit: Units.shared.LB))

        model.setWeight(BodyUnits.shared.displayWeight(kg: 78, units: Units.shared.LB)) // what the box shows
        model.setHeight(feet: 5, inches: 11) // 180 cm shows as 5′11″

        #expect(source.weightKg == 78)
        #expect(source.heightCm == 180)
    }

    @Test func emptyBoxes_clearTheAnswer() {
        let (model, source) = model(.make(step: .bodyStats))

        model.setWeight(nil)
        model.setHeight(feet: nil, inches: 4)
        model.setHeightCm(nil)

        #expect(source.weightKg == nil)
        #expect(source.heightCm == nil)
        #expect(source.calls == ["weight", "height", "height"])
    }

    @Test func wholeCentimetres_areSent() {
        let (model, source) = model(.make(step: .bodyStats))

        model.setHeightCm(172)

        #expect(source.heightCm == 172)
    }

    @Test func unitsSwitch_goesToTheProfile() {
        var sent: [String] = []
        let (model, _) = model(units: { sent.append($0) })

        model.setWeightUnit(Units.shared.LB)

        #expect(sent == ["lb"])
    }

    @Test func consentStep_hasItsOwnModel_whoseAnswerMovesOnboardingOn() async {
        let consentSource = FakeHealthConsentSource()
        let source = FakeOnboardingSource(.make(step: .location))
        let model = OnboardingModel(
            store: source,
            makeHealthConsent: { HealthConsentModel(store: consentSource) },
            setWeightUnit: { _ in }
        )
        let observing = Task { await model.observeState() }
        #expect(model.healthConsent == nil)

        source.emit(.make(step: .consent))
        await waitUntil { model.healthConsent != nil }
        let answers = Task { await model.healthConsent?.observeAnswers() }
        await Task.yield()
        consentSource.answer(false) // "Not now"
        await waitUntil { source.calls.contains("consent:false") }

        source.emit(.make(step: .injuries))
        await waitUntil { model.healthConsent == nil }
        #expect(source.calls == ["consent:false"])
        answers.cancel()
        observing.cancel()
    }
}

@MainActor
struct HealthConsentModelTests {
    @Test func taps_areForwarded_nothingIsPreTicked() {
        let source = FakeHealthConsentSource()
        let model = HealthConsentModel(store: source)
        #expect(!model.state.ageConfirmed)
        #expect(!model.state.canAgree) // the 16+ box first

        model.setAgeConfirmed(true)
        model.agree()
        model.notNow()

        #expect(source.calls == ["age:true", "agree", "notNow"])
    }

    @Test func privacyLink_showsOnceTheConfigAnswered() async {
        let links = FakeConsentSource(.make(links: nil))
        let model = HealthConsentModel(store: FakeHealthConsentSource(), links: links)
        let observing = Task { await model.observePrivacyLink() }
        await Task.yield()
        #expect(model.privacyURL == nil) // offline / not loaded yet: no link

        links.emit(.make(links: PolicyLinks(terms: "https://example.test/terms", privacy: "https://example.test/p")))
        await waitUntil { model.privacyURL != nil }

        #expect(model.privacyURL?.absoluteString == "https://example.test/p")
        observing.cancel()
    }

    @Test func withoutTheAgeBox_iAgreeIsEnabled() {
        let model = HealthConsentModel(store: FakeHealthConsentSource(.make(showAgeCheck: false)))

        #expect(model.state.canAgree)
    }

    @Test func recordedAnswers_reachWhoeverShowedTheScreen() async {
        let source = FakeHealthConsentSource()
        var answers: [Bool] = []
        let model = HealthConsentModel(store: source, onAnswer: { answers.append($0) })
        let observing = Task { await model.observeAnswers() }
        await Task.yield()

        source.answer(true)
        await waitUntil { answers == [true] }

        #expect(answers == [true])
        observing.cancel()
    }
}
