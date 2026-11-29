// The design's neutral buttons (docs/design/design-system.html `.btn`). Orange is only for Start/Complete, so the
// sign-in and account screens use these:
//  - filled:         text-coloured fill, background-coloured label (a screen's main action), 56pt
//  - tonal:          surfaceRaised fill (email), 48pt; tonalOutlined adds an outline hairline (Google)
//  - danger:         error-tinted fill, error label (Sign out), 48pt
//  - accent:         Olympic orange fill, onAccent label, 56pt: ONLY Start workout / Complete set (M05)
// Android twin: androidApp ui/components/YbButtons.kt.
import SwiftUI

struct YBButtonStyle: ButtonStyle {
    enum Kind {
        case filled, tonal, tonalOutlined, danger, accent
    }

    var kind: Kind = .filled
    /// Apple's "Continue with Apple" sits in the filled style but at the secondary height, as on Android.
    var minHeight: CGFloat?

    func makeBody(configuration: Configuration) -> some View {
        YBButtonBody(kind: kind, minHeight: minHeight, configuration: configuration)
    }
}

private struct YBButtonBody: View {
    let kind: YBButtonStyle.Kind
    let minHeight: CGFloat?
    let configuration: ButtonStyleConfiguration
    @Environment(\.isEnabled) private var isEnabled

    var body: some View {
        configuration.label
            .ybTextStyle(.labelL)
            .multilineTextAlignment(.center)
            .foregroundStyle(isEnabled ? content : Color.yb.text.opacity(Self.disabledLabelAlpha))
            .padding(.horizontal, Tokens.Space.lg)
            .padding(.vertical, Tokens.Space.sm)
            .frame(maxWidth: .infinity, minHeight: minHeight ?? defaultHeight)
            .background(isEnabled ? container : Color.yb.text.opacity(Self.disabledFillAlpha), in: shape)
            .overlay {
                if kind == .tonalOutlined {
                    shape.strokeBorder(Color.yb.outline, lineWidth: Tokens.Border.hairline)
                }
            }
            .contentShape(shape)
            .opacity(configuration.isPressed ? Self.pressedAlpha : 1)
    }

    private var shape: RoundedRectangle {
        RoundedRectangle(cornerRadius: Tokens.Radius.md)
    }

    private var defaultHeight: CGFloat {
        kind == .filled || kind == .accent ? Tokens.Size.buttonPrimary : Tokens.Size.buttonSecondary
    }

    private var container: Color {
        switch kind {
        case .filled: Color.yb.text
        case .tonal, .tonalOutlined: Color.yb.surfaceRaised
        case .danger: Color.yb.error.opacity(Self.tintAlpha)
        case .accent: Color.yb.accent
        }
    }

    private var content: Color {
        switch kind {
        case .filled: Color.yb.background
        case .tonal, .tonalOutlined: Color.yb.text
        case .danger: Color.yb.error
        case .accent: Color.yb.onAccent
        }
    }

    // Disabled: text colour at 12% (fill) and 45% (label), as in the design's `.btn[disabled]`.
    private static let disabledFillAlpha = 0.12
    private static let disabledLabelAlpha = 0.45
    private static let tintAlpha = 0.14
    private static let pressedAlpha = 0.8
}

/// A button's label, or a spinner while [busy] (VoiceOver still reads the label).
struct YBButtonLabel: View {
    let title: LocalizedStringResource
    var systemImage: String?
    var busy = false

    var body: some View {
        ZStack {
            HStack(spacing: Tokens.Space.sm) {
                if let systemImage {
                    Image(systemName: systemImage).accessibilityHidden(true)
                }
                Text(title)
            }
            .opacity(busy ? 0 : 1)
            if busy {
                ProgressView().tint(Color.yb.textSecondary)
            }
        }
        .accessibilityElement(children: .combine)
    }
}

#Preview("Buttons") {
    VStack(spacing: Tokens.Space.sm) {
        Button {} label: { YBButtonLabel(title: "Create account") }.buttonStyle(YBButtonStyle())
        Button {} label: { YBButtonLabel(title: "Create account") }.buttonStyle(YBButtonStyle()).disabled(true)
        Button {} label: { YBButtonLabel(title: "Continue with Google") }
            .buttonStyle(YBButtonStyle(kind: .tonalOutlined))
        Button {} label: { YBButtonLabel(title: "Continue with email", systemImage: "envelope") }
            .buttonStyle(YBButtonStyle(kind: .tonal))
        Button {} label: { YBButtonLabel(title: "Sign out") }.buttonStyle(YBButtonStyle(kind: .danger))
        Button {} label: { YBButtonLabel(title: "Sign in", busy: true) }.buttonStyle(YBButtonStyle())
    }
    .padding(Tokens.Space.xl)
    .background(Color.yb.background)
}
