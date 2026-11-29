// Bridges the shared ProfileStore (s-profile, s-account, Training, s-privacy) into SwiftUI. The cached profile, units,
// health-consent state, saving and the "needs consent first" rule live in the store; this model forwards taps,
// converts typed body stats to kg and cm (BodyUnits) and turns the store's events into what the screens show: the
// health-consent sheet, the body-stats editor, a "Saved" note or the field that was refused. M11: it makes the
// Memory viewer's model (a new Store each time it opens), counts the Memory row again when the viewer closes and
// reopens s-consent from the viewer's "Review consent" (agreeing makes the viewer read its list again).
// M10 coach styles: the Coach row opens "Edit companion" (name, face, coach style) as a sheet, after s-consent when
// the health consent isn't current; a save closes it and the row reads the coach again.
// reopens s-consent from the viewer's "Review consent" (agreeing makes the viewer read its list again). M17: it makes
// the Privacy & data model the same way and opens s-consent when AI use is turned on there.
// One model per Profile tab (made when the tab first opens); it closes its store when it goes away.
// Android twin: ui/profile/ProfileViewModel.kt.
import Observation
import Shared

/// What ProfileModel needs from the store. The Kotlin ProfileStore conforms below; tests use a fake.
@MainActor
protocol ProfileSource: AnyObject {
    var currentState: ProfileUiState { get }
    func observeStates(_ onState: (ProfileUiState) -> Void) async
    func observeEvents(_ onEvent: (ProfileEvent) -> Void) async
    func onWeightUnitChange(units: String)
    func onHeightUnitChange(unit: String)
    func onBodyStatsOpened()
    func saveTraining(training: TrainingSettings)
    func saveBodyStats(heightCm: KotlinDouble?, weightKg: KotlinDouble?, age: KotlinInt?, sex: String?)
    func withdrawHealthConsent()
    func refreshMemory()
    func refreshCoach()
    func onShown()
    func close()
}

extension ProfileStore: ProfileSource {
    var currentState: ProfileUiState {
        state.value
    }

    func observeStates(_ onState: (ProfileUiState) -> Void) async {
        for await newState in state {
            onState(newState)
        }
    }

    func observeEvents(_ onEvent: (ProfileEvent) -> Void) async {
        for await event in events {
            onEvent(event)
        }
    }
}

/// A short message after a save (shown on the screen that saved).
enum ProfileNotice: Equatable {
    case saved
    /// ProfileRules refused this field; nothing was saved.
    case invalid(field: String)
    /// Privacy › AI use turned off: health data is gone from this phone.
    case withdrawn
}

/// The one sheet over Profile. One `.sheet(item:)` for both, so going from s-consent straight to the editor is a
/// swap SwiftUI animates, not two sheets racing (one dismissing while the other presents).
enum ProfileSheet: Identifiable {
    case consent(HealthConsentModel)
    case bodyStats
    /// Profile › Coach: "Edit companion".
    case coach(CompanionSetupModel)

    var id: String {
        switch self {
        case let .consent(model): "consent-\(ObjectIdentifier(model).hashValue)"
        case .bodyStats: "bodyStats"
        case let .coach(model): "coach-\(ObjectIdentifier(model).hashValue)"
        }
    }
}

/// What the body-stats editor saves, as typed (in the user's units).
struct BodyStatsInput: Equatable {
    var weight: Double?
    var heightCm: Int?
    var feet: Int?
    var inches: Int?
    var age: Int?
    var sex: String?
}

@MainActor
@Observable
final class ProfileModel {
    private(set) var state: ProfileUiState
    /// s-consent (before body stats or the coach, or turning AI use back on), the body-stats editor or "Edit
    /// companion"; nil when closed.
    var sheet: ProfileSheet?
    /// The last save's outcome; `noticeCount` changes every time, so the same notice twice is seen twice.
    private(set) var notice: ProfileNotice?
    private(set) var noticeCount = 0
    /// Goes up each time s-consent, opened from Memory's "Review consent", was agreed: the viewer reads its list again.
    private(set) var memoryReloads = 0

    @ObservationIgnored private let store: any ProfileSource
    @ObservationIgnored private let makeHealthConsent: @MainActor () -> HealthConsentModel
    /// A new viewer model (and Store) per Memory screen; nil in previews and tests that don't open it.
    @ObservationIgnored let makeMemory: (@MainActor () -> MemoryModel)?
    /// M17: a new Privacy & data model (and Store) per open screen; nil in previews and tests that don't open it.
    @ObservationIgnored let makePrivacy: (@MainActor () -> PrivacyModel)?
    /// A new "Edit companion" model (and Store) per Coach sheet; nil in previews and tests that don't open it.
    @ObservationIgnored private let makeCoach: (@MainActor () -> CompanionSetupModel)?
    /// What the next ShowHealthConsent from the store is for (body stats, unless the Coach row just asked).
    @ObservationIgnored private var storeConsentReason = ConsentReason.bodyStats

    init(
        store: any ProfileSource,
        makeHealthConsent: @escaping @MainActor () -> HealthConsentModel,
        makeMemory: (@MainActor () -> MemoryModel)? = nil,
        makePrivacy: (@MainActor () -> PrivacyModel)? = nil,
        makeCoach: (@MainActor () -> CompanionSetupModel)? = nil
    ) {
        self.store = store
        self.makeHealthConsent = makeHealthConsent
        self.makeMemory = makeMemory
        self.makePrivacy = makePrivacy
        self.makeCoach = makeCoach
        state = store.currentState
    }

    // Two `.task`s (state and events in one task group crash the Swift 6.2.1 compiler).

    func observeState() async {
        await store.observeStates { state = $0 }
    }

    func observeEvents() async {
        await store.observeEvents { handle($0) }
    }

    // MARK: - Account › Units

    func setWeightUnit(_ units: String) {
        store.onWeightUnitChange(units: units)
    }

    func setHeightUnit(_ unit: String) {
        store.onHeightUnitChange(unit: unit)
    }

    // MARK: - Body stats

    /// Profile's Body stats row, or a row in Account › Body stats: the editor, or s-consent first.
    func openBodyStats() {
        if state.canEditBodyStats {
            sheet = .bodyStats
        } else {
            store.onBodyStatsOpened() // answers with ShowHealthConsent
        }
    }

    func saveBodyStats(_ input: BodyStatsInput) {
        let previous = state.profile
        let weightKg = input.weight.map {
            BodyUnits.shared.weightKgFromDisplay(value: $0, units: state.weightUnit, previousKg: previous.weightKg)
        }
        let heightCm: Double? = if state.heightUnit == HeightUnits.shared.FT_IN {
            input.feet.map {
                BodyUnits.shared.heightCmFromFeetInches(
                    value: FeetInches(feet: Int32($0), inches: Int32(input.inches ?? 0)),
                    previousCm: previous.heightCm
                )
            }
        } else {
            input.heightCm.map { BodyUnits.shared.heightCmFromWholeCm(cm: Int32($0), previousCm: previous.heightCm) }
        }
        store.saveBodyStats(
            heightCm: heightCm.map { KotlinDouble(value: $0) },
            weightKg: weightKg.map { KotlinDouble(value: $0) },
            age: input.age.map { KotlinInt(value: Int32($0)) },
            sex: input.sex
        )
    }

    // MARK: - Training

    func saveTraining(_ training: TrainingSettings) {
        store.saveTraining(training: training)
    }

    // MARK: - Privacy

    /// The AI-use switch turned on: s-consent (agreeing there records it).
    func turnOnHealthConsent() {
        showConsent(for: .privacy)
    }

    // MARK: - Memory

    /// "Review consent" on the Memory viewer's gate: s-consent; agreeing makes the viewer read its list again.
    func reviewMemoryConsent() {
        showConsent(for: .memory)
    }

    /// The Profile tab is shown (again): the coach row (name + style) and the Memory row's count are read afresh.
    func onShown() {
        store.onShown()
    }

    /// The Memory viewer closed: count the row again (it may have deleted some).
    func refreshMemory() {
        store.refreshMemory()
    }

    // MARK: - Coach

    /// Profile's Coach row (shown once there is a coach): "Edit companion", or s-consent first.
    func openCoach() {
        if state.canEditBodyStats {
            showCoach()
        } else {
            storeConsentReason = .coach
            store.onBodyStatsOpened() // the same consent check; answers with ShowHealthConsent
        }
    }

    /// After the confirm dialog.
    func withdrawHealthConsent() {
        store.withdrawHealthConsent()
    }

    func closeSheet() {
        sheet = nil
    }

    private func handle(_ event: ProfileEvent) {
        switch onEnum(of: event) {
        case .saved:
            if case .bodyStats = sheet {
                sheet = nil
            }
            post(.saved)
        case .showHealthConsent:
            showConsent(for: storeConsentReason)
            storeConsentReason = .bodyStats
        case let .invalid(invalid):
            post(.invalid(field: invalid.field))
        case .healthConsentWithdrawn:
            post(.withdrawn)
        }
    }

    /// Why s-consent opens: it decides what agreeing leads to.
    private enum ConsentReason {
        case bodyStats, privacy, memory, coach
    }

    private func showConsent(for reason: ConsentReason) {
        if case .consent = sheet {
            return
        }
        let consent = makeHealthConsent()
        consent.onAnswer = { [weak self] agreed in
            guard let self else { return }
            sheet = agreed && reason == .bodyStats ? .bodyStats : nil
            if agreed, reason == .memory {
                memoryReloads += 1
            }
            if agreed, reason == .coach {
                showCoach()
            }
        }
        sheet = .consent(consent)
    }

    private func showCoach() {
        guard let makeCoach else { return }
        let coach = makeCoach()
        coach.onSaved = { [weak self] in
            self?.sheet = nil
            self?.store.refreshCoach() // the row (and the Privacy footer's name) read the saved coach
        }
        sheet = .coach(coach)
    }

    private func post(_ notice: ProfileNotice) {
        self.notice = notice
        noticeCount += 1
    }

    isolated deinit { store.close() }
}
