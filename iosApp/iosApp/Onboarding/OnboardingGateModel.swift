// Whether the root shows onboarding instead of the app, and whether the health re-consent prompt (s-consent after
// the health text changed) sits over the app. Both answers come from the shared OnboardingGate (one for the whole
// app); this model follows them and makes a fresh OnboardingModel / HealthConsentModel each time one is needed, and
// drops it (closing its store) when the gate says it's done.
// Android twin: ui/root/RootRoute.kt (the onboarding gate part).
import Observation
import Shared

/// What OnboardingGateModel needs from the gate. The Kotlin OnboardingGate conforms below; tests use a fake.
@MainActor
protocol OnboardingGateSource: AnyObject {
    var currentNeedsOnboarding: Bool { get }
    var currentShowReconsentPrompt: Bool { get }
    func observeNeedsOnboarding(_ onChange: (Bool) -> Void) async
    func observeShowReconsentPrompt(_ onChange: (Bool) -> Void) async
}

extension OnboardingGate: OnboardingGateSource {
    var currentNeedsOnboarding: Bool {
        needsOnboarding.value.boolValue
    }

    var currentShowReconsentPrompt: Bool {
        showReconsentPrompt.value.boolValue
    }

    func observeNeedsOnboarding(_ onChange: (Bool) -> Void) async {
        for await value in needsOnboarding {
            onChange(value.boolValue)
        }
    }

    func observeShowReconsentPrompt(_ onChange: (Bool) -> Void) async {
        for await value in showReconsentPrompt {
            onChange(value.boolValue)
        }
    }
}

/// The re-consent prompt's model, Identifiable so it can drive `.sheet(item:)`.
struct ReconsentPrompt: Identifiable {
    let model: HealthConsentModel
    var id: ObjectIdentifier {
        ObjectIdentifier(model)
    }
}

@MainActor
@Observable
final class OnboardingGateModel {
    /// The questions' model while onboarding is needed, nil otherwise.
    private(set) var onboarding: OnboardingModel?
    /// The re-consent prompt while the gate asks for it, nil otherwise.
    private(set) var reconsent: ReconsentPrompt?
    /// Swiped away: hidden at once, but kept (its store still records the "Not now") until the gate turns false.
    private var reconsentHidden = false

    @ObservationIgnored private let source: any OnboardingGateSource
    @ObservationIgnored private let makeOnboarding: @MainActor () -> OnboardingModel
    @ObservationIgnored private let makeHealthConsent: @MainActor () -> HealthConsentModel

    init(
        source: any OnboardingGateSource,
        makeOnboarding: @escaping @MainActor () -> OnboardingModel,
        makeHealthConsent: @escaping @MainActor () -> HealthConsentModel
    ) {
        self.source = source
        self.makeOnboarding = makeOnboarding
        self.makeHealthConsent = makeHealthConsent
        applyNeedsOnboarding(source.currentNeedsOnboarding)
        applyShowReconsent(source.currentShowReconsentPrompt)
    }

    var needsOnboarding: Bool {
        onboarding != nil
    }

    /// What the sheet shows: nothing once swiped away.
    var visibleReconsent: ReconsentPrompt? {
        reconsentHidden ? nil : reconsent
    }

    // Two observe functions, each run by its own `.task`: following both flows in one task group crashes the Swift
    // 6.2.1 compiler's concurrency check.

    func observeNeedsOnboarding() async {
        await source.observeNeedsOnboarding { applyNeedsOnboarding($0) }
    }

    func observeReconsent() async {
        await source.observeShowReconsentPrompt { applyShowReconsent($0) }
    }

    /// The prompt was swiped away: the same as "Not now" (records nothing, not asked again until the next app open).
    func reconsentDismissed() {
        guard let reconsent, !reconsentHidden else { return }
        reconsentHidden = true
        reconsent.model.notNow()
    }

    private func applyNeedsOnboarding(_ needed: Bool) {
        if needed {
            if onboarding == nil {
                onboarding = makeOnboarding()
            }
        } else {
            onboarding = nil
        }
    }

    private func applyShowReconsent(_ show: Bool) {
        if show {
            if reconsent == nil {
                reconsent = ReconsentPrompt(model: makeHealthConsent())
            }
        } else {
            reconsent = nil
            reconsentHidden = false
        }
    }
}
