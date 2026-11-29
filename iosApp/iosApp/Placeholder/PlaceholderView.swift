// Stand-in for the tabs that arrive in later milestones (Workouts, Companion, Profile).
import SwiftUI

struct PlaceholderView: View {
    let tab: AppTab

    var body: some View {
        ContentUnavailableView {
            tab.label
        } description: {
            Text("Coming soon")
        }
        .foregroundStyle(Color.yb.textSecondary)
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .background(Color.yb.background)
    }
}

#Preview("Workouts") {
    PlaceholderView(tab: .workouts)
}
