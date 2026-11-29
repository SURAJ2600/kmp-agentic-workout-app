// Debug-only helpers to build auth state in Swift, for previews and tests (Kotlin's default arguments don't reach
// Swift, so AuthUiState's initializer needs every field).
#if DEBUG
    import Foundation
    import Shared

    extension AuthUiState {
        static func make(
            email: String = "",
            password: String = "",
            emailError: FieldError? = nil,
            passwordError: FieldError? = nil,
            busy: Bool = false,
            message: AuthMessage? = nil,
            switchAccountPrompt: IdpProvider? = nil,
            navigation: AuthNavigation? = nil
        ) -> AuthUiState {
            AuthUiState(
                email: email,
                password: password,
                emailError: emailError,
                passwordError: passwordError,
                busy: busy,
                message: message,
                switchAccountPrompt: switchAccountPrompt,
                navigation: navigation
            )
        }
    }

    /// A store that only shows a fixed state (previews never start Koin or hit the network).
    @MainActor
    final class PreviewAuthSource: AuthStateSource {
        let currentState: AuthUiState
        init(_ state: AuthUiState) {
            currentState = state
        }

        func observeStates(_: (AuthUiState) -> Void) async {}
        func onEmailChange(email _: String) {}
        func onPasswordChange(password _: String) {}
        func createAccount() {}
        func signInWithEmail() {}
        func continueWith(provider _: IdpProvider) {}
        func signInWith(provider _: IdpProvider) {}
        func confirmSwitch() {}
        func cancelSwitch() {}
        func navigationHandled() {}
        func close() {}
    }

    extension AuthModel {
        static func preview(
            email: String = "",
            password: String = "",
            emailError: FieldError? = nil,
            passwordError: FieldError? = nil,
            message: AuthMessage? = nil
        ) -> AuthModel {
            let state = AuthUiState.make(
                email: email,
                password: password,
                emailError: emailError,
                passwordError: passwordError,
                message: message
            )
            return AuthModel(store: PreviewAuthSource(state))
        }
    }

    extension ConsentUiState {
        static func make(
            ageConfirmed: Bool = false,
            termsAccepted: Bool = false,
            marketingOptIn: Bool = false,
            busy: Bool = false,
            links: PolicyLinks? = PreviewConsent.links()
        ) -> ConsentUiState {
            ConsentUiState(
                ageConfirmed: ageConfirmed,
                termsAccepted: termsAccepted,
                marketingOptIn: marketingOptIn,
                busy: busy,
                links: links
            )
        }
    }

    enum PreviewConsent {
        /// A function, not a stored `static let`: Kotlin classes aren't Sendable.
        static func links() -> PolicyLinks {
            PolicyLinks(terms: "https://example.test/terms", privacy: "https://example.test/privacy")
        }
    }

    /// A consent store that only shows a fixed state.
    @MainActor
    final class PreviewConsentSource: ConsentStateSource {
        let currentState: ConsentUiState
        init(_ state: ConsentUiState) {
            currentState = state
        }

        func observeStates(_: (ConsentUiState) -> Void) async {}
        func onAgeConfirmedChange(checked _: Bool) {}
        func onTermsAcceptedChange(checked _: Bool) {}
        func onMarketingOptInChange(checked _: Bool) {}
        func accept() {}
        func close() {}
    }

    extension ConsentModel {
        static func preview(ageConfirmed: Bool = false, termsAccepted: Bool = false) -> ConsentModel {
            ConsentModel(store: PreviewConsentSource(.make(ageConfirmed: ageConfirmed, termsAccepted: termsAccepted)))
        }
    }
#endif
