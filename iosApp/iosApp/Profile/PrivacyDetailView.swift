// Profile › Privacy & data (s-privacy, M04 + M17): the four consent switches (text colour when on, never orange; ad
// tracking is a row that opens iOS Settings, where ATT decides), "Your data" (export: spinner while it is built, then
// "Download your data" → the share sheet, which includes Save to Files) and the red Delete account row, which asks
// first ("Delete your account?", Cancel is the default). Turning AI use on opens s-consent; turning it off asks first
// and says exactly what is deleted. Every text and show/hide rule comes from the shared PrivacyUiState (M17 B5); this
// file only draws it. The export is polled only while the screen shows (onAppear / foreground).
// Android twin: ui/profile/PrivacyDetail.kt + DeleteAccountDialog.kt.
import Shared
import SwiftUI
import UIKit

/// Makes the screen's model when it opens (a new Store each time, so the export's state is read afresh).
struct PrivacyDetailView: View {
    let makeModel: @MainActor () -> PrivacyModel
    let onOpenConsent: @MainActor () -> Void
    @State private var model: PrivacyModel?

    var body: some View {
        Group {
            if let model {
                PrivacyScreen(model: model)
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
    }
}

private struct PrivacyScreen: View {
    @Bindable var model: PrivacyModel
    @Environment(\.scenePhase) private var scenePhase

    var body: some View {
        PrivacyContent(
            state: model.state,
            actions: PrivacyActions(
                toggle: { model.toggle($0, on: $1) },
                export: { model.export() },
                delete: { model.delete() }
            )
        )
        .onAppear { model.visible() }
        .onDisappear { model.hidden() }
        .onChange(of: scenePhase) { _, phase in
            switch phase {
            case .active: model.visible()
            case .background: model.hidden()
            default: break
            }
        }
        .sheet(
            item: $model.share,
            onDismiss: { model.shareFinished(completed: false) },
            content: { shared in
                ShareSheet(url: shared.url) { model.shareFinished(completed: $0) }
                    .presentationDetents([.medium, .large])
                    .ignoresSafeArea()
            }
        )
        .alert(
            Text(verbatim: model.state.dialogTitle),
            isPresented: Binding(get: { model.state.confirmDelete }, set: { shown in
                if !shown, model.state.confirmDelete {
                    model.cancelDelete()
                }
            })
        ) {
            Button(role: .destructive) { model.confirmDelete() } label: { Text(verbatim: model.state.dialogConfirm) }
                .disabled(model.state.deleting)
                .accessibilityIdentifier(TestIds.shared.PRIVACY_DELETE_CONFIRM)
            Button(role: .cancel) { model.cancelDelete() } label: { Text(verbatim: model.state.dialogCancel) }
                .accessibilityIdentifier(TestIds.shared.PRIVACY_DELETE_CANCEL)
        } message: {
            Text(verbatim: model.deleteMessage)
        }
        .alert(
            "Turn off AI use of health details?",
            isPresented: Binding(get: { model.state.confirmWithdraw }, set: { shown in
                if !shown, model.state.confirmWithdraw {
                    model.cancelWithdraw()
                }
            })
        ) {
            Button("Turn off and delete", role: .destructive) { model.confirmWithdraw() }
                .accessibilityIdentifier(TestIds.shared.PRIVACY_WITHDRAW_CONFIRM)
            Button("Keep on", role: .cancel) { model.cancelWithdraw() }
        } message: {
            Text(verbatim: MemoryText.shared.WITHDRAW_BODY)
        }
        .task { await model.observeState() }
        .task { await model.observeEvents() }
    }
}

/// The screen's taps (closures, not method references: Swift 6.2.1 crashes on those).
struct PrivacyActions {
    var toggle: (String, Bool) -> Void = { _, _ in }
    var export: () -> Void = {}
    var delete: () -> Void = {}
}

struct PrivacyContent: View {
    let state: PrivacyUiState
    let actions: PrivacyActions

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: Tokens.Space.lg) {
                ProfileGroup(header: .shared(state.consentGroup), footer: .shared(state.consentFooter)) {
                    ForEach(Array(state.toggles.enumerated()), id: \.element.kind) { index, toggle in
                        if index > 0 {
                            ProfileDivider()
                        }
                        PrivacyToggleRow(toggle: toggle, onToggle: actions.toggle)
                    }
                }
                ProfileGroup(header: .shared(state.dataGroup)) {
                    PrivacyExportRowView(row: state.export, onExport: actions.export)
                }
                ProfileGroup {
                    PrivacyDeleteRow(state: state, onDelete: actions.delete)
                }
            }
            .padding(.horizontal, Tokens.Space.xl)
            .padding(.vertical, Tokens.Space.lg)
            .frame(maxWidth: Tokens.Layout.MaxWidth.form, alignment: .leading)
            .frame(maxWidth: .infinity)
        }
        .background(Color.yb.background)
        .navigationTitle(Text("Privacy & data"))
        .navigationBarTitleDisplayMode(.inline)
    }
}

/// A consent switch, or (iOS ad tracking) a row that opens iOS Settings: "Managed in iOS Settings".
private struct PrivacyToggleRow: View {
    let toggle: PrivacyToggle
    let onToggle: (String, Bool) -> Void

    var body: some View {
        if toggle.opensSettings {
            Button { onToggle(toggle.kind, !toggle.checked) } label: {
                HStack(spacing: Tokens.Space.md) {
                    RowTexts(title: toggle.title, subtitle: toggle.subtitle)
                    Spacer(minLength: Tokens.Space.sm)
                    Image(systemName: "arrow.up.forward.app")
                        .foregroundStyle(Color.yb.textTertiary)
                        .accessibilityHidden(true)
                }
                .padding(.horizontal, Tokens.Space.lg)
                .padding(.vertical, Tokens.Space.sm)
                .frame(minHeight: Tokens.Size.touchMin)
                .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .accessibilityElement(children: .combine)
            .accessibilityAddTraits(.isButton)
            .accessibilityIdentifier(toggle.testId)
        } else {
            ProfileSwitchRow(
                title: .shared(toggle.title),
                help: .shared(toggle.subtitle),
                isOn: toggle.checked,
                testId: toggle.testId,
                onChange: { onToggle(toggle.kind, $0) }
            )
        }
    }
}

/// "Export my data · JSON", then "Preparing your file…" (spinner), "Download your data / Ready until 4 Dec", …
private struct PrivacyExportRowView: View {
    let row: PrivacyExportRow
    let onExport: () -> Void

    var body: some View {
        Button(action: onExport) {
            HStack(spacing: Tokens.Space.md) {
                Image(systemName: "arrow.down.circle")
                    .foregroundStyle(Color.yb.textSecondary)
                    .frame(width: Tokens.Size.icon)
                    .accessibilityHidden(true)
                VStack(alignment: .leading, spacing: Tokens.Space.xxs) {
                    Text(verbatim: row.title).ybTextStyle(.bodyL).foregroundStyle(Color.yb.text)
                    if let status = row.status {
                        Text(verbatim: status)
                            .ybTextStyle(.caption)
                            .foregroundStyle(Color.yb.textTertiary)
                            .accessibilityIdentifier(TestIds.shared.PRIVACY_EXPORT_STATUS)
                    }
                }
                Spacer(minLength: Tokens.Space.sm)
                if row.busy {
                    ProgressView()
                } else {
                    if let trailing = row.trailing {
                        Text(verbatim: trailing).ybTextStyle(.bodyM).foregroundStyle(Color.yb.textSecondary)
                    }
                    Image(systemName: "chevron.right")
                        .font(.footnote.weight(.semibold))
                        .foregroundStyle(Color.yb.textTertiary)
                        .accessibilityHidden(true)
                }
            }
            .padding(.horizontal, Tokens.Space.lg)
            .padding(.vertical, Tokens.Space.xs)
            .frame(minHeight: Tokens.Size.touchMin)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .disabled(row.busy)
        .accessibilityElement(children: .combine)
        .accessibilityAddTraits(.isButton)
        .accessibilityIdentifier(TestIds.shared.PRIVACY_EXPORT_ROW)
    }
}

/// Last, red, and says what goes (design s-privacy); disabled while the request is on its way.
private struct PrivacyDeleteRow: View {
    let state: PrivacyUiState
    let onDelete: () -> Void

    var body: some View {
        Button(action: onDelete) {
            HStack(spacing: Tokens.Space.md) {
                Image(systemName: "person.crop.circle.badge.minus")
                    .foregroundStyle(Color.yb.error)
                    .frame(width: Tokens.Size.icon)
                    .accessibilityHidden(true)
                VStack(alignment: .leading, spacing: Tokens.Space.xxs) {
                    Text(verbatim: state.deleteTitle).ybTextStyle(.labelL).foregroundStyle(Color.yb.error)
                    Text(verbatim: state.deleteSubtitle).ybTextStyle(.caption).foregroundStyle(Color.yb.textTertiary)
                    if let status = state.deleteStatus {
                        Text(verbatim: status).ybTextStyle(.caption).foregroundStyle(Color.yb.error)
                    }
                }
                Spacer(minLength: Tokens.Space.sm)
                if state.deleting {
                    ProgressView()
                }
            }
            .padding(.horizontal, Tokens.Space.lg)
            .padding(.vertical, Tokens.Space.md)
            .frame(minHeight: Tokens.Size.touchMin)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .disabled(state.deleting)
        .accessibilityElement(children: .combine)
        .accessibilityAddTraits(.isButton)
        .accessibilityIdentifier(TestIds.shared.PRIVACY_DELETE_ROW)
    }
}

private struct RowTexts: View {
    let title: String
    let subtitle: String

    var body: some View {
        VStack(alignment: .leading, spacing: Tokens.Space.xxs) {
            Text(verbatim: title).ybTextStyle(.bodyL).foregroundStyle(Color.yb.text)
            Text(verbatim: subtitle).ybTextStyle(.caption).foregroundStyle(Color.yb.textSecondary)
        }
    }
}

/// The system share sheet for one file (Save to Files, AirDrop, Mail…); reports whether the user finished.
private struct ShareSheet: UIViewControllerRepresentable {
    let url: URL
    let onFinish: @MainActor (Bool) -> Void

    func makeUIViewController(context _: Context) -> UIActivityViewController {
        let controller = UIActivityViewController(activityItems: [url], applicationActivities: nil)
        // UIKit calls it on the main thread.
        controller.completionWithItemsHandler = { _, completed, _, _ in
            MainActor.assumeIsolated { onFinish(completed) }
        }
        return controller
    }

    func updateUIViewController(_: UIActivityViewController, context _: Context) {}
}

#if DEBUG
    enum PrivacyPreviewData {
        static var idle: PrivacyExportRow {
            PrivacyExportRow(
                title: PrivacyText.shared.EXPORT_TITLE, trailing: PrivacyText.shared.EXPORT_TRAILING, status: nil,
                busy: false
            )
        }

        static var preparing: PrivacyExportRow {
            PrivacyExportRow(
                title: PrivacyText.shared.EXPORT_TITLE, trailing: nil, status: PrivacyText.shared.EXPORT_PREPARING,
                busy: true
            )
        }

        static func state(
            on kinds: Set<String> = [ConsentKinds.shared.HEALTH_AI],
            export: PrivacyExportRow = idle,
            deleting: Bool = false,
            confirmDelete: Bool = false,
            deleteGuestNote: String? = nil,
            confirmWithdraw: Bool = false
        ) -> PrivacyUiState {
            PrivacyUiState(
                toggles: PrivacyRows.shared.toggles(on: kinds, ios: true),
                consentFooter: MemoryText.shared.privacyFooter(name: "Rex"),
                export: export,
                deleteSubtitle: PrivacyText.shared.deleteSubtitle(ios: true),
                deleteStatus: nil,
                deleting: deleting,
                confirmDelete: confirmDelete,
                deleteGuestNote: deleteGuestNote,
                confirmWithdraw: confirmWithdraw
            )
        }
    }

    #Preview("Privacy · dark") {
        NavigationStack { PrivacyContent(state: PrivacyPreviewData.state(), actions: PrivacyActions()) }
            .preferredColorScheme(.dark)
    }

    #Preview("Privacy · light, preparing") {
        NavigationStack {
            PrivacyContent(
                state: PrivacyPreviewData.state(export: PrivacyPreviewData.preparing),
                actions: PrivacyActions()
            )
        }
        .preferredColorScheme(.light)
    }

    #Preview("Privacy · large type") {
        NavigationStack { PrivacyContent(state: PrivacyPreviewData.state(), actions: PrivacyActions()) }
            .environment(\.dynamicTypeSize, .accessibility3)
    }
#endif
