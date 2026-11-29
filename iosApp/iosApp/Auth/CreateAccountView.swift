// Create account (s-create-account): link Apple, Google or email + password to the guest (same UID). The consents
// (16+, Terms + Privacy, marketing) come after, on "One last step". Android twin: ui/auth/CreateAccountScreen.kt.
import Shared
import SwiftUI

struct CreateAccountView: View {
    let model: AuthModel
    var onClose: (() -> Void)?
    let onDone: () -> Void
    let onGoToSignIn: (String) -> Void

    var body: some View {
        CreateAccountContent(model: model, onClose: onClose)
            .task { await model.observe() }
            .onAuthDestination(model, onDone: onDone, onSignIn: onGoToSignIn)
            .switchAccountAlert(model)
    }
}

struct CreateAccountContent: View {
    let model: AuthModel
    var onClose: (() -> Void)?

    var body: some View {
        AuthScaffold(title: "Create account", onClose: onClose) {
            IdpButtons(
                enabled: !model.busy,
                appleTestId: TestIds.shared.AUTH_APPLE,
                googleTestId: TestIds.shared.AUTH_GOOGLE,
                onProvider: { model.continueWith($0) }
            )
            OrWithEmailDivider()
                .padding(.vertical, Tokens.Space.xs)
            EmailField(model: model)
            YBTextField(
                label: "Password",
                text: Binding(get: { model.state.password }, set: { model.setPassword($0) }),
                help: model.passwordError ?? "At least 8 characters",
                isError: model.passwordError != nil,
                secure: true,
                testId: TestIds.shared.AUTH_PASSWORD
            )
            .textContentType(.newPassword)
            .submitLabel(.done)
            .onSubmit(model.createAccount)
            AuthMessageBanner(banner: model.banner)
        } bottom: {
            Button(action: model.createAccount) {
                YBButtonLabel(title: "Create account", busy: model.busy)
            }
            .buttonStyle(YBButtonStyle())
            .disabled(!model.canCreateAccount)
            .accessibilityIdentifier(TestIds.shared.AUTH_CREATE_ACCOUNT)
            Text("Your guest workouts and answers move into this account.")
                .ybTextStyle(.caption)
                .foregroundStyle(Color.yb.textTertiary)
                .multilineTextAlignment(.center)
        }
    }
}

/// The email field of Create account and Sign in.
struct EmailField: View {
    let model: AuthModel

    var body: some View {
        YBTextField(
            label: "Email",
            text: Binding(get: { model.state.email }, set: { model.setEmail($0) }),
            help: model.emailError,
            isError: model.emailError != nil,
            testId: TestIds.shared.AUTH_EMAIL
        )
        .textContentType(.emailAddress)
        .keyboardType(.emailAddress)
        .textInputAutocapitalization(.never)
        .autocorrectionDisabled()
        .submitLabel(.next)
    }
}

#if DEBUG
    #Preview("Create account · dark") {
        NavigationStack {
            CreateAccountContent(
                model: .preview(
                    email: "sam.lee@mail.com",
                    password: "secret-pass"
                )
            )
        }
        .preferredColorScheme(.dark)
    }

    #Preview("Errors · light") {
        NavigationStack {
            CreateAccountContent(
                model: .preview(
                    email: "sam",
                    password: "short",
                    emailError: .invalidEmail,
                    passwordError: .passwordTooShort
                )
            )
        }
        .preferredColorScheme(.light)
    }

    #Preview("Large type") {
        NavigationStack { CreateAccountContent(model: .preview()) }
            .environment(\.dynamicTypeSize, .accessibility3)
    }
#endif
