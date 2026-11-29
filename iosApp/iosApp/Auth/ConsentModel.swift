// Bridges the shared Kotlin ConsentStore ("One last step") into SwiftUI. The rule (Continue needs 16+ and Terms +
// Privacy; marketing optional), the Terms/Privacy links from GET /v1/config and recording the ticks all live in the
// store; this model forwards taps and turns the links into URLs. One model per NeedsConsent (RootModel creates it);
// it closes its store when it goes away.
// Android twin: androidApp ui/auth/ConsentViewModel.kt.
import Foundation
import Observation
import Shared

/// What ConsentModel needs from the store. The Kotlin ConsentStore conforms below; tests use a Swift fake.
@MainActor
protocol ConsentStateSource: AnyObject {
    var currentState: ConsentUiState { get }
    func observeStates(_ onState: (ConsentUiState) -> Void) async
    func onAgeConfirmedChange(checked: Bool)
    func onTermsAcceptedChange(checked: Bool)
    func onMarketingOptInChange(checked: Bool)
    func accept()
    func close()
}

extension ConsentStore: ConsentStateSource {
    var currentState: ConsentUiState {
        state.value
    }

    func observeStates(_ onState: (ConsentUiState) -> Void) async {
        for await newState in state {
            onState(newState)
        }
    }
}

/// Where "Terms" and "Privacy Policy" link to.
struct LegalLinks: Equatable {
    let terms: URL
    let privacy: URL
}

@MainActor
@Observable
final class ConsentModel {
    private(set) var state: ConsentUiState
    @ObservationIgnored private let store: any ConsentStateSource

    init(store: any ConsentStateSource) {
        self.store = store
        state = store.currentState
    }

    /// Runs for as long as the screen is on screen (`.task`): follows the store.
    func observe() async {
        await store.observeStates { state = $0 }
    }

    /// Continue needs both required ticks and no save running; the rule is the store's.
    var canContinue: Bool {
        state.canContinue
    }

    /// Nil until /v1/config answered (or offline): the words then show without links.
    var links: LegalLinks? {
        guard let links = state.links,
              let terms = URL(string: links.terms),
              let privacy = URL(string: links.privacy)
        else { return nil }
        return LegalLinks(terms: terms, privacy: privacy)
    }

    func setAgeConfirmed(_ checked: Bool) {
        store.onAgeConfirmedChange(checked: checked)
    }

    func setTermsAccepted(_ checked: Bool) {
        store.onTermsAcceptedChange(checked: checked)
    }

    func setMarketingOptIn(_ checked: Bool) {
        store.onMarketingOptInChange(checked: checked)
    }

    func accept() {
        store.accept()
    }

    isolated deinit { store.close() } // runs on the main actor, so it may touch `store` (Swift 6.2)
}
