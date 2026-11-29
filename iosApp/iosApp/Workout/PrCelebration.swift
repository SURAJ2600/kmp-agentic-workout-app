// The personal-record moment (s-active-session PR state, s-summary): the one place orange is a celebration. An
// orange medal, "PR" in accentInk, the record ("Heaviest weight · 82.5 kg × 8") over a 12 % accent tint. The session
// shows it at the top for a few seconds with a success haptic; with Reduce Motion it appears and goes without
// animation (the haptic stays). Android twin: ui/workout/PrCelebration.kt.
import Shared
import SwiftUI

struct PrCelebration: View {
    let record: ActiveWorkoutEventPrAchieved
    let onDismiss: () -> Void

    var body: some View {
        Button(action: onDismiss) {
            HStack(spacing: Tokens.Space.md) {
                PrMedal()
                VStack(alignment: .leading, spacing: Tokens.Space.xxs) {
                    HStack(spacing: Tokens.Space.sm) {
                        PrBadge()
                        Text(verbatim: record.label)
                            .ybTextStyle(.labelM)
                            .foregroundStyle(Color.yb.text)
                    }
                    Text(verbatim: record.value)
                        .ybTextStyle(.titleL)
                        .monospacedDigit()
                        .foregroundStyle(Color.yb.text)
                    Text(verbatim: record.exerciseName)
                        .ybTextStyle(.caption)
                        .foregroundStyle(Color.yb.textSecondary)
                }
                .frame(maxWidth: .infinity, alignment: .leading)
            }
            .padding(Tokens.Space.lg)
            .background(PrCardBackground())
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityElement(children: .combine)
        .accessibilityLabel(Text("Personal record. \(record.label), \(record.value), \(record.exerciseName)"))
        .accessibilityHint(Text("Dismisses"))
        .accessibilityIdentifier(TestIds.shared.PR_CELEBRATION)
    }

    /// How long the medal stays before it goes by itself.
    static let shownFor = Duration.seconds(3)
}

/// The orange medal: the PR moment's one orange element.
struct PrMedal: View {
    var body: some View {
        Image(systemName: "medal.fill")
            .font(.title)
            .foregroundStyle(Color.yb.accent)
            .accessibilityHidden(true)
    }
}

/// "PR" in accentInk, outlined.
struct PrBadge: View {
    var body: some View {
        Text("PR")
            .ybTextStyle(.labelM)
            .foregroundStyle(Color.yb.accentInk)
            .padding(.horizontal, Tokens.Space.xs)
            .overlay {
                RoundedRectangle(cornerRadius: Tokens.Radius.xs)
                    .strokeBorder(Color.yb.accentInk, lineWidth: Tokens.Border.hairline)
            }
    }
}

/// The PR card's fill: 12 % accent over surface (design `color-mix(accent 12%, surface)`; Color.mix is iOS 18).
struct PrCardBackground: View {
    var body: some View {
        let shape = RoundedRectangle(cornerRadius: Tokens.Radius.md)
        shape.fill(Color.yb.surface)
            .overlay { shape.fill(Color.yb.accent.opacity(Self.accentShare)) }
    }

    private static let accentShare = 0.12
}

#if DEBUG
    #Preview("PR · dark") {
        PrCelebration(
            record: ActiveWorkoutEventPrAchieved(
                setId: "set-3",
                exerciseName: "Barbell row",
                kind: .maxWeight,
                label: "Heaviest weight",
                value: "82.5 kg × 8"
            ),
            onDismiss: {}
        )
        .padding(Tokens.Space.xl)
        .background(Color.yb.background)
        .preferredColorScheme(.dark)
    }
#endif
