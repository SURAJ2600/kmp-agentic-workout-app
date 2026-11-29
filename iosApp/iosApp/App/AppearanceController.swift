// Profile › Appearance (System / Dark / Light) applied to the whole app. The choice lives in the shared
// AppearanceStore (install-level, kept on sign-out); this controller follows it and sets every window's
// `overrideUserInterfaceStyle`. Not `.preferredColorScheme(nil)`: SwiftUI doesn't go back from Dark to System with it
// until the app is relaunched, while `.unspecified` on the window follows the system again at once.
// Android twin: MainActivity / YeahBuddyTheme reading AppearanceStore.
import Observation
import Shared
import UIKit

/// What AppearanceController needs from the store. The Kotlin AppearanceStore conforms below; tests use a fake.
@MainActor
protocol AppearanceSource: AnyObject {
    var currentAppearance: Appearance { get }
    func observeAppearance(_ onChange: (Appearance) -> Void) async
    func setAppearance(appearance: Appearance)
}

extension AppearanceStore: AppearanceSource {
    var currentAppearance: Appearance {
        appearance.value
    }

    func observeAppearance(_ onChange: (Appearance) -> Void) async {
        for await value in appearance {
            onChange(value)
        }
    }
}

@MainActor
@Observable
final class AppearanceController {
    private(set) var appearance: Appearance
    @ObservationIgnored private let source: any AppearanceSource
    /// Sets the style on the app's windows; tests pass a recorder.
    @ObservationIgnored private let applyStyle: @MainActor (UIUserInterfaceStyle) -> Void

    init(
        source: any AppearanceSource,
        applyStyle: @escaping @MainActor (UIUserInterfaceStyle) -> Void = AppearanceController.applyToAllWindows
    ) {
        self.source = source
        self.applyStyle = applyStyle
        appearance = source.currentAppearance
    }

    /// Runs for as long as the root is on screen (`.task`): applies the current choice, then every change.
    func observe() async {
        applyStyle(Self.style(for: appearance))
        await source.observeAppearance { value in
            appearance = value
            applyStyle(Self.style(for: value))
        }
    }

    func select(_ appearance: Appearance) {
        source.setAppearance(appearance: appearance)
    }

    static func style(for appearance: Appearance) -> UIUserInterfaceStyle {
        switch appearance {
        case .system: .unspecified
        case .dark: .dark
        case .light: .light
        }
    }

    static func applyToAllWindows(_ style: UIUserInterfaceStyle) {
        for scene in UIApplication.shared.connectedScenes {
            guard let windowScene = scene as? UIWindowScene else { continue }
            for window in windowScene.windows {
                window.overrideUserInterfaceStyle = style
            }
        }
    }
}
