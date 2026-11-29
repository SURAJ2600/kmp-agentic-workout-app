// ConsentModel: the iOS side of "One last step" (ports Android's ConsentScreenTest cases). The fake store runs the
// real Kotlin `canContinue` rule on the ticks. There is no Back: ConsentView takes no close action at all.
import Foundation
import Shared
import Testing
@testable import YeahBuddy

@MainActor
struct ConsentModelTests {
    private func model(_ state: ConsentUiState = .make()) -> (ConsentModel, FakeConsentSource) {
        let source = FakeConsentSource(state)
        return (ConsentModel(store: source), source)
    }

    @Test func continue_isDisabledUntilBothRequiredTicksAreSet() async {
        let (model, _) = model()
        let observing = Task { await model.observe() }
        #expect(!model.canContinue)
        #expect(!model.state.marketingOptIn) // never pre-ticked

        model.setAgeConfirmed(true)
        await waitUntil { model.state.ageConfirmed }
        #expect(!model.canContinue) // 16+ alone is not enough

        model.setTermsAccepted(true)
        await waitUntil { model.state.termsAccepted }
        #expect(model.canContinue) // marketing is optional

        model.setAgeConfirmed(false)
        await waitUntil { !model.state.ageConfirmed }
        #expect(!model.canContinue) // Terms alone is not enough
        observing.cancel()
    }

    @Test func marketingAlone_doesNotEnableContinue_andIsForwarded() async {
        let (model, source) = model()
        let observing = Task { await model.observe() }

        model.setMarketingOptIn(true)
        await waitUntil { model.state.marketingOptIn }

        #expect(!model.canContinue)
        #expect(source.calls == ["marketing:true"])
        observing.cancel()
    }

    @Test func continue_isDisabledWhileSaving() {
        let (model, _) = model(.make(ageConfirmed: true, termsAccepted: true, busy: true))

        #expect(!model.canContinue)
    }

    @Test func accept_isForwarded() {
        let (model, source) = model(.make(ageConfirmed: true, termsAccepted: true))

        model.accept()

        #expect(source.calls == ["accept"])
    }

    @Test func links_becomeURLs_orNilWithoutConfig() throws {
        #expect(try model().0.links == LegalLinks(
            terms: #require(URL(string: "https://example.test/terms")),
            privacy: #require(URL(string: "https://example.test/privacy"))
        ))
        #expect(model(.make(links: nil)).0.links == nil)
    }

    @Test func legalText_linksTermsAndPrivacy_whenLoaded() throws {
        let links = try #require(model().0.links)
        let text = LegalText.make(LegalText.agreeTerms, links: links)

        #expect(String(text.characters) == "I agree to the Terms and Privacy Policy")
        let found = text.runs.compactMap { run in run.link.map { (String(text[run.range].characters), $0) } }
        #expect(found.map(\.0) == ["Terms", "Privacy Policy"])
        #expect(found.map(\.1) == [links.terms, links.privacy])
        #expect(YBCheckboxRow.hasLinks(text))
    }

    @Test func legalText_hasPlainWords_whenTheConfigIsNotLoaded() {
        let text = LegalText.make(LegalText.agreeTerms, links: nil)

        #expect(String(text.characters) == "I agree to the Terms and Privacy Policy")
        #expect(!YBCheckboxRow.hasLinks(text))
    }

    @Test func goingAway_closesTheStore() {
        let source = FakeConsentSource()
        var model: ConsentModel? = ConsentModel(store: source)
        #expect(model != nil)

        model = nil

        #expect(source.calls == ["close"])
    }

    @Test func signInAgain_message_namesTheEmail_orTellsAGuestToStartOver() {
        func text(_ account: SignedOutAccount) -> String {
            String(localized: SignInAgainView(account: account, onSignIn: {}, onStartOver: {}).message)
        }

        #expect(text(SignedOutAccount(email: "sam@example.test", isGuest: false))
            == "You’ve been signed out of sam@example.test. Please sign in again.")
        #expect(text(SignedOutAccount(email: nil, isGuest: false)) == "You’ve been signed out. Please sign in again.")
        #expect(text(SignedOutAccount(email: nil, isGuest: true)).contains("start over"))
    }
}
