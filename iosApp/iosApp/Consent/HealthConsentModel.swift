// Bridges the shared HealthConsentStore (s-consent: "Can your coach use your health details?") into SwiftUI. The rules
// (the "I'm 16 or older" box, what "Not now" records, a re-consent recording nothing) live in the store; this model
// forwards taps and reports the answer to whoever showed the screen (onboarding, Profile › Body stats, or the
// re-consent prompt). One model per screen; it closes its store when it goes away.
// Android twin: ui/consent/HealthConsentScreen.kt (its ViewModel part).
import Foundation
import Observation
import Shared

/// What HealthConsentModel needs from the store. The Kotlin HealthConsentStore conforms below; tests use a fake.
@MainActor
protocol HealthConsentSource: AnyObject {
    var currentState: HealthConsentUiState { get }
    func observeStates(_ onState: (HealthConsentUiState) -> Void) async
    /// Agreed → true, Not now → false.
    func observeAnswers(_ onAnswer: (Bool) -> Void) async
    func onAgeConfirmedChange(checked: Bool)
    func agree()
    func notNow()
    func close()
}

extension HealthConsentStore: HealthConsentSource {
    var currentState: HealthConsentUiState {
        state.value
    }

    func observeStates(_ onState: (HealthConsentUiState) -> Void) async {
        for await newState in state {
            onState(newState)
        }
    }

    func observeAnswers(_ onAnswer: (Bool) -> Void) async {
        for await event in events {
            switch onEnum(of: event) {
            case .agreed: onAnswer(true)
            case .notNow: onAnswer(false)
            }
        }
    }
}

@MainActor
@Observable
final class HealthConsentModel {
    private(set) var state: HealthConsentUiState
    /// "Read the privacy policy": nil until GET /v1/config answered (offline: never), and the link stays hidden.
    private(set) var privacyURL: URL?
    @ObservationIgnored private let store: any HealthConsentSource
    /// Where the policy link comes from: the shared ConsentStore loads /v1/config's links when it starts.
    @ObservationIgnored private let links: (any ConsentStateSource)?
    /// Called once the store recorded the answer (true = agreed).
    @ObservationIgnored var onAnswer: @MainActor (Bool) -> Void

    init(
        store: any HealthConsentSource,
        links: (any ConsentStateSource)? = nil,
        onAnswer: @escaping @MainActor (Bool) -> Void = { _ in }
    ) {
        self.store = store
        self.links = links
        self.onAnswer = onAnswer
        state = store.currentState
    }

    // Run by two separate `.task`s (state and events in one task group crash the Swift 6.2.1 compiler).

    func observeState() async {
        await store.observeStates { state = $0 }
    }

    func observePrivacyLink() async {
        guard let links else { return }
        showPrivacyLink(links.currentState)
        await links.observeStates { showPrivacyLink($0) }
    }

    private func showPrivacyLink(_ linkState: ConsentUiState) {
        if let privacy = linkState.links?.privacy {
            privacyURL = URL(string: privacy)
        }
    }

    func observeAnswers() async {
        await store.observeAnswers { onAnswer($0) }
    }

    func setAgeConfirmed(_ checked: Bool) {
        store.onAgeConfirmedChange(checked: checked)
    }

    func agree() {
        store.agree()
    }

    func notNow() {
        store.notNow()
    }

    isolated deinit {
        store.close()
        links?.close()
    }
}
