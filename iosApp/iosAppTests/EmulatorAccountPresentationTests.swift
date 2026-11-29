// The dev "Emulator account" sheet must actually appear when the fake Google/Apple source asks for an account;
// before step 12 the prompt was dropped and "Continue with Google/Apple" waited forever.
import Shared
import SwiftUI
import Testing
import UIKit
@testable import YeahBuddy

@MainActor
struct EmulatorAccountPresentationTests {
    /// Kotlin result objects aren't Sendable; tests run on the main actor only.
    private final class Results: @unchecked Sendable {
        var values: [IdpResult] = []
    }

    @Test func activeLayer_showsThePendingRequest() {
        let prompt = EmulatorAccountPrompt()
        let binding = EmulatorAccountPresentation.binding(prompt, isActive: true)
        #expect(binding.wrappedValue == nil)

        prompt.ask(.google) { _ in }

        #expect(binding.wrappedValue?.provider == .google)
    }

    @Test func inactiveLayer_orNoPrompt_neverPresents() {
        let prompt = EmulatorAccountPrompt()
        prompt.ask(.apple) { _ in }

        #expect(EmulatorAccountPresentation.binding(prompt, isActive: false).wrappedValue == nil)
        #expect(EmulatorAccountPresentation.binding(nil, isActive: true).wrappedValue == nil)
    }

    @Test func swipingTheSheetAway_cancelsTheRequest() {
        let prompt = EmulatorAccountPrompt()
        let results = Results()
        prompt.ask(.google) { results.values.append($0) }

        EmulatorAccountPresentation.binding(prompt, isActive: true).wrappedValue = nil

        #expect(results.values.count == 1)
        #expect(results.values.first is IdpResultCancelled)
        #expect(prompt.request == nil)
    }

    /// The whole root, rendered in a window: the fake IdP asks, and RootView presents the sheet.
    @Test func rootView_presentsTheEmulatorSheet_whenTheFakeIdpAsks() async {
        let prompt = EmulatorAccountPrompt()
        let root = RootModel(
            session: FakeSessionSource(FakeSessionSource.guest),
            showUid: true,
            makeAuthModel: { AuthModel(store: FakeAuthSource()) },
            makeConsentModel: { ConsentModel(store: FakeConsentSource()) }
        )
        let view = RootView(model: root, today: TodayModel(store: FakeTodaySource()), emulatorPrompt: prompt)
        let host = UIHostingController(rootView: view)
        let window = UIWindow(frame: CGRect(x: 0, y: 0, width: 393, height: 852))
        window.rootViewController = host
        window.makeKeyAndVisible()
        defer { window.isHidden = true }
        await waitUntil { host.view.window != nil }
        #expect(host.presentedViewController == nil)

        prompt.ask(.google) { _ in }
        await waitUntil { host.presentedViewController != nil }

        #expect(host.presentedViewController != nil)
        prompt.cancel()
    }
}
