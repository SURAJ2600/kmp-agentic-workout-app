// "One last step": the consents every new account gives once (and again when the policy version changes). 16 or
// older and the Terms + Privacy Policy are required, so Continue stays disabled until both are ticked; marketing
// email is optional and never pre-ticked. No Back or cancel (the owner's decision). No design frame: built in the
// sign-in screens' style. Android twin: ui/auth/ConsentScreen.kt.
import Shared
import SwiftUI

struct ConsentView: View {
    let model: ConsentModel

    var body: some View {
        AuthScaffold(title: nil) {
            Text("One last step")
                .ybTextStyle(.headlineM)
                .foregroundStyle(Color.yb.text)
                .accessibilityAddTraits(.isHeader)
            Text("Confirm these to finish setting up your account.")
                .ybTextStyle(.bodyM)
                .foregroundStyle(Color.yb.textSecondary)
                .padding(.bottom, Tokens.Space.sm)
            VStack(spacing: 0) {
                YBCheckboxRow(
                    isOn: model.state.ageConfirmed,
                    label: Self.ageLabel,
                    testId: TestIds.shared.CONSENT_AGE_CHECK,
                    onToggle: { model.setAgeConfirmed($0) }
                )
                YBCheckboxRow(
                    isOn: model.state.termsAccepted,
                    label: LegalText.make(LegalText.agreeTerms, links: model.links),
                    testId: TestIds.shared.CONSENT_TERMS_CHECK,
                    onToggle: { model.setTermsAccepted($0) }
                )
                YBCheckboxRow(
                    isOn: model.state.marketingOptIn,
                    label: AttributedString(localized: "Send me training tips and product news (optional)"),
                    testId: TestIds.shared.CONSENT_MARKETING_CHECK,
                    onToggle: { model.setMarketingOptIn($0) }
                )
            }
        } bottom: {
            Button(action: model.accept) {
                YBButtonLabel(title: "Continue", busy: model.state.busy)
            }
            .buttonStyle(YBButtonStyle())
            .disabled(!model.canContinue)
            .accessibilityIdentifier(TestIds.shared.CONSENT_CONTINUE)
        }
        // A container: without it the screen id replaces Continue's own id (QA M10 #3).
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier(TestIds.shared.CONSENT_SCREEN)
        .task { await model.observe() }
    }

    private static var ageLabel: AttributedString {
        var label = AttributedString(localized: "I’m 16 or older")
        label.inlinePresentationIntent = .stronglyEmphasized
        return label
    }
}

#if DEBUG
    #Preview("One last step · dark") {
        ConsentView(model: .preview(ageConfirmed: true))
            .preferredColorScheme(.dark)
    }

    #Preview("Ready · light · large type") {
        ConsentView(model: .preview(ageConfirmed: true, termsAccepted: true))
            .preferredColorScheme(.light)
            .environment(\.dynamicTypeSize, .accessibility3)
    }
#endif
