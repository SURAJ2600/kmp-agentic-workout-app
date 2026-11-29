import Shared
import SwiftUI
import Testing
import UIKit
@testable import YeahBuddy

@MainActor
struct AppShellTests {
    @Test func tabs_areTodayWorkoutsCompanionProfile_inOrder() {
        #expect(AppTab.allCases == [.today, .workouts, .companion, .profile])
    }

    @Test func tabs_useTheSharedE2eIds() {
        #expect(AppTab.allCases.map(\.testId) == ["tab_today", "tab_workouts", "tab_companion", "tab_profile"])
    }

    @Test func tabs_haveDistinctTitlesAndIcons() {
        let titles = Set(AppTab.allCases.map { String(localized: $0.title) })
        let icons = Set(AppTab.allCases.map(\.systemImage))

        #expect(titles == ["Today", "Workouts", "Companion", "Profile"])
        #expect(icons.count == AppTab.allCases.count)
    }

    @Test func savedSelection_restoresFromItsRawValue() {
        // @SceneStorage saves the raw value; renaming a case would silently reset users to Today.
        #expect(AppTab(rawValue: "profile") == .profile)
        #expect(AppTab.allCases.map(\.rawValue) == ["today", "workouts", "companion", "profile"])
    }

    /// Both shells are built for real (the simulator runs iOS 18+, so the iOS 17 path is exercised here too).
    @Test func iOS17TabBarShell_showsFourTabsInOrder() {
        let shell = TabBarShell(selection: .constant(.today), today: Self.model())

        #expect(Self.renderedTabTitles(shell) == ["Today", "Workouts", "Companion", "Profile"])
    }

    @Test func iOS18SidebarAdaptableShell_showsFourTabsInOrder() {
        guard #available(iOS 18, *) else { return }
        let shell = SidebarAdaptableShell(selection: .constant(.profile), today: Self.model())

        #expect(Self.renderedTabTitles(shell) == ["Today", "Workouts", "Companion", "Profile"])
    }

    /// Lays the view out in a real window (so SwiftUI builds its UITabBarController) and returns the tab titles.
    private static func renderedTabTitles(_ view: some View) -> [String] {
        let host = UIHostingController(rootView: view)
        let window = UIWindow(frame: CGRect(x: 0, y: 0, width: 393, height: 852))
        window.rootViewController = host
        window.makeKeyAndVisible()
        host.view.layoutIfNeeded()
        defer { window.isHidden = true }
        let tabBar = tabBarController(in: host)?.tabBar
        return tabBar?.items?.compactMap(\.title) ?? []
    }

    private static func tabBarController(in controller: UIViewController) -> UITabBarController? {
        if let tabs = controller as? UITabBarController {
            return tabs
        }
        return controller.children.lazy.compactMap { tabBarController(in: $0) }.first
    }

    private static func model() -> TodayModel {
        TodayModel(store: FakeTodaySource(ServerStatusOnline(
            serverVersion: "1.0.0",
            minAndroid: "1.0",
            minIos: "17.0"
        )))
    }
}
