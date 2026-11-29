// Bridges the shared OnboardingStore (s-goal … s-body-stats) into SwiftUI, like an Android wizard ViewModel. The
// steps, "Continue" rules, skipping and saving all live in the store; this model forwards taps, converts what the
// user typed in lb or feet-inches to kg and cm (BodyUnits, so values never drift) and owns the health-consent step's
// model. One model per onboarding run (OnboardingGateModel makes it); it closes its store when it goes away.
// Android twin: ui/onboarding/OnboardingViewModel.kt.
import Observation
import Shared

/// What OnboardingModel needs from the store. The Kotlin OnboardingStore conforms through LiveOnboardingSource;
/// tests use a fake.
@MainActor
protocol OnboardingSource: AnyObject {
    var currentState: OnboardingUiState { get }
    func observeStates(_ onState: (OnboardingUiState) -> Void) async
    func observeFinished(_ onFinished: () -> Void) async
    func onGoalSelected(goal: String)
    func onExperienceSelected(experience: String)
    func onDaysPerWeekChange(days: Int32)
    func onTrainingDayToggle(day: Int32)
    func onSessionMinutesSelected(minutes: Int32)
    func onLocationSelected(locationType: String)
    func onInjuryToggle(bodyArea: String, side: String?)
    func onInjuryNoteChange(bodyArea: String, note: String)
    func onHeightChange(heightCm: KotlinDouble?)
    func onWeightChange(weightKg: KotlinDouble?)
    func onAgeChange(age: KotlinInt?)
    func onSexSelected(sex: String?)
    func next()
    func skip()
    func back()
    func onHealthConsentAnswered(agreed: Bool)
    func close()
}

extension OnboardingStore: OnboardingSource {
    var currentState: OnboardingUiState {
        state.value
    }

    func observeStates(_ onState: (OnboardingUiState) -> Void) async {
        for await newState in state {
            onState(newState)
        }
    }

    func observeFinished(_ onFinished: () -> Void) async {
        for await event in events {
            switch onEnum(of: event) {
            case .finished: onFinished()
            }
        }
    }
}

/// s-body-stats' kg / lb switch: the user's units live in the profile (the logger uses them too), not in the
/// onboarding store, so this goes straight to the shared ProfileRepository.
enum WeightUnitSetter {
    @MainActor
    static func live(_ units: String) {
        let ready = IosDependencies.shared.sessionStore().state.value as? SessionStateReady
        // Kotlin objects aren't marked Sendable; the repository does its work on the main thread.
        let repository = UncheckedKotlin(IosProfileDependencies.shared.profileRepository())
        Task { try? await repository.value.setWeightUnit(uid: ready?.uid, units: units) }
    }
}

/// Carries a non-Sendable Kotlin object into a nonisolated `async` call that SKIE generated.
struct UncheckedKotlin<Value>: @unchecked Sendable {
    let value: Value
    init(_ value: Value) {
        self.value = value
    }
}

@MainActor
@Observable
final class OnboardingModel {
    private(set) var state: OnboardingUiState
    /// The consent step's model while that step shows (a fresh one each time), nil otherwise.
    private(set) var healthConsent: HealthConsentModel?
    @ObservationIgnored private let store: any OnboardingSource
    @ObservationIgnored private let makeHealthConsent: @MainActor () -> HealthConsentModel
    @ObservationIgnored private let setUnits: @MainActor (String) -> Void

    init(
        store: any OnboardingSource,
        makeHealthConsent: @escaping @MainActor () -> HealthConsentModel,
        setWeightUnit: @escaping @MainActor (String) -> Void = { WeightUnitSetter.live($0) }
    ) {
        self.store = store
        self.makeHealthConsent = makeHealthConsent
        setUnits = setWeightUnit
        state = store.currentState
        syncHealthConsent()
    }

    // Two `.task`s (state and events in one task group crash the Swift 6.2.1 compiler).

    func observeState() async {
        await store.observeStates { newState in
            state = newState
            syncHealthConsent()
        }
    }

    /// Nothing to do on Finished: the gate turns false once the answers are saved and the app shows.
    func observeEvents() async {
        await store.observeFinished {}
    }

    // MARK: - Progress (the design's "Question n of 6" and its 6 segments)

    static let questionCount = 6

    /// 1-based; the consent screen isn't a question (it has no progress bar).
    var questionNumber: Int {
        Self.questionNumber(for: state.step)
    }

    static func questionNumber(for step: OnboardingStep) -> Int {
        switch step {
        case .goal: 1
        case .experience: 2
        case .schedule: 3
        case .location: 4
        case .consent, .injuries: 5
        case .bodyStats: 6
        }
    }

    // MARK: - Answers

    func selectGoal(_ goal: String) {
        store.onGoalSelected(goal: goal)
    }

    func selectExperience(_ experience: String) {
        store.onExperienceSelected(experience: experience)
    }

    func setDaysPerWeek(_ days: Int) {
        store.onDaysPerWeekChange(days: Int32(days))
    }

    func toggleTrainingDay(_ day: Int) {
        store.onTrainingDayToggle(day: Int32(day))
    }

    func selectSessionMinutes(_ minutes: Int) {
        store.onSessionMinutesSelected(minutes: Int32(minutes))
    }

    func selectLocation(_ location: String) {
        store.onLocationSelected(locationType: location)
    }

    func toggleInjury(bodyArea: String, side: String?) {
        store.onInjuryToggle(bodyArea: bodyArea, side: side)
    }

    func setInjuryNote(bodyArea: String, note: String) {
        store.onInjuryNoteChange(bodyArea: bodyArea, note: note)
    }

    /// What the user typed in the weight box, in their units; nil (empty or not a number) clears it.
    func setWeight(_ value: Double?) {
        let weightKg = value.map {
            BodyUnits.shared.weightKgFromDisplay(
                value: $0,
                units: state.weightUnit,
                previousKg: state.answers.weightKg
            )
        }
        store.onWeightChange(weightKg: weightKg.map { KotlinDouble(value: $0) })
    }

    /// A whole-cm height; nil clears it.
    func setHeightCm(_ wholeCm: Int?) {
        let value = wholeCm
            .map { BodyUnits.shared.heightCmFromWholeCm(cm: Int32($0), previousCm: state.answers.heightCm) }
        store.onHeightChange(heightCm: value.map { KotlinDouble(value: $0) })
    }

    /// A feet-and-inches height; nil clears it.
    func setHeight(feet: Int?, inches: Int?) {
        guard let feet else {
            store.onHeightChange(heightCm: nil)
            return
        }
        let value = BodyUnits.shared.heightCmFromFeetInches(
            value: FeetInches(feet: Int32(feet), inches: Int32(inches ?? 0)),
            previousCm: state.answers.heightCm
        )
        store.onHeightChange(heightCm: KotlinDouble(value: value))
    }

    func setAge(_ age: Int?) {
        store.onAgeChange(age: age.map { KotlinInt(value: Int32($0)) })
    }

    func selectSex(_ sex: String?) {
        store.onSexSelected(sex: sex)
    }

    func setWeightUnit(_ units: String) {
        setUnits(units)
    }

    // MARK: - Navigation

    func next() {
        store.next()
    }

    func skip() {
        store.skip()
    }

    func back() {
        store.back()
    }

    private func syncHealthConsent() {
        if state.step == .consent {
            if healthConsent == nil {
                healthConsent = makeHealthConsent()
                healthConsent?.onAnswer = { [weak self] agreed in
                    self?.store.onHealthConsentAnswered(agreed: agreed)
                }
            }
        } else {
            healthConsent = nil
        }
    }

    isolated deinit { store.close() }
}
