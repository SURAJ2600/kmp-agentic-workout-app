// An inline message box (design `.banner`): an icon, an optional bold lead and the text. Info sits on
// surfaceRaised; error and warning tint the surface with their colour at 14% and colour the icon.
// VoiceOver announces it when it appears. Android twin: ui/components/YbBanner.kt.
import SwiftUI

struct YBBanner: View {
    enum Tone {
        case info, warning, error
    }

    let text: LocalizedStringResource
    var lead: LocalizedStringResource?
    var tone: Tone = .info
    /// Nil: the tone's icon (info circle, or a triangle for warning and error).
    var systemImage: String?

    var body: some View {
        HStack(alignment: .firstTextBaseline, spacing: Tokens.Space.md) {
            Image(systemName: systemImage ?? (tone == .info ? "info.circle" : "exclamationmark.triangle"))
                .foregroundStyle(iconColor)
                .accessibilityHidden(true)
            message
                .ybTextStyle(.bodyM)
                .foregroundStyle(Color.yb.text)
                .frame(maxWidth: .infinity, alignment: .leading)
        }
        .padding(.horizontal, Tokens.Space.lg)
        .padding(.vertical, Tokens.Space.md)
        .background(background, in: RoundedRectangle(cornerRadius: Tokens.Radius.sm))
        .accessibilityElement(children: .combine)
        .onAppear { AccessibilityNotification.Announcement(spokenText).post() }
    }

    private var message: Text {
        guard let lead else { return Text(text) }
        return Text("\(Text(lead).bold()) \(Text(text))")
    }

    private var spokenText: String {
        [lead.map { String(localized: $0) }, String(localized: text)].compactMap(\.self).joined(separator: " ")
    }

    private var iconColor: Color {
        switch tone {
        case .info: Color.yb.text
        case .warning: Color.yb.warning
        case .error: Color.yb.error
        }
    }

    private var background: some ShapeStyle {
        switch tone {
        case .info: AnyShapeStyle(Color.yb.surfaceRaised)
        case .warning: AnyShapeStyle(Color.yb.warning.opacity(Self.tintAlpha))
        case .error: AnyShapeStyle(Color.yb.error.opacity(Self.tintAlpha))
        }
    }

    private static let tintAlpha = 0.14
}

#Preview("Banners") {
    VStack(spacing: Tokens.Space.md) {
        YBBanner(
            text: "Continue with that button to reach the same account.",
            lead: "You signed up with Google or Apple."
        )
        YBBanner(text: "Wrong email or password. If you signed up with Google or Apple, use that button.", tone: .error)
        YBBanner(text: "Deadlift → Romanian deadlift, lighter. You still choose.", lead: "Lower back.", tone: .warning)
    }
    .padding(Tokens.Space.xl)
    .background(Color.yb.background)
}
