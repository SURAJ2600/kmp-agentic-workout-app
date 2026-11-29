// The 64pt bar above the tab bar while a workout is open and the session is collapsed (s-rest-timer, right phone):
// "Rest 0:48 · Barbell row · set 4 of 4 next" or "Pull day 24:18 · Barbell row · set 3 of 4". Tap opens the session;
// Skip ends a running rest. Shown on every tab through `.activeWorkoutMiniBar()` (a `.safeAreaInset`, so lists
// scroll above it). Android twin: ui/workout/MiniBar.kt.
import Shared
import SwiftUI

struct MiniBarView: View {
    let bar: MiniBar
    let isResting: Bool
    let onOpen: () -> Void
    let onSkipRest: () -> Void

    var body: some View {
        HStack(spacing: Tokens.Space.sm) {
            Button(action: onOpen) {
                HStack(spacing: Tokens.Space.md) {
                    VStack(alignment: .leading, spacing: Tokens.Space.xxs) {
                        Text(verbatim: bar.title)
                            .ybTextStyle(.titleM)
                            .monospacedDigit()
                            .foregroundStyle(Color.yb.text)
                        Text(verbatim: bar.subtitle)
                            .ybTextStyle(.caption)
                            .foregroundStyle(Color.yb.textSecondary)
                    }
                    .lineLimit(1)
                    .frame(maxWidth: .infinity, alignment: .leading)
                    Image(systemName: "chevron.up")
                        .foregroundStyle(Color.yb.textSecondary)
                        .accessibilityHidden(true)
                }
                .frame(minHeight: Tokens.Size.touchMin)
                .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .accessibilityElement(children: .combine)
            .accessibilityHint(Text("Opens the workout"))
            if isResting {
                Button(action: onSkipRest) {
                    Image(systemName: "forward.end.fill")
                        .foregroundStyle(Color.yb.text)
                        .frame(width: Tokens.Size.touchMin, height: Tokens.Size.touchMin)
                        .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
                .accessibilityLabel(Text("Skip rest"))
                .accessibilityIdentifier(TestIds.shared.REST_SKIP)
            }
        }
        .padding(.horizontal, Tokens.Space.lg)
        .frame(height: Tokens.Size.miniBar)
        .background(Color.yb.surfaceRaised)
        .overlay(alignment: .top) {
            Rectangle().fill(Color.yb.outline).frame(height: Tokens.Border.hairline)
        }
        .shadow(
            color: Tokens.Elevation.sheetShadow.color,
            radius: Tokens.Elevation.sheetShadow.blur / 2,
            x: Tokens.Elevation.sheetShadow.offsetX,
            y: Tokens.Elevation.sheetShadow.offsetY
        )
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier(TestIds.shared.MINI_BAR)
    }
}

extension View {
    /// The mini bar under this tab's content while a workout is open and collapsed. No model (previews, tests) = none.
    func activeWorkoutMiniBar() -> some View {
        modifier(ActiveWorkoutMiniBarInset())
    }
}

private struct ActiveWorkoutMiniBarInset: ViewModifier {
    @Environment(ActiveWorkoutModel.self) private var model: ActiveWorkoutModel?

    func body(content: Content) -> some View {
        content.safeAreaInset(edge: .bottom, spacing: 0) {
            if let model, model.showsMiniBar, let session = model.session {
                MiniBarView(
                    bar: session.miniBar,
                    isResting: session.rest != nil,
                    onOpen: { model.openSession() },
                    onSkipRest: { model.skipRest() }
                )
            }
        }
    }
}

#if DEBUG
    #Preview("Mini bar · resting") {
        VStack {
            Spacer()
            MiniBarView(
                bar: MiniBar(title: "Rest 0:48", subtitle: "Barbell row · set 4 of 4 next"),
                isResting: true,
                onOpen: {},
                onSkipRest: {}
            )
        }
        .background(Color.yb.background)
    }
#endif
