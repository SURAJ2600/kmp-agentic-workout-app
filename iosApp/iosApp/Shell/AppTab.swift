// The four top-level tabs, in order. The raw value is what @SceneStorage saves, so the selected tab
// survives the app being killed in the background (like rememberSaveable on Android). Don't rename them.
import Shared
import SwiftUI

enum AppTab: String, CaseIterable, Identifiable {
    case today, workouts, companion, profile

    var id: Self {
        self
    }

    var title: LocalizedStringResource {
        switch self {
        case .today: "Today"
        case .workouts: "Workouts"
        case .companion: "Companion"
        case .profile: "Profile"
        }
    }

    /// SF Symbols: an intentional difference from the design's Material Symbols.
    var systemImage: String {
        switch self {
        case .today: "calendar"
        case .workouts: "dumbbell"
        case .companion: "bubble.left.and.bubble.right"
        case .profile: "person"
        }
    }

    /// E2E id. iOS tab-bar buttons ignore it, so Maestro taps tab labels on iOS; the id is on the tab's content.
    var testId: String {
        switch self {
        case .today: TestIds.shared.TAB_TODAY
        case .workouts: TestIds.shared.TAB_WORKOUTS
        case .companion: TestIds.shared.TAB_COMPANION
        case .profile: TestIds.shared.TAB_PROFILE
        }
    }

    var label: some View {
        Label { Text(title) } icon: { Image(systemName: systemImage) }
    }
}
