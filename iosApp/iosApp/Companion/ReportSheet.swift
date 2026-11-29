// s-report: "Report this reply" — five reasons (Unsafe, Wrong, Offensive, Not helpful, Other), an optional comment
// and "Send report". Opened by a long-press on a coach reply or its VoiceOver action. The reasons, their order and
// every word come from shared CompanionText; the shared Store trims the comment and sends the report.
// Android twin: ui/companion/ReportSheet.kt.
import Shared
import SwiftUI

struct ReportSheet: View {
    let onSend: (_ reason: String, _ comment: String) -> Void
    let onCancel: () -> Void
    @State private var reason: String?
    @State private var comment = ""

    private var text: CompanionText {
        CompanionText.shared
    }

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: Tokens.Space.sm) {
                    ForEach(Self.reasons, id: \.value) { option in
                        YBOptionCard(
                            title: .shared(option.label),
                            subtitle: nil,
                            systemImage: nil,
                            isSelected: reason == option.value,
                            testId: TestIds.shared.reportReason(reason: option.value)
                        ) { reason = option.value }
                    }
                    YBTextField(
                        label: .shared(text.REPORT_COMMENT),
                        text: $comment,
                        testId: TestIds.shared.REPORT_COMMENT
                    )
                    .padding(.top, Tokens.Space.md)
                }
                .padding(.horizontal, Tokens.Space.xl)
                .padding(.vertical, Tokens.Space.lg)
            }
            .safeAreaInset(edge: .bottom) {
                Button {
                    if let reason {
                        onSend(reason, comment)
                    }
                } label: {
                    YBButtonLabel(title: .shared(text.REPORT_SEND))
                }
                .buttonStyle(YBButtonStyle())
                .disabled(reason == nil)
                .accessibilityIdentifier(TestIds.shared.REPORT_SEND)
                .padding(.horizontal, Tokens.Space.xl)
                .padding(.vertical, Tokens.Space.md)
                .background(Color.yb.background)
            }
            .background(Color.yb.background)
            .navigationTitle(Text(verbatim: text.REPORT_TITLE))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("Cancel", action: onCancel)
                }
            }
        }
        .accessibilityIdentifier(TestIds.shared.REPORT_SHEET)
        .presentationDetents([.large])
    }

    /// (value sent to the server, label shown), in the shared order.
    private static var reasons: [(value: String, label: String)] {
        CompanionText.shared.REPORT_REASONS.compactMap { pair in
            guard let value = pair.first as? String, let label = pair.second as? String else { return nil }
            return (value, label)
        }
    }
}

#if DEBUG
    #Preview("Report · dark") {
        ReportSheet(onSend: { _, _ in }, onCancel: {})
            .preferredColorScheme(.dark)
    }
#endif
