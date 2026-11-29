// AuthModel: the iOS side of the save-progress sheet, Create account and Sign in (ports Android's step-10 cases).
import Foundation
import Shared
import Testing
@testable import YeahBuddy

@MainActor
struct AuthModelTests {
    private func model(_ state: AuthUiState = .make()) -> (AuthModel, FakeAuthSource) {
        let source = FakeAuthSource(state)
        return (AuthModel(store: source), source)
    }

    // MARK: - Create account: both fields, no ticks (they moved to One last step)

    @Test func createAccount_isEnabledOnceBothFieldsAreFilled() async {
        let (model, _) = model()
        let observing = Task { await model.observe() }
        #expect(!model.canCreateAccount)

        model.setEmail("sam@example.test")
        await waitUntil { !model.state.email.isEmpty }
        #expect(!model.canCreateAccount) // the password is still empty

        model.setPassword("secret-pass")
        await waitUntil { !model.state.password.isEmpty }
        #expect(model.canCreateAccount)
        observing.cancel()
    }

    @Test func createAccount_isDisabledWhileBusy() {
        let (model, _) = model(.make(email: "sam@example.test", password: "secret-pass", busy: true))

        #expect(!model.canCreateAccount)
        #expect(model.busy)
    }

    // MARK: - Field errors

    @Test(arguments: [
        (FieldError.required, "Enter your email."),
        (FieldError.invalidEmail, "Enter an email like name@example.com."),
    ])
    func emailError_showsItsText(error: FieldError, text: String) {
        let (model, _) = model(.make(emailError: error))

        #expect(model.emailError.map { String(localized: $0) } == text)
    }

    @Test(arguments: [
        (FieldError.required, "Enter your password."),
        (FieldError.passwordTooShort, "Use at least 8 characters."),
    ])
    func passwordError_showsItsText(error: FieldError, text: String) {
        let (model, _) = model(.make(passwordError: error))

        #expect(model.passwordError.map { String(localized: $0) } == text)
    }

    @Test func noErrors_showNoErrorTexts() {
        let (model, _) = model()

        #expect(model.emailError == nil)
        #expect(model.passwordError == nil)
        #expect(model.banner == nil)
    }

    // MARK: - Form messages

    @Test func wrongPassword_showsTheGenericHint() throws {
        // Decision 2: one hint for both cases, so the message never reveals whether the email has an account.
        let (model, _) = model(.make(message: .wrongEmailOrPassword))

        let banner = try #require(model.banner)
        #expect(
            String(localized: banner.text)
                == "Wrong email or password. If you signed up with Google or Apple, use that button."
        )
        #expect(banner.lead == nil)
        #expect(banner.tone == .error)
    }

    @Test func otherSignInMethod_showsTheInfoBannerWithItsLead() throws {
        let (model, _) = model(.make(message: .useOtherSignInMethod))

        let banner = try #require(model.banner)
        #expect(banner.lead.map { String(localized: $0) } == "You signed up with Google or Apple.")
        #expect(String(localized: banner.text) == "Continue with that button to reach the same account.")
        #expect(banner.tone == .info)
    }

    @Test(arguments: [
        (AuthMessage.weakPassword, "Choose a stronger password: at least 8 characters and hard to guess."),
        (AuthMessage.noConnection, "Signing in needs a connection. Check your internet and try again."),
        (AuthMessage.signInUnavailable, "Sign-in isn’t available in this version of the app yet."),
        (AuthMessage.somethingWentWrong, "Something went wrong. Please try again."),
    ])
    func otherMessages_showAsErrors(message: AuthMessage, text: String) throws {
        let (model, _) = model(.make(message: message))

        let banner = try #require(model.banner)
        #expect(String(localized: banner.text) == text)
        #expect(banner.tone == .error)
    }

    // MARK: - Navigation

    @Test func emailInUse_goesToSignInWithTheEmail_once() async {
        let (model, source) = model(.make(navigation: AuthNavigationGoToSignIn(email: "sam@example.test")))
        let observing = Task { await model.observe() }

        #expect(model.takeDestination() == .signIn(email: "sam@example.test"))
        await waitUntil { model.destination == nil }

        #expect(model.takeDestination() == nil) // handled: it doesn't run twice
        #expect(source.calls == ["navigationHandled"])
        observing.cancel()
    }

    @Test func done_closesTheScreen() {
        let (model, _) = model(.make(navigation: AuthNavigationDone.shared))

        #expect(model.destination == .done)
    }

    // MARK: - Taps reach the store

    @Test func providerButtons_linkOnSaveProgress_andSignInOnSignIn() {
        let (model, source) = model()

        model.continueWith(.google)
        model.continueWith(.apple)
        model.signInWith(.apple)
        model.createAccount()
        model.signInWithEmail()
        model.confirmSwitch()
        model.cancelSwitch()

        #expect(source.calls == [
            "continueWith:Google", "continueWith:Apple", "signInWith:Apple", "createAccount", "signInWithEmail",
            "confirmSwitch", "cancelSwitch",
        ])
    }

    @Test func switchPrompt_namesTheProvider() {
        let (model, _) = model(.make(switchAccountPrompt: .google))

        #expect(model.switchAccountPrompt == .google)
    }

    @Test func prefillEmail_fillsOnlyAnEmptyEmail() {
        let (empty, emptySource) = model()
        empty.prefillEmail("sam@example.test")
        empty.prefillEmail("")
        #expect(emptySource.calls == ["email:sam@example.test"])

        let (typed, typedSource) = model(.make(email: "typed@example.test"))
        typed.prefillEmail("sam@example.test")
        #expect(typedSource.calls.isEmpty)
    }

    @Test func goingAway_closesTheStore() {
        let source = FakeAuthSource()
        var model: AuthModel? = AuthModel(store: source)
        #expect(model != nil)

        model = nil

        #expect(source.calls == ["close"])
    }
}
