// The shaded muscle figure (s-today's small front figure, s-muscle-map's front and back): every region of the shared
// MuscleMap table, in the design's 120 x 240 viewBox, drawn as a rounded rectangle in its group's split hue — darker
// for more sets (shade 0 = not trained, surfaceRaised; 1–4 = the hue over surfaceRaised by the shared Shade.share,
// like the design's color-mix). The head and knees are neutral. The figure is a picture only (hidden from
// VoiceOver): the rows beside or under it carry the same numbers as text. Android twin: ui/history/MuscleFigureCanvas.kt.
import Shared
import SwiftUI

struct MuscleFigureView: View {
    let view: BodyView
    let regions: [ShadedRegion]
    /// Points per viewBox unit (1 = 120 x 240 pt).
    var scale: CGFloat = 1

    var body: some View {
        let outline = MuscleMap.shared.outline(view: view)
        Canvas { context, _ in
            let raised = GraphicsContext.Shading.color(Color.yb.surfaceRaised)
            for part in outline {
                let radius = CGFloat(part.radius) * scale
                let centre = CGPoint(x: CGFloat(part.centerX) * scale, y: CGFloat(part.centerY) * scale)
                let rect = CGRect(x: centre.x - radius, y: centre.y - radius, width: radius * 2, height: radius * 2)
                context.fill(Path(ellipseIn: rect), with: raised)
            }
            for shaded in regions {
                let region = shaded.region
                let rect = CGRect(
                    x: CGFloat(region.x) * scale,
                    y: CGFloat(region.y) * scale,
                    width: CGFloat(region.width) * scale,
                    height: CGFloat(region.height) * scale
                )
                let path = Path(roundedRect: rect, cornerRadius: CGFloat(region.cornerRadius) * scale)
                context.fill(path, with: raised)
                let share = Shade.companion.share(level: shaded.shade)
                if let hue = Self.hue(region.group.row), share > 0 {
                    context.fill(path, with: .color(hue.opacity(share)))
                }
            }
        }
        .frame(
            width: CGFloat(MuscleMap.shared.VIEW_WIDTH) * scale,
            height: CGFloat(MuscleMap.shared.VIEW_HEIGHT) * scale
        )
        .accessibilityHidden(true)
    }

    /// The Today row's split hue (PUSH → splitPush …); nil for a group that is never drawn.
    static func hue(_ row: BalanceRow?) -> Color? {
        switch row {
        case .push: Color.yb.splitPush
        case .pull: Color.yb.splitPull
        case .core: Color.yb.splitCore
        case .legs: Color.yb.splitLegs
        default: nil
        }
    }
}

#if DEBUG
    #Preview("Muscle figure · front and back") {
        HStack(spacing: Tokens.Space.xl2) {
            MuscleFigureView(view: .front, regions: TodayPreviewData.figure(.front))
            MuscleFigureView(view: .back, regions: TodayPreviewData.figure(.back))
        }
        .padding()
        .background(Color.yb.background)
        .preferredColorScheme(.dark)
    }
#endif
