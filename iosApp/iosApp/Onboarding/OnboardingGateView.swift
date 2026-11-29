// The onboarding gate at the root, as a view modifier on the app shell (so RootView only adds one line): while the
// shared OnboardingGate says onboarding is needed, the questions show instead of the app; otherwise the app shows,
// with the health re-consent prompt (s-consent after its text changed) as a sheet when the gate asks for it.
// Swiping the prompt away is the same as "Not now". Android twin: ui/root/RootRoute.kt (the gate part).
import SwiftUI

extension View {
    /// Nil (tests, previews): the app as it is.
    func onboardingGate(_ gate: OnboardingGateModel?) -> some View {
        modifier(OnboardingGateModifier(gate: gate))
    }
}

private struct OnboardingGateModifier: ViewModifier {
    let gate: OnboardingGateModel?

    func body(content: Content) -> some View {
        if let gate {
            GatedContent(gate: gate, content: content)
        } else {
            content
        }
    }
}

private struct GatedContent<Shell: View>: View {
    let gate: OnboardingGateModel
    let content: Shell

    var body: some View {
        Group {
            if let onboarding = gate.onboarding {
                OnboardingView(model: onboarding)
            } else {
                content.sheet(item: reconsent) { prompt in
                    HealthConsentView(model: prompt.model, onBack: { gate.reconsentDismissed() })
                }
            }
        }
        .task { await gate.observeNeedsOnboarding() }
        .task { await gate.observeReconsent() }
    }

    private var reconsent: Binding<ReconsentPrompt?> {
        Binding(
            get: { gate.visibleReconsent },
            set: { prompt in
                if prompt == nil {
                    gate.reconsentDismissed() // swiped down
                }
            }
        )
    }
}
