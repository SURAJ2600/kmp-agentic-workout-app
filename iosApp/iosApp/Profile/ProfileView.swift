// The Profile tab (s-profile): a grouped list (Account, Units, Body stats, Training days; Privacy & data) whose rows
// open Account (s-account), Training and Privacy & data (s-privacy). Regular width (iPad, iPhone Duo open): a
// NavigationSplitView with the list beside the open detail. Compact: a NavigationStack that pushes it. Rows for
// later milestones (Companion, Subscription, Reports, Import, Notifications, Help) stay hidden until they exist, an
// approved design delta. Body stats open an editor sheet, after s-consent when the health consent isn't current.
// M11: Memory ("8 items") opens the viewer (s-memory) with a new Store each time; when it closes, the row is counted
// again. M10 coach styles: Coach ("🦖 Rex · Friend", once there is a coach) opens "Edit companion" as a sheet, after
// s-consent when the health consent isn't current. Android twin: ui/profile/ProfileScreen.kt + ProfilePane.kt.
import Shared
import SwiftUI

enum ProfileRoute: Hashable {
    case account, training, privacy, memory
}

struct ProfileView: View {
    let account: Account
    let showUid: Bool
    let onSaveProgress: () -> Void
    let onSignOut: () -> Void
    /// Makes the tab's model the first time it opens; nil (previews, tests) shows only the account section.
    var makeModel: (@MainActor () -> ProfileModel)?
    @State private var model: ProfileModel?

    /// True when the view brings its own navigation (split view / stack), so AppShell doesn't add a stack.
    var ownsNavigation: Bool {
        makeModel != nil
    }

    var body: some View {
        if let makeModel {
            Group {
                if let model {
                    ProfileTab(
                        model: model,
                        account: account,
                        showUid: showUid,
                        onSaveProgress: onSaveProgress,
                        onSignOut: onSignOut
                    )
                } else {
                    Color.yb.background.ignoresSafeArea()
                }
            }
            .onAppear {
                if model == nil {
                    model = makeModel()
                }
            }
        } else {
            AccountOnlyProfile(
                account: account,
                showUid: showUid,
                onSaveProgress: onSaveProgress,
                onSignOut: onSignOut
            )
        }
    }
}

private struct ProfileTab: View {
    @Bindable var model: ProfileModel
    let account: Account
    let showUid: Bool
    let onSaveProgress: () -> Void
    let onSignOut: () -> Void
    @Environment(\.horizontalSizeClass) private var sizeClass
    @State private var route: ProfileRoute?

    var body: some View {
        Group {
            if sizeClass == .regular {
                NavigationSplitView {
                    ProfileHome(model: model, account: account, selected: route, onOpen: { route = $0 })
                        .navigationSplitViewColumnWidth(Tokens.Layout.Pane.list)
                } detail: {
                    if let route {
                        NavigationStack { detail(route) }
                    } else {
                        PickASetting()
                    }
                }
            } else {
                NavigationStack {
                    ProfileHome(model: model, account: account, selected: nil, onOpen: { route = $0 })
                        .navigationDestination(item: $route) { detail($0) }
                }
            }
        }
        // Shown (again): a chat may have made the coach or saved a memory meanwhile.
        .onAppear { model.onShown() }
        .task { await model.observeState() }
        .task { await model.observeEvents() }
        .onChange(of: route) { old, _ in
            if old == .memory {
                model.refreshMemory()
            }
        }
        .sheet(item: $model.sheet) { sheet in
            switch sheet {
            case let .consent(consent):
                HealthConsentView(model: consent, onBack: { model.closeSheet() })
            case .bodyStats:
                BodyStatsEditor(model: model)
            case let .coach(coach):
                NavigationStack {
                    CompanionSetupView(model: coach, onClose: { model.closeSheet() })
                }
            }
        }
    }

    @ViewBuilder
    private func detail(_ route: ProfileRoute) -> some View {
        switch route {
        case .account:
            AccountDetailView(
                model: model,
                account: account,
                showUid: showUid,
                onSaveProgress: onSaveProgress,
                onSignOut: onSignOut
            )
        case .training:
            TrainingDetailView(model: model)
        case .privacy:
            if let makePrivacy = model.makePrivacy {
                PrivacyDetailView(makeModel: makePrivacy, onOpenConsent: { model.turnOnHealthConsent() })
            }
        case .memory:
            if let makeMemory = model.makeMemory {
                MemoryView(
                    makeModel: makeMemory,
                    reloads: model.memoryReloads,
                    onOpenConsent: { model.reviewMemoryConsent() }
                )
            }
        }
    }
}

/// The list itself.
private struct ProfileHome: View {
    let model: ProfileModel
    let account: Account
    /// The open row on a wide window (ringed); nil on compact.
    let selected: ProfileRoute?
    let onOpen: (ProfileRoute) -> Void

    private var state: ProfileUiState {
        model.state
    }

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: Tokens.Space.lg) {
                Text("Profile")
                    .ybTextStyle(.headlineL)
                    .foregroundStyle(Color.yb.text)
                    .accessibilityAddTraits(.isHeader)
                ProfileGroup {
                    ProfileRow(
                        systemImage: "person.crop.circle",
                        title: "Account",
                        value: AccountDisplay(account: account).signedInAs,
                        isSelected: selected == .account,
                        testId: TestIds.shared.PROFILE_ACCOUNT_ROW,
                        action: { onOpen(.account) }
                    )
                    ProfileDivider()
                    ProfileRow(
                        systemImage: "ruler",
                        title: "Units",
                        value: ProfileSummary.units(weight: state.weightUnit, height: state.heightUnit),
                        isSelected: false,
                        testId: "profile_units_row",
                        action: { onOpen(.account) }
                    )
                    ProfileDivider()
                    ProfileRow(
                        systemImage: "scalemass",
                        title: "Body stats",
                        value: ProfileSummary.bodyStats(state),
                        isSelected: false,
                        testId: "profile_body_stats_row",
                        action: { model.openBodyStats() }
                    )
                    ProfileDivider()
                    ProfileRow(
                        systemImage: "calendar",
                        title: "Training days",
                        value: ProfileTexts.trainingDays(
                            daysPerWeek: state.profile.daysPerWeek?.intValue,
                            trainingDays: (state.profile.trainingDays ?? []).map(\.intValue)
                        ),
                        isSelected: selected == .training,
                        testId: TestIds.shared.PROFILE_TRAINING_ROW,
                        action: { onOpen(.training) }
                    )
                }
                if state.coachRow.show {
                    ProfileGroup {
                        ProfileRow(
                            systemImage: "bubble.left.and.bubble.right",
                            title: .shared(CompanionText.shared.PROFILE_COACH_ROW),
                            value: state.coachRow.value,
                            isSelected: false,
                            testId: TestIds.shared.PROFILE_COACH_ROW,
                            action: { model.openCoach() }
                        )
                    }
                }
                if state.memoryRow.show {
                    ProfileGroup {
                        ProfileRow(
                            systemImage: "brain.head.profile",
                            title: .shared(MemoryText.shared.PROFILE_ROW),
                            value: state.memoryRow.value,
                            isSelected: selected == .memory,
                            testId: TestIds.shared.PROFILE_MEMORY_ROW,
                            action: { onOpen(.memory) }
                        )
                    }
                }
                ProfileGroup {
                    ProfileRow(
                        systemImage: "hand.raised",
                        title: "Privacy & data",
                        value: nil,
                        isSelected: selected == .privacy,
                        testId: TestIds.shared.PROFILE_PRIVACY_ROW,
                        action: { onOpen(.privacy) }
                    )
                }
            }
            .padding(.horizontal, Tokens.Space.xl)
            .padding(.vertical, Tokens.Space.xl2)
            .frame(maxWidth: Tokens.Layout.MaxWidth.form, alignment: .leading)
            .frame(maxWidth: .infinity)
        }
        .background(Color.yb.background)
        .toolbar(.hidden, for: .navigationBar)
        .accessibilityIdentifier(TestIds.shared.PROFILE_SCREEN)
    }
}

/// The row values on the Profile list (kept apart from the views so tests can check them).
enum ProfileSummary {
    /// "kg · cm", "lb · ft in".
    static func units(weight: String, height: String) -> String {
        let weightText = weight == Units.shared.LB ? "lb" : "kg"
        let heightText = height == HeightUnits.shared.FT_IN ? String(localized: "ft in") : "cm"
        return "\(weightText) · \(heightText)"
    }

    /// "78 kg · 180 cm"; "Not set"; "Off" without a current health consent (the values are hidden then).
    static func bodyStats(_ state: ProfileUiState) -> String {
        guard state.canEditBodyStats else { return String(localized: "Off") }
        let parts = [
            ProfileTexts.weight(state.profile.weightKg?.doubleValue, units: state.weightUnit),
            ProfileTexts.height(state.profile.heightCm?.doubleValue, unit: state.heightUnit),
        ].compactMap(\.self)
        return parts.isEmpty ? String(localized: "Not set") : parts.joined(separator: " · ")
    }
}

/// The empty detail column on a wide window before a row is picked.
private struct PickASetting: View {
    var body: some View {
        Text("Pick a setting to change it.")
            .ybTextStyle(.bodyL)
            .foregroundStyle(Color.yb.textSecondary)
            .multilineTextAlignment(.center)
            .padding(Tokens.Space.xl)
            .frame(maxWidth: .infinity, maxHeight: .infinity)
            .background(Color.yb.background)
    }
}

/// Previews and tests without a store: the account section only (what the tab showed before M04).
private struct AccountOnlyProfile: View {
    let account: Account
    let showUid: Bool
    let onSaveProgress: () -> Void
    let onSignOut: () -> Void

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: Tokens.Space.xl) {
                Text("Profile")
                    .ybTextStyle(.headlineL)
                    .foregroundStyle(Color.yb.text)
                    .accessibilityAddTraits(.isHeader)
                AccountSection(account: account, showUid: showUid, onSaveProgress: onSaveProgress, onSignOut: onSignOut)
            }
            .padding(.horizontal, Tokens.Space.xl)
            .padding(.vertical, Tokens.Space.xl2)
            .frame(maxWidth: Tokens.Layout.MaxWidth.form, alignment: .leading)
            .frame(maxWidth: .infinity)
        }
        .background(Color.yb.background)
    }
}

#if DEBUG
    extension Account {
        static let previewGuest = Account(
            uid: "u1Gu3st",
            isGuest: true,
            email: nil,
            provider: AuthProvider.shared.ANONYMOUS
        )
        static let previewGoogle = Account(
            uid: "u1Gu3st", isGuest: false, email: "sam.lee@mail.com", provider: AuthProvider.shared.GOOGLE
        )
    }

    #Preview("Profile · dark") {
        ProfileView(
            account: .previewGoogle, showUid: false, onSaveProgress: {}, onSignOut: {},
            makeModel: { .preview() }
        )
        .preferredColorScheme(.dark)
    }

    #Preview("Profile · light · large type") {
        ProfileView(
            account: .previewGuest, showUid: true, onSaveProgress: {}, onSignOut: {},
            makeModel: { .preview(consent: .notAsked) }
        )
        .preferredColorScheme(.light)
        .environment(\.dynamicTypeSize, .accessibility3)
    }

    #Preview("Account only · dark") {
        ProfileView(account: .previewGuest, showUid: true, onSaveProgress: {}, onSignOut: {})
            .preferredColorScheme(.dark)
    }
#endif
