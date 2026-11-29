// Profile › Account (s-account): who is signed in, Units (weight kg / lb, height cm / ft in), Appearance (System,
// Dark, Light; System by default), Body stats ("Used only for calorie estimates."), then "Save your progress" for
// guests and Sign out. Body-stat rows open the editor, after s-consent when the health consent isn't current; without
// one their values show as "Off". The design's "Change email" / "Reset password" rows wait for a later milestone.
// Android twin: ui/profile/AccountDetail.kt.
import Shared
import SwiftUI

struct AccountDetailView: View {
    let model: ProfileModel
    let account: Account
    let showUid: Bool
    let onSaveProgress: () -> Void
    let onSignOut: () -> Void
    /// Nil only in previews and tests without the app's controller: the Appearance group is then hidden.
    @Environment(AppearanceController.self) private var appearance: AppearanceController?

    private var state: ProfileUiState {
        model.state
    }

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: Tokens.Space.xl) {
                AccountSection(
                    account: account,
                    showUid: showUid,
                    onSaveProgress: onSaveProgress,
                    onSignOut: onSignOut,
                    showsActions: false
                )
                ProfileGroup(header: "Units") {
                    ProfileSegmentRow(
                        title: "Weight",
                        segments: ProfileTexts.weightUnits,
                        selection: state.weightUnit,
                        testId: TestIds.shared.ACCOUNT_UNITS,
                        onSelect: { model.setWeightUnit($0) }
                    )
                    ProfileDivider()
                    ProfileSegmentRow(
                        title: "Height",
                        segments: ProfileTexts.heightUnits,
                        selection: state.heightUnit,
                        testId: "account_height_units",
                        onSelect: { model.setHeightUnit($0) }
                    )
                }
                if let appearance {
                    ProfileGroup(header: "Appearance") {
                        ProfileSegmentRow(
                            title: "Theme",
                            segments: Self.appearances,
                            selection: appearance.appearance,
                            testId: TestIds.shared.ACCOUNT_APPEARANCE,
                            onSelect: { appearance.select($0) }
                        )
                    }
                }
                bodyStats
                AccountActions(account: account, onSaveProgress: onSaveProgress, onSignOut: onSignOut)
            }
            .padding(.horizontal, Tokens.Space.xl)
            .padding(.vertical, Tokens.Space.lg)
            .frame(maxWidth: Tokens.Layout.MaxWidth.form, alignment: .leading)
            .frame(maxWidth: .infinity)
        }
        .background(Color.yb.background)
        .navigationTitle(Text("Account"))
        .navigationBarTitleDisplayMode(.inline)
    }

    private var bodyStats: some View {
        let shown = state.canEditBodyStats
        let off = String(localized: "Off")
        return ProfileGroup(header: "Body stats", footer: "Used only for calorie estimates.") {
            ProfileRow(
                title: "Weight",
                value: shown
                    ? ProfileTexts.weight(state.profile.weightKg?.doubleValue, units: state.weightUnit) ?? "–"
                    : off,
                testId: TestIds.shared.ACCOUNT_BODY_STATS,
                action: { model.openBodyStats() }
            )
            ProfileDivider()
            ProfileRow(
                title: "Height",
                value: shown
                    ? ProfileTexts.height(state.profile.heightCm?.doubleValue, unit: state.heightUnit) ?? "–"
                    : off,
                testId: "account_body_stats_height",
                action: { model.openBodyStats() }
            )
            ProfileDivider()
            ProfileRow(
                title: "Age",
                value: shown ? state.age.map { "\($0.intValue)" } ?? "–" : off,
                testId: "account_body_stats_age",
                action: { model.openBodyStats() }
            )
            ProfileDivider()
            ProfileRow(
                title: "Sex",
                value: shown ? ProfileTexts.sex(state.profile.sex) ?? "–" : off,
                testId: "account_body_stats_sex",
                action: { model.openBodyStats() }
            )
        }
    }

    static let appearances: [YBSegment<Appearance>] = [
        YBSegment(value: .system, title: "System"),
        YBSegment(value: .dark, title: "Dark"),
        YBSegment(value: .light, title: "Light"),
    ]
}
