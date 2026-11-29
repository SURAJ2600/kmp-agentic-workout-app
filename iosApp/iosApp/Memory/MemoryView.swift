// Profile › Memory (s-memory, M11): what the coach remembers, in six groups (Injuries, Goals, Equipment, Preferences,
// Diet, Other), each row with its source ("From chat, 16 Nov"), an optional "Until Fri" and 48pt Edit and Delete
// outline buttons in the muted colour whose VoiceOver labels name the fact ("Edit Left knee injured"); the count ("8
// items") sits in the navigation bar and group headings line up with the card edge, as in the design. "Delete all
// memory" sits at the end and asks first. Instead of the list a gate can show (no consent, offline, an older server, a
// failure) with its button. Every text and show/hide rule comes from MemoryUiState (M11 B6); this file only draws.
// Android twin: ui/memory/MemoryScreen.kt.
import Shared
import SwiftUI

/// Makes the viewer's model when it opens (a new Store each time, so the list is read afresh) and keeps it while open.
struct MemoryView: View {
    let makeModel: @MainActor () -> MemoryModel
    /// Changes when the list must be read again (back from s-consent with "I agree").
    let reloads: Int
    let onOpenConsent: @MainActor () -> Void
    @State private var model: MemoryModel?

    var body: some View {
        Group {
            if let model {
                MemoryScreen(model: model)
            } else {
                Color.yb.background.ignoresSafeArea()
            }
        }
        .onAppear {
            if model == nil {
                let made = makeModel()
                made.onOpenConsent = onOpenConsent
                model = made
            }
        }
        .onChange(of: reloads) { _, _ in model?.refresh() }
    }
}

private struct MemoryScreen: View {
    @Bindable var model: MemoryModel

    var body: some View {
        MemoryContent(
            state: model.state,
            actions: MemoryActions(
                retry: { model.refresh() },
                reviewConsent: { model.reviewConsent() },
                edit: { model.edit($0) },
                delete: { model.delete($0) },
                clearAll: { model.clearAll() }
            )
        )
        .overlay(alignment: .top) { TimedNotice(text: model.notice, count: model.noticeCount) { model.noticeShown() } }
        .sheet(isPresented: Binding(get: { model.state.editing != nil }, set: { shown in
            if !shown, model.state.editing != nil {
                model.cancelEdit()
            }
        })) {
            if let edit = model.state.editing {
                MemoryEditSheet(
                    edit: edit,
                    busy: model.state.busy,
                    actions: MemoryEditActions(
                        text: { model.setEditText($0) },
                        category: { model.setEditCategory($0) },
                        save: { model.saveEdit() },
                        delete: { model.delete($0) },
                        cancel: { model.cancelEdit() }
                    )
                )
            }
        }
        .alert(
            Text(verbatim: MemoryText.shared.CLEAR_ALL_TITLE),
            isPresented: Binding(get: { model.state.confirmClearAll }, set: { shown in
                if !shown, model.state.confirmClearAll {
                    model.cancelClearAll()
                }
            })
        ) {
            Button(role: .destructive) { model.confirmClearAll() } label: {
                Text(verbatim: MemoryText.shared.CLEAR_ALL_CONFIRM)
            }
            .accessibilityIdentifier(TestIds.shared.MEMORY_CLEAR_CONFIRM)
            Button(role: .cancel) { model.cancelClearAll() } label: { Text(verbatim: MemoryText.shared.CANCEL) }
                .accessibilityIdentifier(TestIds.shared.MEMORY_CLEAR_CANCEL)
        } message: {
            Text(verbatim: MemoryText.shared.CLEAR_ALL_BODY)
        }
        .task { await model.observeState() }
        .task { await model.observeEvents() }
    }
}

/// The viewer's taps (closures, not method references: Swift 6.2.1 crashes on those).
struct MemoryActions {
    var retry: () -> Void = {}
    var reviewConsent: () -> Void = {}
    var edit: (String) -> Void = { _ in }
    var delete: (String) -> Void = { _ in }
    var clearAll: () -> Void = {}
}

struct MemoryContent: View {
    let state: MemoryUiState
    let actions: MemoryActions

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: Tokens.Space.xl) {
                if state.loading {
                    ProgressView().frame(maxWidth: .infinity)
                } else if let gateText = state.gateText {
                    MemoryGateView(state: state, text: gateText, actions: actions)
                } else {
                    list
                }
                if !state.loading, state.showClearAll {
                    Button(action: actions.clearAll) {
                        YBButtonLabel(title: .shared(MemoryText.shared.CLEAR_ALL), systemImage: "trash")
                    }
                    .buttonStyle(YBButtonStyle(kind: .danger))
                    .accessibilityIdentifier(TestIds.shared.MEMORY_CLEAR_ALL)
                }
            }
            .padding(.horizontal, Tokens.Space.xl)
            .padding(.vertical, Tokens.Space.lg)
            .frame(maxWidth: Tokens.Layout.MaxWidth.form, alignment: .leading)
            .frame(maxWidth: .infinity)
        }
        .background(Color.yb.background)
        .navigationTitle(Text(verbatim: MemoryText.shared.TITLE))
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
            // s-memory: "8 items" sits in the bar, not on the intro line.
            if !state.loading, state.gateText == nil, let countText = state.countText {
                ToolbarItem(placement: .topBarTrailing) {
                    Text(verbatim: countText)
                        .ybTextStyle(.bodyM)
                        .monospacedDigit()
                        .foregroundStyle(Color.yb.textSecondary)
                }
            }
        }
        .accessibilityIdentifier(TestIds.shared.MEMORY_SCREEN)
    }

    @ViewBuilder private var list: some View {
        intro
        if let empty = state.emptyText {
            Text(verbatim: empty)
                .ybTextStyle(.bodyL)
                .foregroundStyle(Color.yb.text)
                .accessibilityIdentifier(TestIds.shared.MEMORY_EMPTY)
        }
        ForEach(state.groups, id: \.category) { group in
            MemoryGroupView(group: group, actions: actions)
        }
    }

    private var intro: some View {
        Text(verbatim: state.intro)
            .ybTextStyle(.bodyM)
            .foregroundStyle(Color.yb.textSecondary)
            .fixedSize(horizontal: false, vertical: true)
            .accessibilityIdentifier(TestIds.shared.MEMORY_INTRO)
    }
}

/// The consent, offline, unavailable or error message with its button ("Review consent" / "Retry").
private struct MemoryGateView: View {
    let state: MemoryUiState
    let text: String
    let actions: MemoryActions

    private var consent: Bool {
        state.gate == .needsConsent
    }

    private var textId: String? {
        switch state.gate {
        case .needsConsent: TestIds.shared.MEMORY_CONSENT_GATE
        case .offline: TestIds.shared.MEMORY_OFFLINE
        default: nil
        }
    }

    var body: some View {
        VStack(alignment: .leading, spacing: Tokens.Space.md) {
            Text(verbatim: text)
                .ybTextStyle(.bodyL)
                .foregroundStyle(Color.yb.text)
                .fixedSize(horizontal: false, vertical: true)
                .accessibilityIdentifier(textId ?? "")
            if let label = state.gateActionText {
                Button(action: consent ? actions.reviewConsent : actions.retry) {
                    YBButtonLabel(title: .shared(label))
                }
                .buttonStyle(YBButtonStyle(kind: .tonal))
                .accessibilityIdentifier(
                    consent ? TestIds.shared.MEMORY_CONSENT_REVIEW : TestIds.shared.MEMORY_RETRY
                )
            }
        }
    }
}

private struct MemoryGroupView: View {
    let group: MemoryGroupUi
    let actions: MemoryActions

    var body: some View {
        // s-memory: the heading lines up with the card's edge (ProfileGroup's sits over the row text).
        VStack(alignment: .leading, spacing: Tokens.Space.xs + Tokens.Space.xxs) {
            Text(verbatim: group.title)
                .ybTextStyle(.labelM)
                .foregroundStyle(Color.yb.textSecondary)
                .accessibilityAddTraits(.isHeader)
            ProfileGroup {
                ForEach(Array(group.items.enumerated()), id: \.element.id) { index, item in
                    if index > 0 {
                        ProfileDivider()
                    }
                    MemoryRow(item: item, onEdit: { actions.edit(item.id) }, onDelete: { actions.delete(item.id) })
                }
            }
        }
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier(TestIds.shared.memoryGroup(category: group.category))
    }
}

/// The fact, its source and end; Edit and Delete are 48pt icon buttons labelled with the fact.
private struct MemoryRow: View {
    let item: MemoryItemUi
    let onEdit: () -> Void
    let onDelete: () -> Void

    var body: some View {
        HStack(spacing: 0) {
            VStack(alignment: .leading, spacing: Tokens.Space.xxs) {
                Text(verbatim: item.text)
                    .ybTextStyle(.bodyL)
                    .foregroundStyle(Color.yb.text)
                caption(item.sourceText)
                if let until = item.untilText {
                    caption(until)
                }
            }
            .frame(maxWidth: .infinity, alignment: .leading)
            .padding(.vertical, Tokens.Space.sm)
            .accessibilityElement(children: .combine)
            RowIconButton(
                systemImage: "pencil",
                label: item.editLabel,
                testId: TestIds.shared.MEMORY_ITEM_EDIT,
                action: onEdit
            )
            RowIconButton(
                systemImage: "trash",
                label: item.deleteLabel,
                testId: TestIds.shared.MEMORY_ITEM_DELETE,
                action: onDelete
            )
        }
        .padding(.leading, Tokens.Space.lg)
        .padding(.trailing, Tokens.Space.xs)
        .frame(minHeight: Tokens.Size.touchMin)
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier(TestIds.shared.MEMORY_ITEM)
    }

    private func caption(_ text: String) -> some View {
        Text(verbatim: text)
            .ybTextStyle(.caption)
            .foregroundStyle(Color.yb.textTertiary)
    }
}

private struct RowIconButton: View {
    let systemImage: String
    let label: String
    let testId: String
    let action: () -> Void

    var body: some View {
        Button(action: action) {
            Image(systemName: systemImage)
                .foregroundStyle(Color.yb.textSecondary)
                .frame(width: Tokens.Size.touchMin, height: Tokens.Size.touchMin)
                .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityLabel(Text(verbatim: label))
        .accessibilityIdentifier(testId)
    }
}

#if DEBUG
    enum MemoryPreviewData {
        static func item(_ id: String, _ text: String, source: String, until: String? = nil) -> MemoryItemUi {
            MemoryItemUi(
                id: id, text: text, sourceText: source, untilText: until,
                editLabel: MemoryText.shared.editA11y(text: text), deleteLabel: MemoryText.shared.deleteA11y(text: text)
            )
        }

        static func state(
            gate: MemoryGate = .ready,
            groups: [MemoryGroupUi] = list,
            editing: MemoryEditUi? = nil,
            confirmClearAll: Bool = false
        ) -> MemoryUiState {
            let ready = gate == .ready
            return MemoryUiState(
                loading: false,
                gate: gate,
                intro: MemoryText.shared.intro(name: "Rex"),
                countText: ready && !groups.isEmpty ? MemoryText.shared.itemCount(n: 3) : nil,
                groups: ready ? groups : [],
                emptyText: ready && groups.isEmpty ? MemoryText.shared.EMPTY : nil,
                showClearAll: !groups.isEmpty || gate == .needsConsent,
                editing: editing,
                confirmClearAll: confirmClearAll,
                busy: false
            )
        }

        static var list: [MemoryGroupUi] {
            [
                MemoryGroupUi(category: MemoryCategory_.shared.INJURY, title: "Injuries", items: [
                    item("m1", "Left knee — no deep knee bends", source: MemoryText.shared.fromChat(date: "16 Nov")),
                ]),
                MemoryGroupUi(category: MemoryCategory_.shared.EQUIPMENT, title: "Equipment", items: [
                    item(
                        "m2",
                        "Riverside Gym: cables, dumbbells 30 kg",
                        source: MemoryText.shared.fromPhoto(date: "8 Nov")
                    ),
                ]),
                MemoryGroupUi(category: MemoryCategory_.shared.OTHER, title: "Other", items: [
                    item(
                        "m3", "Sore back today",
                        source: MemoryText.shared.fromChat(date: "24 Nov"), until: MemoryText.shared.until(day: "Fri")
                    ),
                ]),
            ]
        }
    }

    #Preview("Memory · dark") {
        NavigationStack { MemoryContent(state: MemoryPreviewData.state(), actions: MemoryActions()) }
            .preferredColorScheme(.dark)
    }

    #Preview("Memory · light · large type") {
        NavigationStack { MemoryContent(state: MemoryPreviewData.state(), actions: MemoryActions()) }
            .preferredColorScheme(.light)
            .environment(\.dynamicTypeSize, .accessibility3)
    }

    #Preview("Consent gate · dark") {
        NavigationStack { MemoryContent(state: MemoryPreviewData.state(gate: .needsConsent), actions: MemoryActions()) }
            .preferredColorScheme(.dark)
    }

    #Preview("Empty · light") {
        NavigationStack { MemoryContent(state: MemoryPreviewData.state(groups: []), actions: MemoryActions()) }
            .preferredColorScheme(.light)
    }
#endif
