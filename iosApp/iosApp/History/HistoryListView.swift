// History ("See all" from Today): every finished workout, newest first, under month headers ("November 2026"). The
// Store reads 30 rows at a time; reaching the last row asks for 30 more. No workouts at all: s-states' "No workouts
// yet". Android twin: ui/history/HistoryListScreen.kt.
import Shared
import SwiftUI

struct HistoryListView: View {
    let model: HistoryListModel
    let onOpen: (String) -> Void
    let onBrowsePrograms: () -> Void

    var body: some View {
        HistoryListContent(
            state: model.state,
            onOpen: onOpen,
            onLoadMore: { model.loadMore() },
            onBrowsePrograms: onBrowsePrograms
        )
        .task { await model.observe() }
    }
}

struct HistoryListContent: View {
    let state: HistoryState
    let onOpen: (String) -> Void
    let onLoadMore: () -> Void
    let onBrowsePrograms: () -> Void

    var body: some View {
        ScrollView {
            if state.isEmpty {
                EmptyHistoryView(onBrowsePrograms: onBrowsePrograms)
                    .padding(.horizontal, Tokens.Space.xl)
            } else {
                LazyVStack(alignment: .leading, spacing: Tokens.Space.sm) {
                    ForEach(state.months, id: \.self) { month in
                        Text(verbatim: CalendarDays.month(year: month.year, month: month.month))
                            .ybTextStyle(.titleM)
                            .foregroundStyle(Color.yb.text)
                            .accessibilityAddTraits(.isHeader)
                            .padding(.top, Tokens.Space.md)
                        ForEach(month.entries, id: \.workoutId) { entry in
                            HistoryRowView(entry: entry, testId: TestIds.shared.HISTORY_ROW) { onOpen(entry.workoutId) }
                                .onAppear {
                                    if state.canLoadMore, entry.workoutId == lastId {
                                        onLoadMore()
                                    }
                                }
                        }
                    }
                }
                .padding(.horizontal, Tokens.Space.xl)
                .padding(.bottom, Tokens.Space.xl2)
                .frame(maxWidth: Tokens.Layout.MaxWidth.reading, alignment: .leading)
                .frame(maxWidth: .infinity)
            }
        }
        .background(Color.yb.background)
        .navigationTitle("History")
        .accessibilityIdentifier(TestIds.shared.HISTORY_LIST)
    }

    private var lastId: String? {
        state.months.last?.entries.last?.workoutId
    }
}

#if DEBUG
    #Preview("History · dark") {
        NavigationStack {
            HistoryListContent(state: HistoryPreviewData.list(), onOpen: { _ in }, onLoadMore: {}, onBrowsePrograms: {})
        }
        .preferredColorScheme(.dark)
    }

    #Preview("History · empty, light") {
        NavigationStack {
            HistoryListContent(
                state: HistoryState(loading: false, months: [], canLoadMore: false, isEmpty: true),
                onOpen: { _ in },
                onLoadMore: {},
                onBrowsePrograms: {}
            )
        }
        .preferredColorScheme(.light)
    }
#endif
