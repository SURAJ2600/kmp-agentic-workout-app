// The Today tab (s-today, s-light-today): the date, "Today", the last 7 days strip and its stats line, the Today card
// with the orange Start, muscle balance, the newest 3 workouts (or s-states' "No workouts yet") and, in dev builds
// only, the M01 server card at the bottom. Every number is the shared TodayStore's (derived from the workouts on the
// phone). TodayView owns observation; TodayContent is a plain view of the state, so previews need no Kotlin Store.
// Android twin: ui/today/TodayScreen.kt.
import Shared
import SwiftUI

/// Where Today's taps lead. The tab supplies them (history, muscle map, Workouts › Programs).
struct TodayActions {
    var onOpenWorkout: (String) -> Void = { _ in }
    var onSeeAll: () -> Void = {}
    var onOpenMuscleMap: () -> Void = {}
    var onBrowsePrograms: () -> Void = {}
}

struct TodayView: View {
    let model: TodayModel
    var actions = TodayActions()
    @Environment(\.scenePhase) private var scenePhase

    var body: some View {
        TodayContent(
            state: model.state,
            server: model.showsServerCard ? model.server : nil,
            onStart: { model.startSuggested() },
            onRefresh: { model.refresh() },
            actions: actions
        )
        .task { await model.observe() }
        .onChange(of: scenePhase) { _, phase in
            if phase == .active {
                model.onResume() // the phone may have slept past midnight: roll the 7-day window
            }
        }
    }
}

/// Which blocks Today shows. No finished workout yet (`isEmpty`): only the date, title, Today card (so a new user can
/// start) and s-states' "No workouts yet" in place of History — no strip, stats or muscle balance.
struct TodaySections: Equatable {
    let showsWeek: Bool
    let showsBalance: Bool
    let showsEmptyHistory: Bool
    let showsRecent: Bool

    init(_ state: TodayState) {
        showsWeek = !state.isEmpty
        showsBalance = !state.isEmpty && !state.balance.isEmpty
        showsEmptyHistory = state.isEmpty
        showsRecent = !state.isEmpty && !state.recent.isEmpty
    }
}

struct TodayContent: View {
    let state: TodayState
    /// Nil: no server card (every build but dev).
    let server: ServerDisplay?
    let onStart: () -> Void
    let onRefresh: () -> Void
    var actions = TodayActions()

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: Tokens.Space.xl2) {
                header
                if sections.showsWeek {
                    VStack(alignment: .leading, spacing: Tokens.Space.sm) {
                        TodaySectionHeader(title: "Last 7 days") { EmptyView() }
                        WeekStripView(days: state.week)
                        if let stats = state.stats {
                            TodayStatsLine(stats: TodayStats(stats))
                        }
                    }
                }
                if let plan = state.suggestion {
                    TodayCard(plan: plan, onStart: onStart)
                }
                if sections.showsBalance {
                    VStack(alignment: .leading, spacing: Tokens.Space.sm) {
                        TodaySectionHeader(title: "Muscle balance") { Text("7 days") }
                        MuscleBalanceView(rows: state.balance, figure: state.figure, onOpen: actions.onOpenMuscleMap)
                    }
                }
                if sections.showsEmptyHistory {
                    VStack(alignment: .leading, spacing: Tokens.Space.sm) {
                        TodaySectionHeader(title: "History") { EmptyView() }
                        EmptyHistoryView(onBrowsePrograms: actions.onBrowsePrograms)
                    }
                } else if sections.showsRecent {
                    TodayHistory(recent: state.recent, onOpen: actions.onOpenWorkout, onSeeAll: actions.onSeeAll)
                }
                if let server {
                    ServerCard(server: server, onRefresh: onRefresh)
                }
            }
            .padding(.horizontal, Tokens.Space.xl)
            .padding(.vertical, Tokens.Space.xl2)
            .frame(maxWidth: Tokens.Layout.MaxWidth.reading, alignment: .leading)
            .frame(maxWidth: .infinity)
        }
        .background(Color.yb.background)
        .accessibilityIdentifier(TestIds.shared.TODAY_SCREEN)
    }

    private var sections: TodaySections {
        TodaySections(state)
    }

    private var header: some View {
        VStack(alignment: .leading, spacing: Tokens.Space.xxs) {
            if let date = state.date {
                Text(verbatim: CalendarDays.date(date).formatted(.dateTime.weekday(.wide).day().month(.wide)))
                    .ybTextStyle(.caption)
                    .foregroundStyle(Color.yb.textSecondary)
            }
            Text("Today")
                .ybTextStyle(.headlineL)
                .foregroundStyle(Color.yb.text)
                .accessibilityAddTraits(.isHeader)
        }
    }
}

private struct ServerCard: View {
    let server: ServerDisplay
    let onRefresh: () -> Void

    var body: some View {
        VStack(alignment: .leading, spacing: Tokens.Space.md) {
            Text("Server")
                .ybTextStyle(.titleM)
                .foregroundStyle(Color.yb.text)
                .accessibilityAddTraits(.isHeader)
            Text(server.statusText)
                .ybTextStyle(.bodyL)
                .foregroundStyle(Color.yb.text)
                .accessibilityIdentifier(TestIds.shared.TODAY_SERVER_STATUS)
            if let version = server.serverVersion {
                DetailRow(label: "Server version", value: version, testId: TestIds.shared.TODAY_SERVER_VERSION)
            }
            if let minIos = server.minIos {
                DetailRow(label: "Minimum iOS version", value: minIos, testId: nil)
            }
            Button(action: onRefresh) {
                Text("Refresh")
                    .ybTextStyle(.labelL)
                    .frame(maxWidth: .infinity, minHeight: Tokens.Size.buttonSecondary)
            }
            .buttonStyle(.bordered)
            .accessibilityIdentifier(TestIds.shared.TODAY_REFRESH)
        }
        .padding(Tokens.Space.lg)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(Color.yb.surface, in: RoundedRectangle(cornerRadius: Tokens.Radius.md))
        .overlay {
            RoundedRectangle(cornerRadius: Tokens.Radius.md)
                .strokeBorder(Color.yb.outline, lineWidth: Tokens.Border.hairline)
        }
    }
}

private struct DetailRow: View {
    let label: LocalizedStringKey
    let value: String
    let testId: String?

    var body: some View {
        // ViewThatFits: side by side when there's room, stacked at large Dynamic Type sizes.
        ViewThatFits(in: .horizontal) {
            HStack(alignment: .firstTextBaseline) { labelText; Spacer(); valueText }
            VStack(alignment: .leading, spacing: Tokens.Space.xxs) { labelText; valueText }
        }
    }

    private var labelText: some View {
        Text(label).ybTextStyle(.bodyM).foregroundStyle(Color.yb.textSecondary)
    }

    private var valueText: some View {
        // Only the value carries the id, so E2E can match it against a version pattern.
        Text(verbatim: value)
            .ybTextStyle(.bodyM)
            .monospacedDigit()
            .foregroundStyle(Color.yb.text)
            .accessibilityIdentifier(testId ?? "")
    }
}

#if DEBUG
    #Preview("Today · dark") {
        TodayContent(
            state: TodayPreviewData.state(),
            server: .online(version: "0.1.0+abc1234", minIos: "17.0"),
            onStart: {},
            onRefresh: {}
        )
        .preferredColorScheme(.dark)
    }

    #Preview("Today · light") {
        TodayContent(state: TodayPreviewData.state(), server: nil, onStart: {}, onRefresh: {})
            .preferredColorScheme(.light)
    }

    #Preview("Today · empty, large type") {
        TodayContent(state: TodayPreviewData.empty(), server: .offline(.noConnection), onStart: {}, onRefresh: {})
            .environment(\.dynamicTypeSize, .accessibility3)
    }
#endif
