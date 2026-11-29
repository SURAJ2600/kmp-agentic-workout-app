// The plan card under a coach reply (s-chat): title, "5 exercises · about 40 min", one row per exercise ("3 × 8–12 · 60
// kg", "Careful: …" on a row kept with its risk; a swapped row (D25) is named after the exercise Start uses, with a
// grey "Safer swap for <old> (knee)"; the text and rules are shared, PlanRowUi), then Start (the orange accent: it
// starts a workout) and Dismiss, or "Started" once it was. Long plans show ChatRules.PLAN_ROWS_SHOWN rows and "Show
// all". Start goes through the app-wide ActiveWorkoutStore, so the open session (or the "Discard and start new?"
// dialog) appears over the tabs.
// Android twin: ui/companion/PlanCard.kt.
import Shared
import SwiftUI

struct PlanCardView: View {
    let card: PlanCardUi
    let onStart: () -> Void
    let onDismiss: () -> Void
    @State private var showsAll = false

    private var rows: [PlanRowUi] {
        showsAll ? card.rows : Array(card.rows.prefix(Self.collapsedRows))
    }

    var body: some View {
        VStack(alignment: .leading, spacing: Tokens.Space.md) {
            VStack(alignment: .leading, spacing: Tokens.Space.xxs) {
                Text(verbatim: card.title)
                    .ybTextStyle(.titleM)
                    .foregroundStyle(Color.yb.text)
                    .accessibilityAddTraits(.isHeader)
                    .accessibilityIdentifier(TestIds.shared.PLAN_CARD_TITLE)
                Text(verbatim: card.summary)
                    .ybTextStyle(.caption)
                    .foregroundStyle(Color.yb.textSecondary)
            }
            VStack(alignment: .leading, spacing: Tokens.Space.sm) {
                ForEach(rows, id: \.exerciseId) { row in
                    PlanRow(row: row)
                }
                if card.rows.count > Self.collapsedRows, !showsAll {
                    Button(.shared(CompanionText.shared.SHOW_ALL)) { showsAll = true }
                        .ybTextStyle(.labelL)
                        .foregroundStyle(Color.yb.text)
                        .frame(minHeight: Tokens.Size.touchMin)
                }
            }
            footer
        }
        .padding(Tokens.Space.lg)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(Color.yb.surface, in: RoundedRectangle(cornerRadius: Tokens.Radius.md))
        .overlay {
            RoundedRectangle(cornerRadius: Tokens.Radius.md)
                .strokeBorder(Color.yb.outline, lineWidth: Tokens.Border.hairline)
        }
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier(TestIds.shared.PLAN_CARD)
    }

    @ViewBuilder private var footer: some View {
        if card.showActions {
            HStack(spacing: Tokens.Space.sm) {
                Button(action: onStart) {
                    YBButtonLabel(title: .shared(CompanionText.shared.START), systemImage: "play.fill")
                }
                .buttonStyle(YBButtonStyle(kind: .accent, minHeight: Tokens.Size.buttonSecondary))
                .accessibilityIdentifier(TestIds.shared.PLAN_CARD_START)
                Button(action: onDismiss) { YBButtonLabel(title: .shared(CompanionText.shared.DISMISS)) }
                    .buttonStyle(YBButtonStyle(kind: .tonal))
                    .accessibilityIdentifier(TestIds.shared.PLAN_CARD_DISMISS)
            }
            .disabled(!card.actionsEnabled) // a start is on its way: a second tap does nothing
        } else if let status = card.statusText {
            Label { Text(verbatim: status) } icon: { Image(systemName: "checkmark") }
                .ybTextStyle(.labelM)
                .foregroundStyle(Color.yb.textSecondary)
        }
    }

    private static let collapsedRows = Int(ChatRules.shared.PLAN_ROWS_SHOWN)
}

private struct PlanRow: View {
    let row: PlanRowUi

    var body: some View {
        VStack(alignment: .leading, spacing: Tokens.Space.xxs) {
            ViewThatFits(in: .horizontal) {
                HStack(alignment: .firstTextBaseline) {
                    name
                    Spacer(minLength: Tokens.Space.sm)
                    detail
                }
                VStack(alignment: .leading, spacing: Tokens.Space.xxs) {
                    name
                    detail
                }
            }
            if let caution = row.caution {
                Label { Text(verbatim: caution) } icon: { Image(systemName: "exclamationmark.triangle") }
                    .ybTextStyle(.caption)
                    .foregroundStyle(Color.yb.warning)
            }
            if let swapNote = row.swapNote {
                Label { Text(verbatim: swapNote) } icon: { Image(systemName: "arrow.triangle.swap") }
                    .ybTextStyle(.caption)
                    .foregroundStyle(Color.yb.textSecondary)
            }
        }
        .accessibilityElement(children: .combine)
        .accessibilityIdentifier(TestIds.shared.PLAN_CARD_EXERCISE)
    }

    private var name: some View {
        Text(verbatim: row.name)
            .ybTextStyle(.bodyM)
            .foregroundStyle(Color.yb.text)
    }

    private var detail: some View {
        Text(verbatim: row.detail)
            .ybTextStyle(.bodyM)
            .monospacedDigit()
            .foregroundStyle(Color.yb.textSecondary)
    }
}

#if DEBUG
    #Preview("Plan card · dark") {
        VStack(spacing: Tokens.Space.lg) {
            PlanCardView(card: CompanionPreviewData.planCard(status: .proposed), onStart: {}, onDismiss: {})
            PlanCardView(card: CompanionPreviewData.planCard(status: .started), onStart: {}, onDismiss: {})
        }
        .padding(Tokens.Space.xl)
        .background(Color.yb.background)
        .preferredColorScheme(.dark)
    }
#endif
