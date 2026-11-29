// Hand-written fakes of the M04 Kotlin stores (fakes over mocks): tests push states and events and check the calls.
import Shared
import UIKit
@testable import YeahBuddy

/// A stream the tests push values into, read by a model's `observe…()`. Kotlin values aren't Sendable; every use
/// here is on the main actor, so the box is safe.
@MainActor
final class FakeStream<Value> {
    private struct Sent: @unchecked Sendable { let value: Value }
    private let stream: AsyncStream<Sent>
    private let continuation: AsyncStream<Sent>.Continuation

    init() {
        (stream, continuation) = AsyncStream.makeStream(of: Sent.self)
    }

    func send(_ value: Value) {
        continuation.yield(Sent(value: value))
    }

    func collect(_ onValue: (Value) -> Void) async {
        for await sent in stream {
            onValue(sent.value)
        }
    }
}

@MainActor
final class FakeOnboardingGateSource: OnboardingGateSource {
    private(set) var currentNeedsOnboarding: Bool
    private(set) var currentShowReconsentPrompt: Bool
    private let needs = FakeStream<Bool>()
    private let reconsent = FakeStream<Bool>()

    init(needsOnboarding: Bool = false, showReconsent: Bool = false) {
        currentNeedsOnboarding = needsOnboarding
        currentShowReconsentPrompt = showReconsent
    }

    func emitNeedsOnboarding(_ value: Bool) {
        currentNeedsOnboarding = value
        needs.send(value)
    }

    func emitShowReconsent(_ value: Bool) {
        currentShowReconsentPrompt = value
        reconsent.send(value)
    }

    func observeNeedsOnboarding(_ onChange: (Bool) -> Void) async {
        await needs.collect(onChange)
    }

    func observeShowReconsentPrompt(_ onChange: (Bool) -> Void) async {
        await reconsent.collect(onChange)
    }
}

@MainActor
final class FakeHealthConsentSource: HealthConsentSource {
    private(set) var currentState: HealthConsentUiState
    private(set) var calls: [String] = []
    private let states = FakeStream<HealthConsentUiState>()
    private let answers = FakeStream<Bool>()

    init(_ state: HealthConsentUiState = .make()) {
        currentState = state
    }

    func emit(_ state: HealthConsentUiState) {
        currentState = state
        states.send(state)
    }

    /// The store recorded an answer (Agreed = true, NotNow = false).
    func answer(_ agreed: Bool) {
        answers.send(agreed)
    }

    func observeStates(_ onState: (HealthConsentUiState) -> Void) async {
        await states.collect(onState)
    }

    func observeAnswers(_ onAnswer: (Bool) -> Void) async {
        await answers.collect(onAnswer)
    }

    func onAgeConfirmedChange(checked: Bool) {
        calls.append("age:\(checked)")
    }

    func agree() {
        calls.append("agree")
    }

    func notNow() {
        calls.append("notNow")
    }

    func close() {
        calls.append("close")
    }
}

extension HealthConsentUiState {
    static func make(showAgeCheck: Bool = true, ageConfirmed: Bool = false) -> HealthConsentUiState {
        HealthConsentUiState(showAgeCheck: showAgeCheck, ageConfirmed: ageConfirmed, isReconsent: false, busy: false)
    }
}

@MainActor
final class FakeOnboardingSource: OnboardingSource {
    private(set) var currentState: OnboardingUiState
    private(set) var calls: [String] = []
    private(set) var weightKg: Double?
    private(set) var heightCm: Double?
    private let states = FakeStream<OnboardingUiState>()
    private let finished = FakeStream<Void>()

    init(_ state: OnboardingUiState = .make()) {
        currentState = state
    }

    func emit(_ state: OnboardingUiState) {
        currentState = state
        states.send(state)
    }

    func observeStates(_ onState: (OnboardingUiState) -> Void) async {
        await states.collect(onState)
    }

    func observeFinished(_ onFinished: () -> Void) async {
        await finished.collect { onFinished() }
    }

    func onGoalSelected(goal: String) {
        calls.append("goal:\(goal)")
    }

    func onExperienceSelected(experience: String) {
        calls.append("experience:\(experience)")
    }

    func onDaysPerWeekChange(days: Int32) {
        calls.append("days:\(days)")
    }

    func onTrainingDayToggle(day: Int32) {
        calls.append("day:\(day)")
    }

    func onSessionMinutesSelected(minutes: Int32) {
        calls.append("minutes:\(minutes)")
    }

    func onLocationSelected(locationType: String) {
        calls.append("location:\(locationType)")
    }

    func onInjuryToggle(bodyArea: String, side: String?) {
        calls.append("injury:\(bodyArea):\(side ?? "-")")
    }

    func onInjuryNoteChange(bodyArea: String, note: String) {
        calls.append("note:\(bodyArea):\(note)")
    }

    func onHeightChange(heightCm: KotlinDouble?) {
        self.heightCm = heightCm?.doubleValue
        calls.append("height")
    }

    func onWeightChange(weightKg: KotlinDouble?) {
        self.weightKg = weightKg?.doubleValue
        calls.append("weight")
    }

    func onAgeChange(age: KotlinInt?) {
        calls.append("age:\(age.map { "\($0.intValue)" } ?? "-")")
    }

    func onSexSelected(sex: String?) {
        calls.append("sex:\(sex ?? "-")")
    }

    func next() {
        calls.append("next")
    }

    func skip() {
        calls.append("skip")
    }

    func back() {
        calls.append("back")
    }

    func onHealthConsentAnswered(agreed: Bool) {
        calls.append("consent:\(agreed)")
    }

    func close() {
        calls.append("close")
    }
}

extension OnboardingUiState {
    static func make(
        step: OnboardingStep = .goal,
        answers: OnboardingAnswers = OnboardingAnswers(
            goal: nil, experience: nil, daysPerWeek: nil, trainingDays: [], sessionMinutes: nil, locationType: nil,
            injuries: [], heightCm: nil, weightKg: nil, age: nil, sex: nil
        ),
        weightUnit: String = Units.shared.KG,
        heightUnit: String = HeightUnits.shared.CM
    ) -> OnboardingUiState {
        OnboardingUiState(
            step: step, answers: answers, weightUnit: weightUnit, heightUnit: heightUnit, busy: false,
            invalidField: nil
        )
    }
}

@MainActor
final class FakeProfileSource: ProfileSource {
    private(set) var currentState: ProfileUiState
    private(set) var calls: [String] = []
    private(set) var savedTraining: TrainingSettings?
    /// The last saveBodyStats call, in kg / cm.
    private(set) var savedBody: SavedBody?

    struct SavedBody {
        let heightCm: Double?
        let weightKg: Double?
        let age: Int?
        let sex: String?
    }

    private let states = FakeStream<ProfileUiState>()
    private let events = FakeStream<ProfileEvent>()

    init(_ state: ProfileUiState = .make()) {
        currentState = state
    }

    func emit(_ state: ProfileUiState) {
        currentState = state
        states.send(state)
    }

    func send(_ event: ProfileEvent) {
        events.send(event)
    }

    func observeStates(_ onState: (ProfileUiState) -> Void) async {
        await states.collect(onState)
    }

    func observeEvents(_ onEvent: (ProfileEvent) -> Void) async {
        await events.collect(onEvent)
    }

    func onWeightUnitChange(units: String) {
        calls.append("weightUnit:\(units)")
    }

    func onHeightUnitChange(unit: String) {
        calls.append("heightUnit:\(unit)")
    }

    func onBodyStatsOpened() {
        calls.append("bodyStatsOpened")
    }

    func saveTraining(training: TrainingSettings) {
        savedTraining = training
        calls.append("saveTraining")
    }

    func saveBodyStats(heightCm: KotlinDouble?, weightKg: KotlinDouble?, age: KotlinInt?, sex: String?) {
        savedBody = SavedBody(
            heightCm: heightCm?.doubleValue, weightKg: weightKg?.doubleValue, age: age?.intValue, sex: sex
        )
        calls.append("saveBodyStats")
    }

    func withdrawHealthConsent() {
        calls.append("withdraw")
    }

    func refreshMemory() {
        calls.append("refreshMemory")
    }

    func refreshCoach() {
        calls.append("refreshCoach")
    }

    func onShown() {
        calls.append("onShown")
    }

    func close() {
        calls.append("close")
    }
}

extension ProfileUiState {
    static func make(
        consent: HealthConsentState = .granted,
        weightKg: Double? = 78,
        heightCm: Double? = 180,
        weightUnit: String = Units.shared.KG,
        heightUnit: String = HeightUnits.shared.CM,
        memoryRow: ProfileMemoryRow = ProfileMemoryRow(show: true, value: nil),
        coachRow: ProfileCoachRow = ProfileCoachRow(show: true, value: "🦖 Bolt · Friend")
    ) -> ProfileUiState {
        let profile = ProfileDto(
            goal: "build_muscle", experience: "1_3y", daysPerWeek: 4, sessionMinutes: 60, locationType: "full_gym",
            trainingDays: [1, 3, 5, 6], heightCm: heightCm.map { KotlinDouble(value: $0) },
            weightKg: weightKg.map { KotlinDouble(value: $0) }, birthYear: 1997, sex: "male",
            onboardingCompletedAt: nil, injuries: nil
        )
        return ProfileUiState(
            profile: profile, age: 29, weightUnit: weightUnit, heightUnit: heightUnit, healthConsent: consent,
            busy: false, memoryRow: memoryRow, coachName: "Bolt", coachRow: coachRow
        )
    }
}

@MainActor
final class FakeAppearanceSource: AppearanceSource {
    private(set) var currentAppearance: Appearance
    private(set) var selected: [Appearance] = []
    private let changes = FakeStream<Appearance>()

    init(_ appearance: Appearance = .system) {
        currentAppearance = appearance
    }

    func observeAppearance(_ onChange: (Appearance) -> Void) async {
        await changes.collect(onChange)
    }

    /// Like the store: saves the choice and emits it.
    func setAppearance(appearance: Appearance) {
        selected.append(appearance)
        currentAppearance = appearance
        changes.send(appearance)
    }
}
