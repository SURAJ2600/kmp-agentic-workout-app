// Sign in (s-sign-in): "I already have an account" lands here. Apple/Google or email + password. A wrong password
// shows one generic hint (decision 2); the "you signed up with …" banner only when the SDK says so.
// "Forgot password?" is hidden until password-reset email exists (M15, decision 3). Android twin:
// ui/auth/SignInScreen.kt.
import Shared
import SwiftUI

struct SignInView: View {
    let model: AuthModel
    /// Pre-fills the email (Create account found the email already has an account).
    var initialEmail = ""
    var onClose: (() -> Void)?
    let onDone: () -> Void

    var body: some View {
        SignInContent(model: model, onClose: onClose)
            .task { await model.observe() }
            .onAppear { model.prefillEmail(initialEmail) }
            .onAuthDestination(model, onDone: onDone)
            .switchAccountAlert(model)
    }
}

struct SignInContent: View {
    let model: AuthModel
    var onClose: (() -> Void)?

    var body: some View {
        AuthScaffold(title: "Sign in", onClose: onClose) {
            Text("Welcome back")
                .ybTextStyle(.headlineM)
                .foregroundStyle(Color.yb.text)
                .accessibilityAddTraits(.isHeader)
            Text("Your history, Rex’s memory and your subscription come back.")
                .ybTextStyle(.bodyM)
                .foregroundStyle(Color.yb.textSecondary)
                .padding(.bottom, Tokens.Space.sm)
            IdpButtons(
                enabled: !model.busy,
                appleTestId: TestIds.shared.AUTH_APPLE,
                googleTestId: TestIds.shared.AUTH_GOOGLE,
                onProvider: { model.signInWith($0) }
            )
            OrWithEmailDivider()
                .padding(.vertical, Tokens.Space.xs)
            EmailField(model: model)
            AuthMessageBanner(banner: model.banner)
            YBTextField(
                label: "Password",
                text: Binding(get: { model.state.password }, set: { model.setPassword($0) }),
                placeholder: "Password",
                help: model.passwordError,
                isError: model.passwordError != nil,
                secure: true,
                testId: TestIds.shared.AUTH_PASSWORD
            )
            .textContentType(.password)
            .submitLabel(.go)
            .onSubmit(model.signInWithEmail)
        } bottom: {
            Button(action: model.signInWithEmail) {
                YBButtonLabel(title: "Sign in", busy: model.busy)
            }
            .buttonStyle(YBButtonStyle())
            .disabled(model.busy)
            .accessibilityIdentifier(TestIds.shared.AUTH_SIGN_IN)
        }
    }
}

#if DEBUG
    #Preview("Sign in · other method · dark") {
        NavigationStack {
            SignInContent(model: .preview(email: "sam.lee@mail.com", message: .useOtherSignInMethod))
        }
        .preferredColorScheme(.dark)
    }

    #Preview("Wrong password · light") {
        NavigationStack {
            SignInContent(model: .preview(email: "sam.lee@mail.com", password: "nope", message: .wrongEmailOrPassword))
        }
        .preferredColorScheme(.light)
    }

    #Preview("Large type") {
        NavigationStack { SignInContent(model: .preview()) }
            .environment(\.dynamicTypeSize, .accessibility3)
    }
#endif
