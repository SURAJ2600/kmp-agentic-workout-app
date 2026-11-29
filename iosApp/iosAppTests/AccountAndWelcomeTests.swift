// Profile › Account texts (incl. the guest sign-out warning), the welcome pages and the save-progress sheet height.
import Shared
import SwiftUI
import Testing
@testable import YeahBuddy

@MainActor
struct AccountSectionTests {
    private let guest = Account(uid: nil, isGuest: true, email: nil, provider: AuthProvider.shared.ANONYMOUS)
    private let google = Account(
        uid: "u1",
        isGuest: false,
        email: "sam@example.test",
        provider: AuthProvider.shared.GOOGLE
    )

    @Test func guestSignOut_warnsThatThePhonesWorkoutsWillBeLost() {
        #expect(
            String(localized: AccountDisplay(account: guest).signOutMessage)
                == """
                You’re a guest, so the workouts on this phone will be lost when you sign out. \
                Save your progress first to keep them.
                """
        )
    }

    @Test func accountSignOut_saysTheHistoryStaysSafe() {
        #expect(
            String(localized: AccountDisplay(account: google).signOutMessage)
                == "Your account and history stay safe. You can sign in again any time."
        )
    }

    @Test func guest_showsGuest_noAccountYet_andSaveProgress() {
        let display = AccountDisplay(account: guest)

        #expect(display.signedInAs == "Guest")
        #expect(String(localized: display.provider) == "No account yet")
        #expect(display.uid == "Not created yet") // a local guest: the Firebase guest isn't created yet
        #expect(display.showsSaveProgress)
    }

    @Test func account_showsEmailAndProvider_withoutSaveProgress() {
        let display = AccountDisplay(account: google)

        #expect(display.signedInAs == "sam@example.test")
        #expect(display.uid == "u1")
        #expect(!display.showsSaveProgress)
    }

    @Test(arguments: [
        (AuthProvider.shared.GOOGLE, "Google"),
        (AuthProvider.shared.APPLE, "Apple"),
        (AuthProvider.shared.PASSWORD, "Email and password"),
        ("passkey", "Other"), // a newer server value never crashes
    ])
    func provider_hasAReadableName(provider: String, name: String) {
        let account = Account(uid: "u1", isGuest: false, email: "a@b.test", provider: provider)

        #expect(String(localized: AccountDisplay(account: account).provider) == name)
    }
}

@MainActor
struct WelcomePageTests {
    @Test func threePages_inOrder() {
        #expect(WelcomePage.allCases.map { String(localized: $0.title) } == [
            "Log a set in three seconds.", "A coach that remembers you.", "Train around what hurts.",
        ])
    }

    @Test func mainButton_movesOnUntilTheLastPage_labelsMatchTheDesign() {
        #expect(WelcomePage.logging.next == .companion)
        #expect(WelcomePage.companion.next == .injuries)
        #expect(WelcomePage.injuries.next == nil)

        #expect(WelcomePage.allCases.map { String(localized: $0.primaryTitle) } == [
            "Get started", // design s-welcome-1: moves on, like Continue
            "Continue",
            "Get started",
        ])
        #expect(WelcomePage.allCases.map(\.primaryTestId) == ["welcome_next", "welcome_next", "welcome_get_started"])
    }
}

/// The save-progress sheet fits its content, like the design and Android.
@MainActor
struct SaveProgressSheetTests {
    @Test func measured_fitsTheContentPlusTheHomeIndicator() {
        #expect(SaveProgressSheet.detents(contentHeight: 480, bottomInset: 34, largeText: false) == [.height(514)])
    }

    @Test func notMeasuredYet_opensFullHeight() {
        #expect(SaveProgressSheet.detents(contentHeight: nil, bottomInset: 34, largeText: false) == [.large])
    }

    @Test func accessibilityTextSize_opensFullHeight() {
        #expect(SaveProgressSheet.detents(contentHeight: 480, bottomInset: 34, largeText: true) == [.large])
    }
}
