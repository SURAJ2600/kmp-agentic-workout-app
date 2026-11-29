// Bridges the shared Kotlin AuthStore (save-progress sheet, Create account, Sign in) into SwiftUI. All rules
// (validation, linking, error mapping) live in the store; this model only forwards taps and turns the store's enums
// into the texts the screens show. The consents come after, on "One last step" (ConsentModel).
// One model per open screen (RootModel creates it); it closes its store when it goes away.
// Android twin: androidApp ui/auth/AuthViewModel.kt.
import Foundation
import Observation
import Shared

/// What AuthModel needs from the store. The Kotlin AuthStore conforms below; tests use a Swift fake.
/// The method names are the Kotlin ones, so AuthStore conforms without wrappers.
@MainActor
protocol AuthStateSource: AnyObject {
    var currentState: AuthUiState { get }
    func observeStates(_ onState: (AuthUiState) -> Void) async
    func onEmailChange(email: String)
    func onPasswordChange(password: String)
    func createAccount()
    func signInWithEmail()
    func continueWith(provider: IdpProvider)
    func signInWith(provider: IdpProvider)
    func confirmSwitch()
    func cancelSwitch()
    func navigationHandled()
    func close()
}

extension AuthStore: AuthStateSource {
    var currentState: AuthUiState {
        state.value
    }

    func observeStates(_ onState: (AuthUiState) -> Void) async {
        for await newState in state {
            onState(newState)
        }
    }
}

/// Where a screen goes next, from the store's AuthNavigation (a Swift enum so SwiftUI's onChange can compare it).
enum AuthDestination: Equatable {
    /// Signed in or linked: close the auth screens.
    case done
    /// The email already has an account: open Sign in with it filled in.
    case signIn(email: String)
}

/// The form-level message, ready to show as a banner.
struct AuthBanner {
    let lead: LocalizedStringResource?
    let text: LocalizedStringResource
    let tone: YBBanner.Tone
}

@MainActor
@Observable
final class AuthModel {
    private(set) var state: AuthUiState
    @ObservationIgnored private let store: any AuthStateSource

    init(store: any AuthStateSource) {
        self.store = store
        state = store.currentState
    }

    /// Runs for as long as the screen is on screen (`.task`): follows the store.
    func observe() async {
        await store.observeStates { state = $0 }
    }

    // MARK: - What the screens show

    /// Create account needs both fields filled; the rule is the store's.
    var canCreateAccount: Bool {
        state.canCreateAccount
    }

    var busy: Bool {
        state.busy
    }

    var emailError: LocalizedStringResource? {
        switch state.emailError {
        case nil: nil
        case .required: "Enter your email."
        case .invalidEmail, .passwordTooShort: "Enter an email like name@example.com."
        }
    }

    var passwordError: LocalizedStringResource? {
        switch state.passwordError {
        case nil: nil
        case .required: "Enter your password."
        case .passwordTooShort, .invalidEmail: "Use at least 8 characters."
        }
    }

    var banner: AuthBanner? {
        guard let message = state.message else { return nil }
        return switch message {
        case .wrongEmailOrPassword:
            // Decision 2: one generic hint, so nobody can learn which emails have accounts.
            AuthBanner(
                lead: nil,
                text: "Wrong email or password. If you signed up with Google or Apple, use that button.",
                tone: .error
            )
        case .useOtherSignInMethod:
            AuthBanner(
                lead: "You signed up with Google or Apple.",
                text: "Continue with that button to reach the same account.",
                tone: .info
            )
        case .weakPassword:
            AuthBanner(
                lead: nil,
                text: "Choose a stronger password: at least 8 characters and hard to guess.",
                tone: .error
            )
        case .noConnection:
            AuthBanner(
                lead: nil,
                text: "Signing in needs a connection. Check your internet and try again.",
                tone: .error
            )
        case .signInUnavailable:
            AuthBanner(lead: nil, text: "Sign-in isn’t available in this version of the app yet.", tone: .error)
        case .somethingWentWrong:
            AuthBanner(lead: nil, text: "Something went wrong. Please try again.", tone: .error)
        }
    }

    /// The Google/Apple account that already has its own user: "Switch to that account?".
    var switchAccountPrompt: IdpProvider? {
        state.switchAccountPrompt
    }

    var destination: AuthDestination? {
        guard let navigation = state.navigation else { return nil }
        return switch onEnum(of: navigation) {
        case .done: .done
        case let .goToSignIn(goTo): .signIn(email: goTo.email)
        }
    }

    // MARK: - Taps (forwarded to the store)

    func setEmail(_ email: String) {
        store.onEmailChange(email: email)
    }

    func setPassword(_ password: String) {
        store.onPasswordChange(password: password)
    }

    func createAccount() {
        store.createAccount()
    }

    func signInWithEmail() {
        store.signInWithEmail()
    }

    /// Save progress / Create account: link Google or Apple to the guest (same UID).
    func continueWith(_ provider: IdpProvider) {
        store.continueWith(provider: provider)
    }

    /// Sign in: sign in with Google or Apple.
    func signInWith(_ provider: IdpProvider) {
        store.signInWith(provider: provider)
    }

    func confirmSwitch() {
        store.confirmSwitch()
    }

    func cancelSwitch() {
        store.cancelSwitch()
    }

    /// Fills the email once (Sign in opened from Create account's "email already has an account").
    func prefillEmail(_ email: String) {
        if !email.isEmpty, state.email.isEmpty {
            setEmail(email)
        }
    }

    /// Takes the pending destination and tells the store it was handled, so it runs only once.
    func takeDestination() -> AuthDestination? {
        guard let destination else { return nil }
        store.navigationHandled()
        return destination
    }

    isolated deinit { store.close() } // runs on the main actor, so it may touch `store` (Swift 6.2)
}
