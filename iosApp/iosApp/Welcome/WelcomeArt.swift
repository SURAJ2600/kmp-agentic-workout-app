// The art at the top of each welcome page, drawn from tokens (no bitmaps):
//  1. five athlete roundels on their split colours at 16% (pictogramLarge 96)
//  2. a static preview of the companion: Rex's face, a question, his answer and a memory chip
//  3. a front/back body map with the left knee and lower back marked, and the caution banner
// The pictures repeat what the text says, so VoiceOver gets one short description per page (or none).
// Intentional difference from Android: the athletes are SF Symbols, not the design's custom pictograms, and the
// banner's injury icon is SF Symbols' "bandage" (SF Symbols has no `personal_injury`).
// Android twin: ui/welcome/WelcomeArt.kt.
import SwiftUI

// MARK: - 1. Athletes

struct AthletesArt: View {
    var body: some View {
        // Full size when there's room; smaller roundels on narrow screens or at large text sizes.
        ViewThatFits(in: .horizontal) {
            layout(roundel: Tokens.Size.pictogramLarge)
            layout(roundel: Tokens.Size.pictogram * 2)
        }
        .accessibilityHidden(true)
    }

    private func layout(roundel size: CGFloat) -> some View {
        let colors = Color.yb
        return VStack(spacing: Tokens.Space.lg) {
            HStack(spacing: Tokens.Space.lg) {
                Roundel(symbol: "figure.strengthtraining.traditional", color: colors.splitPush, size: size)
                Roundel(symbol: "figure.rower", color: colors.splitPull, size: size)
                Roundel(symbol: "figure.strengthtraining.functional", color: colors.splitLegs, size: size)
            }
            HStack(spacing: Tokens.Space.lg) {
                Roundel(symbol: "figure.core.training", color: colors.splitCore, size: size)
                Roundel(symbol: "figure.run", color: colors.splitCardio, size: size)
            }
        }
    }
}

private struct Roundel: View {
    let symbol: String
    let color: Color
    let size: CGFloat

    var body: some View {
        Image(systemName: symbol)
            .resizable()
            .scaledToFit()
            .foregroundStyle(color)
            .padding(size * Self.padding)
            .frame(width: size, height: size)
            .background(color.opacity(Tokens.Color.Split.tintAlpha), in: Circle())
    }

    private static let padding = 0.2 // the symbol fills ~60%, close to the design's 76% pictogram box
}

// MARK: - 2. Companion

struct CompanionArt: View {
    var body: some View {
        VStack(spacing: Tokens.Space.md) {
            Text(verbatim: "🦖")
                .font(.system(size: Tokens.Size.pictogram))
                .frame(width: Tokens.Size.pictogramLarge, height: Tokens.Size.pictogramLarge)
                .background(Color.yb.surfaceRaised, in: Circle())
            VStack(spacing: 0) {
                Text("Rex").ybTextStyle(.titleL).foregroundStyle(Color.yb.text)
                Text("Coach · your companion").ybTextStyle(.caption).foregroundStyle(Color.yb.textTertiary)
            }
            Bubble(text: Text("Machine’s taken. What now?"))
                .frame(maxWidth: .infinity, alignment: .trailing)
            Bubble(text: rexAnswer)
                .frame(maxWidth: .infinity, alignment: .leading)
            HStack(spacing: Tokens.Space.md) {
                Text("Saved: lower back — avoid heavy deadlifts")
                    .ybTextStyle(.caption)
                    .foregroundStyle(Color.yb.textSecondary)
                    .frame(maxWidth: .infinity, alignment: .leading)
                Text("Undo").ybTextStyle(.labelL).foregroundStyle(Color.yb.text)
            }
            .padding(.horizontal, Tokens.Space.md)
            .padding(.vertical, Tokens.Space.sm)
            .overlay {
                RoundedRectangle(cornerRadius: Tokens.Radius.sm)
                    .strokeBorder(Color.yb.outline, lineWidth: Tokens.Border.hairline)
            }
        }
        .accessibilityHidden(true)
    }
}

private var rexAnswer: Text {
    let face = Text(verbatim: "🦖")
    let name = Text("Rex:").bold()
    let answer = Text("Chest-supported row — same muscles, easy on your lower back.")
    return Text("\(face) \(name) \(answer)")
}

private struct Bubble: View {
    let text: Text

    var body: some View {
        text
            .ybTextStyle(.bodyM)
            .foregroundStyle(Color.yb.text)
            .padding(.horizontal, Tokens.Space.md)
            .padding(.vertical, Tokens.Space.sm)
            .background(Color.yb.surfaceRaised, in: RoundedRectangle(cornerRadius: Tokens.Radius.md))
    }
}

// MARK: - 3. Body map

/// One region of the body map in the design's 120 × 240 grid; a circle is a square with radius = half its side.
private struct Region {
    let rect: CGRect
    let radius: CGFloat
    var marked = false

    init(
        _ left: CGFloat,
        _ top: CGFloat,
        _ width: CGFloat,
        _ height: CGFloat,
        _ radius: CGFloat,
        marked: Bool = false
    ) {
        rect = CGRect(x: left, y: top, width: width, height: height)
        self.radius = radius
        self.marked = marked
    }

    static func circle(_ centerX: CGFloat, _ centerY: CGFloat, _ radius: CGFloat, marked: Bool = false) -> Region {
        Region(centerX - radius, centerY - radius, 2 * radius, 2 * radius, radius, marked: marked)
    }
}

/// Coordinates copied from the design's SVG (s-welcome-3), the same as Android's.
private let front: [Region] = [
    .circle(60, 20, 14),
    Region(29, 40, 18, 18, 9), Region(73, 40, 18, 18, 9),
    Region(46, 42, 13, 22, 5), Region(61, 42, 13, 22, 5),
    Region(47, 67, 26, 34, 6),
    Region(28, 61, 12, 36, 6), Region(80, 61, 12, 36, 6),
    Region(25, 100, 11, 38, 5.5), Region(84, 100, 11, 38, 5.5),
    Region(46, 104, 28, 17, 6),
    Region(43, 124, 15, 52, 7.5), Region(62, 124, 15, 52, 7.5),
    .circle(50, 185, 7), .circle(70, 185, 7, marked: true), // left knee (the figure faces you)
    Region(44, 196, 12, 40, 6), Region(64, 196, 12, 40, 6),
]

private let back: [Region] = [
    .circle(60, 20, 14),
    Region(47, 34, 26, 10, 5),
    Region(29, 40, 18, 18, 9), Region(73, 40, 18, 18, 9),
    Region(46, 47, 13, 28, 5), Region(61, 47, 13, 28, 5),
    Region(49, 78, 22, 22, 6, marked: true), // lower back
    Region(28, 61, 12, 36, 6), Region(80, 61, 12, 36, 6),
    Region(25, 100, 11, 38, 5.5), Region(84, 100, 11, 38, 5.5),
    Region(46, 103, 28, 20, 8),
    Region(43, 126, 15, 50, 7.5), Region(62, 126, 15, 50, 7.5),
    Region(44, 182, 12, 52, 6), Region(64, 182, 12, 52, 6),
]

struct BodyMapArt: View {
    var body: some View {
        VStack(spacing: Tokens.Space.xl) {
            HStack(spacing: Tokens.Space.xl) {
                Figure(regions: front, label: "Front")
                Figure(regions: back, label: "Back")
            }
            .accessibilityElement()
            .accessibilityLabel(Text("Body map, front and back. Left knee and lower back marked."))
            YBBanner(
                text: "Deadlift → Romanian deadlift, lighter. You still choose.",
                lead: "Lower back.",
                tone: .warning,
                systemImage: "bandage"
            )
            .frame(maxWidth: Self.bannerMaxWidth)
        }
    }

    private static let bannerMaxWidth: CGFloat = 320
}

private struct Figure: View {
    let regions: [Region]
    let label: LocalizedStringResource

    var body: some View {
        VStack(spacing: Tokens.Space.xs) {
            Canvas { context, size in
                let scale = size.width / Self.gridWidth
                for region in regions {
                    let rect = region.rect.applying(CGAffineTransform(scaleX: scale, y: scale))
                    let path = Path(roundedRect: rect, cornerRadius: region.radius * scale)
                    context.fill(path, with: .color(Color.yb.surfaceRaised))
                    if region.marked {
                        context.fill(path, with: .color(Color.yb.warning.opacity(Self.markedFillAlpha)))
                    }
                    let stroke = (region.marked ? Self.markedStroke : Self.hairlineStroke) * scale
                    context.stroke(
                        path,
                        with: .color(region.marked ? Color.yb.warning : Color.yb.outlineStrong),
                        lineWidth: stroke
                    )
                }
            }
            .frame(width: Self.width, height: Self.height)
            Text(label).ybTextStyle(.caption).foregroundStyle(Color.yb.textSecondary)
        }
    }

    private static let gridWidth: CGFloat = 120
    private static let width: CGFloat = 110 // the design's SVG size
    private static let height: CGFloat = 220
    private static let hairlineStroke: CGFloat = 1
    private static let markedStroke: CGFloat = 2.5
    private static let markedFillAlpha = 0.5
}

#Preview("Welcome art") {
    ScrollView {
        VStack(spacing: Tokens.Space.xl3) {
            AthletesArt()
            CompanionArt()
            BodyMapArt()
        }
        .padding(Tokens.Space.xl)
    }
    .background(Color.yb.background)
}
