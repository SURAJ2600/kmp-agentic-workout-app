// Pieces the save-progress sheet, Create account and Sign in share: the Apple/Google buttons, the "or with email"
// divider, the legal text with Terms/Privacy links (One last step), the "switch account" alert and the navigation
// hand-off.
// Android twin: ui/auth/AuthCommon.kt + AuthScaffold.kt.
import Shared
import SwiftUI

/// "Continue with Apple" (filled, secondary height) over "Continue with Google" (tonal, outlined).
/// Plain-styled until the official button assets arrive with the real providers (M19).
struct IdpButtons: View {
    let enabled: Bool
    let appleTestId: String
    let googleTestId: String
    let onProvider: (IdpProvider) -> Void

    var body: some View {
        VStack(spacing: Tokens.Space.sm) {
            Button {
                onProvider(.apple)
            } label: {
                YBButtonLabel(title: "Continue with Apple", systemImage: "apple.logo")
            }
            .buttonStyle(YBButtonStyle(kind: .filled, minHeight: Tokens.Size.buttonSecondary))
            .accessibilityIdentifier(appleTestId)

            Button {
                onProvider(.google)
            } label: {
                YBButtonLabel(title: "Continue with Google")
            }
            .buttonStyle(YBButtonStyle(kind: .tonalOutlined))
            .accessibilityIdentifier(googleTestId)
        }
        .disabled(!enabled)
    }
}

/// A hairline, "or with email", a hairline.
struct OrWithEmailDivider: View {
    var body: some View {
        HStack(spacing: Tokens.Space.md) {
            line
            Text("or with email")
                .ybTextStyle(.caption)
                .foregroundStyle(Color.yb.textTertiary)
            line
        }
    }

    private var line: some View {
        Rectangle().fill(Color.yb.outline).frame(height: Tokens.Border.hairline).accessibilityHidden(true)
    }
}

/// The form-level message as a banner (E2E id `auth_message`), or nothing.
struct AuthMessageBanner: View {
    let banner: AuthBanner?

    var body: some View {
        if let banner {
            YBBanner(text: banner.text, lead: banner.lead, tone: banner.tone)
                .accessibilityIdentifier(TestIds.shared.AUTH_MESSAGE)
        }
    }
}

enum LegalText {
    /// The sentence's "Terms" and "Privacy Policy" link to the documents when `links` are loaded; otherwise they
    /// are plain words. The localized sentence marks them as Markdown links to placeholder URLs, swapped here, so
    /// translators keep the whole sentence (and the link words) in one string.
    static func make(_ resource: LocalizedStringResource, links: LegalLinks?) -> AttributedString {
        var text = AttributedString(localized: resource)
        for run in text.runs {
            guard let link = run.link else { continue }
            let target: URL? = switch link {
            case termsPlaceholder: links?.terms
            case privacyPlaceholder: links?.privacy
            default: link
            }
            text[run.range].link = target
            text[run.range].underlineStyle = target == nil ? nil : .single
        }
        return text
    }

    static let agreeTerms: LocalizedStringResource =
        "I agree to the [Terms](yb-legal:terms) and [Privacy Policy](yb-legal:privacy)"

    private static let termsPlaceholder = URL(string: "yb-legal:terms")
    private static let privacyPlaceholder = URL(string: "yb-legal:privacy")
}

extension View {
    /// "Switch to that account?" when the Google/Apple account already has its own user.
    func switchAccountAlert(_ model: AuthModel) -> some View {
        alert(
            "Switch to that account?",
            isPresented: Binding(
                get: { model.switchAccountPrompt != nil },
                set: { shown in
                    if !shown, model.switchAccountPrompt != nil {
                        model.cancelSwitch()
                    }
                }
            ),
            presenting: model.switchAccountPrompt
        ) { _ in
            Button("Switch account", action: model.confirmSwitch)
                .accessibilityIdentifier(TestIds.shared.AUTH_SWITCH_CONFIRM)
            Button("Cancel", role: .cancel, action: model.cancelSwitch)
                .accessibilityIdentifier(TestIds.shared.AUTH_SWITCH_CANCEL)
        } message: { _ in
            // M06 (D2): after the switch the ownership sheet offers to add the guest's workouts to that account.
            Text("That account already exists. Switch to it? You can add this phone’s workouts next.")
        }
    }

    /// Acts once on the store's navigation: `onDone` after a sign-in or link, `onSignIn` when the email has an account.
    func onAuthDestination(
        _ model: AuthModel,
        onDone: @escaping () -> Void,
        onSignIn: @escaping (String) -> Void = { _ in }
    ) -> some View {
        onChange(of: model.destination, initial: true) { _, _ in
            switch model.takeDestination() {
            case nil: break
            case .done: onDone()
            case let .signIn(email): onSignIn(email)
            }
        }
    }
}

extension IdpProvider {
    var displayName: String {
        self == .apple ? "Apple" : "Google" // brand names: not translated
    }
}
