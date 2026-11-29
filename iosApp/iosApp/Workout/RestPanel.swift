// The rest timer (s-rest-timer): a panel over the session once a set is ticked. "Rest · set 4 of 4 next", the
// countdown at numeralXL × 1.5 (read from a bench), split-hue segments for the time left, −15 s / +15 s / Skip rest
// and "Next: Barbell row, 80 kg × 8". Drag it down to collapse the session to the mini bar (the rest keeps counting
// there). The shared Store owns the time (it survives a restart); this only lays it out. VoiceOver hears "10 seconds
// left" and, from the host, "Rest done". Android twin: ui/workout/RestPanel.kt.
import Shared
import SwiftUI

struct RestPanel: View {
    let rest: RestState
    /// "90 s default": the current exercise's rest; nil hides it.
    let defaultSeconds: Int?
    let split: String?
    let onMinus: () -> Void
    let onPlus: () -> Void
    let onSkip: () -> Void
    let onCollapse: () -> Void

    var body: some View {
        VStack(spacing: 0) {
            Capsule()
                .fill(Color.yb.outlineStrong)
                .frame(width: Tokens.Space.xl4, height: Tokens.Space.xs)
                .padding(.bottom, Tokens.Space.md)
                .accessibilityHidden(true)
            HStack {
                Text(verbatim: rest.title)
                    .ybTextStyle(.labelM)
                    .foregroundStyle(Color.yb.text)
                Spacer(minLength: Tokens.Space.sm)
                if let defaultSeconds, defaultSeconds > 0 {
                    Text("\(defaultSeconds) s default")
                        .ybTextStyle(.caption)
                        .foregroundStyle(Color.yb.textSecondary)
                }
            }
            Text(verbatim: rest.remaining)
                .ybTextStyle(YBTextStyle.numeralXL.scaled(Self.countdownScale))
                .monospacedDigit()
                .foregroundStyle(Color.yb.text)
                .lineLimit(1)
                .minimumScaleFactor(Self.minimumScale)
                .padding(.top, Tokens.Space.xl)
                .padding(.bottom, Tokens.Space.lg)
                .accessibilityLabel(Text("Rest left"))
                .accessibilityValue(Text(verbatim: rest.remaining))
                .accessibilityIdentifier(TestIds.shared.REST_REMAINING)
            RestSegments(remaining: Int(rest.remainingSeconds), total: Int(rest.totalSeconds), split: split)
            HStack(spacing: Tokens.Space.sm) {
                Button(action: onMinus) { Text("−15 s") }
                    .buttonStyle(YBButtonStyle(kind: .tonal))
                    .accessibilityLabel(Text("15 seconds less"))
                    .accessibilityIdentifier(TestIds.shared.REST_MINUS)
                Button(action: onPlus) { Text("+15 s") }
                    .buttonStyle(YBButtonStyle(kind: .tonal))
                    .accessibilityLabel(Text("15 seconds more"))
                    .accessibilityIdentifier(TestIds.shared.REST_PLUS)
                // Neutral, not orange: Skip doesn't start or complete anything.
                Button(action: onSkip) { Text("Skip rest") }
                    .buttonStyle(YBButtonStyle(kind: .filled, minHeight: Tokens.Size.buttonSecondary))
                    .layoutPriority(1)
                    .accessibilityIdentifier(TestIds.shared.REST_SKIP)
            }
            .padding(.top, Tokens.Space.xl2)
            if let next = rest.next {
                Text(verbatim: next)
                    .ybTextStyle(.bodyM)
                    .foregroundStyle(Color.yb.textSecondary)
                    .multilineTextAlignment(.center)
                    .padding(.top, Tokens.Space.lg)
                    .accessibilityIdentifier(TestIds.shared.REST_NEXT)
            }
        }
        .padding(.horizontal, Tokens.Space.xl)
        .padding(.top, Tokens.Space.sm)
        .padding(.bottom, Tokens.Space.lg)
        .frame(maxWidth: Tokens.Layout.MaxWidth.reading)
        .background {
            UnevenRoundedRectangle(topLeadingRadius: Tokens.Radius.lg, topTrailingRadius: Tokens.Radius.lg)
                .fill(Color.yb.surfaceRaised)
                .ignoresSafeArea(edges: .bottom)
        }
        .shadow(
            color: Tokens.Elevation.sheetShadow.color,
            radius: Tokens.Elevation.sheetShadow.blur / 2,
            x: Tokens.Elevation.sheetShadow.offsetX,
            y: Tokens.Elevation.sheetShadow.offsetY
        )
        .contentShape(Rectangle())
        .gesture(
            DragGesture(minimumDistance: Self.swipeDistance).onEnded { drag in
                if drag.translation.height > Self.swipeDistance {
                    onCollapse()
                }
            }
        )
        .onChange(of: rest.remainingSeconds) { _, seconds in
            if seconds == Self.announceAtSeconds {
                AccessibilityNotification.Announcement(String(localized: "10 seconds of rest left")).post()
            }
        }
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier(TestIds.shared.REST_PANEL)
    }

    private static let countdownScale = 1.5
    private static let minimumScale = 0.5
    private static let swipeDistance: CGFloat = 60
    private static let announceAtSeconds: Int32 = 10
}

/// The time left as segments in the split's hue (the design's 18 × 5 s for a 90 s rest).
private struct RestSegments: View {
    let remaining: Int
    let total: Int
    let split: String?

    var body: some View {
        let lit = total > 0 ? Int((Double(remaining) / Double(total) * Double(Self.count)).rounded(.up)) : 0
        HStack(spacing: Tokens.Space.xxs) {
            ForEach(0 ..< Self.count, id: \.self) { index in
                RoundedRectangle(cornerRadius: Tokens.Radius.xs)
                    .fill(index < lit ? (SplitArt.color(split) ?? Color.yb.text) : Color.yb.outline)
                    .frame(height: Tokens.Space.sm)
            }
        }
        .accessibilityHidden(true) // the countdown already says it
    }

    private static let count = 18
}

#if DEBUG
    #Preview("Rest · dark") {
        VStack {
            Spacer()
            RestPanel(
                rest: WorkoutPreviewData.rest(),
                defaultSeconds: 90,
                split: "pull",
                onMinus: {},
                onPlus: {},
                onSkip: {},
                onCollapse: {}
            )
        }
        .background(Color.yb.scrim)
        .preferredColorScheme(.dark)
    }

    #Preview("Rest · light, large type") {
        VStack {
            Spacer()
            RestPanel(
                rest: WorkoutPreviewData.rest(),
                defaultSeconds: 90,
                split: "pull",
                onMinus: {},
                onPlus: {},
                onSkip: {},
                onCollapse: {}
            )
        }
        .background(Color.yb.scrim)
        .preferredColorScheme(.light)
        .environment(\.dynamicTypeSize, .accessibility3)
    }
#endif
