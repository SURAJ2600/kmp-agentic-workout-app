// "Finish workout?" (s-finish): shown when Finish is tapped with work left. It says exactly what will be lost
// ("5 of 6 exercises done. Two sets of hammer curl aren’t logged and won’t be saved."), then time · sets · volume.
// Finish is a Complete action, so it is orange; Discard is red text with a second confirm. With nothing logged it
// becomes "Discard empty workout?" (finishing would save nothing). Copy arrives display-ready from shared
// FinishConfirm. Android twin: ui/workout/FinishSheet.kt.
import Shared
import SwiftUI

struct FinishSheet: View {
    let confirm: FinishConfirm
    let onFinish: () -> Void
    let onKeepGoing: () -> Void
    let onDiscard: () -> Void
    @State private var isConfirmingDiscard = false

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 0) {
                Text(confirm.discards ? "Discard empty workout?" : "Finish workout?")
                    .ybTextStyle(.titleL)
                    .foregroundStyle(Color.yb.text)
                    .accessibilityAddTraits(.isHeader)
                message
                    .ybTextStyle(.bodyM)
                    .foregroundStyle(Color.yb.textSecondary)
                    .padding(.top, Tokens.Space.xs)
                    .padding(.bottom, Tokens.Space.lg)
                if !confirm.discards {
                    HStack(spacing: Tokens.Space.sm) {
                        FinishStat(value: confirm.elapsed, caption: "time")
                        FinishStat(value: confirm.sets.text, caption: "logged")
                        FinishStat(value: confirm.volume.text, caption: "volume")
                    }
                }
                VStack(spacing: Tokens.Space.sm) { buttons }
                    .padding(.top, Tokens.Space.xl2)
            }
            .padding(.horizontal, Tokens.Space.xl)
            .padding(.top, Tokens.Space.xl2)
            .padding(.bottom, Tokens.Space.xl)
            .frame(maxWidth: Tokens.Layout.MaxWidth.form)
            .frame(maxWidth: .infinity)
        }
        .scrollBounceBehavior(.basedOnSize)
        .background(Color.yb.surfaceRaised)
        .accessibilityIdentifier(TestIds.shared.FINISH_SHEET)
        .confirmationDialog("Discard this workout?", isPresented: $isConfirmingDiscard, titleVisibility: .visible) {
            Button("Discard workout", role: .destructive, action: onDiscard)
            Button("Cancel", role: .cancel) {}
        } message: {
            Text("Every set you logged in it is deleted.")
        }
    }

    private var message: Text {
        if confirm.discards {
            return Text("Nothing is logged yet, so nothing will be saved.")
        }
        return Text(verbatim: [confirm.exercisesDone, confirm.lost].compactMap(\.self).joined(separator: " "))
    }

    @ViewBuilder private var buttons: some View {
        if confirm.discards {
            Button(action: onFinish) { YBButtonLabel(title: "Discard workout", systemImage: "trash") }
                .buttonStyle(YBButtonStyle(kind: .danger))
                .accessibilityIdentifier(TestIds.shared.FINISH_DISCARD)
            keepGoing
        } else {
            Button(action: onFinish) { YBButtonLabel(title: "Finish workout", systemImage: "flag.fill") }
                .buttonStyle(YBButtonStyle(kind: .accent))
                .accessibilityIdentifier(TestIds.shared.FINISH_CONFIRM)
            keepGoing
            Button {
                isConfirmingDiscard = true
            } label: {
                Label("Discard workout", systemImage: "trash")
                    .ybTextStyle(.labelL)
                    .foregroundStyle(Color.yb.error)
                    .frame(maxWidth: .infinity, minHeight: Tokens.Size.touchMin)
                    .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .accessibilityIdentifier(TestIds.shared.FINISH_DISCARD)
        }
    }

    private var keepGoing: some View {
        Button(action: onKeepGoing) { YBButtonLabel(title: "Keep going") }
            .buttonStyle(YBButtonStyle(kind: .tonal))
            .accessibilityIdentifier(TestIds.shared.FINISH_KEEP_GOING)
    }
}

/// One cell of the time · sets · volume row.
private struct FinishStat: View {
    let value: String
    let caption: LocalizedStringResource

    var body: some View {
        VStack(spacing: Tokens.Space.xxs) {
            Text(verbatim: value)
                .ybTextStyle(.titleL)
                .monospacedDigit()
                .foregroundStyle(Color.yb.text)
                .lineLimit(1)
                .minimumScaleFactor(Self.minimumScale)
            Text(caption)
                .ybTextStyle(.caption)
                .foregroundStyle(Color.yb.textSecondary)
        }
        .padding(.vertical, Tokens.Space.md)
        .padding(.horizontal, Tokens.Space.xs)
        .frame(maxWidth: .infinity)
        .background(Color.yb.surface, in: RoundedRectangle(cornerRadius: Tokens.Radius.sm))
        .accessibilityElement(children: .combine)
    }

    private static let minimumScale = 0.6
}

#if DEBUG
    private extension FinishConfirm {
        static func preview(discards: Bool = false) -> FinishConfirm {
            FinishConfirm(
                exercisesDone: "5 of 6 exercises done.",
                lost: "Two sets of hammer curl aren’t logged and won’t be saved.",
                elapsed: "47:20",
                sets: StatValue(value: "16", label: "sets"),
                volume: StatValue(value: "8,920", label: "kg"),
                discards: discards
            )
        }
    }

    #Preview("Finish · dark") {
        FinishSheet(confirm: .preview(), onFinish: {}, onKeepGoing: {}, onDiscard: {})
            .preferredColorScheme(.dark)
    }

    #Preview("Discard empty · light") {
        FinishSheet(confirm: .preview(discards: true), onFinish: {}, onKeepGoing: {}, onDiscard: {})
            .preferredColorScheme(.light)
    }

    #Preview("Finish · large type") {
        FinishSheet(confirm: .preview(), onFinish: {}, onKeepGoing: {}, onDiscard: {})
            .environment(\.dynamicTypeSize, .accessibility3)
    }
#endif
