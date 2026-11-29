// The s-injuries body map: a figure drawn from the design's SVG, with a round marker on every joint the shared
// BodyMap lists. Drawn at BodyMap.MIN_SCALE (2pt per unit: 240 × 480pt), so each joint's hit square is 48pt. Each
// joint is its own button (one VoiceOver element: "Left knee", a toggle, "selected" when on), placed on its hit
// square; the squares never overlap, so this is the same hit test as BodyMap.hit. The front view is mirrored (the
// user's left is on the screen's right), which BodyMap's centres already include. Selected joints fill with the
// warning colour and are also listed as named chips beside the map, so colour is never the only signal.
// Android twin: ui/onboarding/BodyMapCanvas.kt.
import Shared
import SwiftUI

struct BodyMapView: View {
    let view: BodyView
    let injuries: [InjuryDto]
    let onToggle: (BodyMapRegion) -> Void

    static let scale = CGFloat(BodyMap.shared.MIN_SCALE)
    static let size = CGSize(
        width: CGFloat(BodyMap.shared.VIEW_WIDTH) * scale,
        height: CGFloat(BodyMap.shared.VIEW_HEIGHT) * scale
    )

    var body: some View {
        ZStack(alignment: .topLeading) {
            BodyFigure(view: view)
                .frame(width: Self.size.width, height: Self.size.height)
                .accessibilityHidden(true)
            ForEach(BodyMap.shared.regions(view: view), id: \.id) { region in
                JointButton(
                    region: region,
                    isSelected: BodyMap.shared.isSelected(
                        selected: injuries,
                        bodyArea: region.bodyArea,
                        side: region.side
                    ),
                    onToggle: { onToggle(region) }
                )
            }
        }
        .frame(width: Self.size.width, height: Self.size.height)
        .accessibilityElement(children: .contain)
        .accessibilityLabel(Text(view == .front ? "Body map, front" : "Body map, back"))
        .accessibilityIdentifier(TestIds.shared.ONBOARDING_BODY_MAP)
    }

    /// Where a region's hit square sits on screen, in points.
    static func frame(of region: BodyMapRegion) -> CGRect {
        CGRect(
            x: CGFloat(region.hitLeft) * scale,
            y: CGFloat(region.hitTop) * scale,
            width: CGFloat(region.hitRight - region.hitLeft) * scale,
            height: CGFloat(region.hitBottom - region.hitTop) * scale
        )
    }
}

private struct JointButton: View {
    let region: BodyMapRegion
    let isSelected: Bool
    let onToggle: () -> Void

    var body: some View {
        let frame = BodyMapView.frame(of: region)
        let marker = CGFloat(BodyMap.shared.MARKER_RADIUS) * BodyMapView.scale * 2
        Button(action: onToggle) {
            Circle()
                .fill(isSelected ? Color.yb.warning.opacity(Self.selectedFill) : Color.yb.surfaceRaised)
                .overlay {
                    Circle().strokeBorder(
                        isSelected ? Color.yb.warning : Color.yb.outlineStrong,
                        lineWidth: isSelected ? Self.selectedStroke : Tokens.Border.hairline
                    )
                }
                .frame(width: marker, height: marker)
                .frame(width: frame.width, height: frame.height)
                .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .offset(x: frame.minX, y: frame.minY)
        .accessibilityLabel(Text(ProfileTexts.injuryName(bodyArea: region.bodyArea, side: region.side)))
        .accessibilityAddTraits(isSelected ? [.isToggle, .isSelected] : .isToggle)
        .accessibilityIdentifier("\(TestIds.shared.ONBOARDING_BODY_MAP)_\(region.id)")
    }

    private static let selectedFill = 0.5
    private static let selectedStroke: CGFloat = 2.5
}

/// The figure: the design's rounded shapes (head, shoulders, chest, arms, hips, legs), plus R / L under the feet.
private struct BodyFigure: View {
    let view: BodyView

    var body: some View {
        Canvas { context, _ in
            let scale = BodyMapView.scale
            for part in Self.parts {
                let rect = CGRect(
                    x: part.left * scale,
                    y: part.top * scale,
                    width: part.width * scale,
                    height: part.height * scale
                )
                let path = Path(roundedRect: rect, cornerRadius: part.radius * scale)
                context.fill(path, with: .color(Color.yb.surfaceRaised))
            }
            // Front: the user's right is on the screen's left. Back: as the user sees themselves from behind.
            let (leftMark, rightMark) = view == .front ? ("R", "L") : ("L", "R")
            let font = Font.system(size: 12 * scale / 2)
            context.draw(
                Text(verbatim: leftMark).font(font).foregroundStyle(Color.yb.textTertiary),
                at: CGPoint(x: 18 * scale, y: 232 * scale)
            )
            context.draw(
                Text(verbatim: rightMark).font(font).foregroundStyle(Color.yb.textTertiary),
                at: CGPoint(x: 104 * scale, y: 232 * scale)
            )
        }
    }

    private struct Part {
        let left: CGFloat
        let top: CGFloat
        let width: CGFloat
        let height: CGFloat
        let radius: CGFloat
    }

    /// From the design's s-injuries SVG (viewBox units); the joint circles come from BodyMap instead.
    private static let parts: [Part] = [
        Part(left: 46, top: 6, width: 28, height: 28, radius: 14), // head
        Part(left: 29, top: 40, width: 18, height: 18, radius: 9),
        Part(left: 73, top: 40, width: 18, height: 18, radius: 9),
        Part(left: 46, top: 42, width: 13, height: 22, radius: 5),
        Part(left: 61, top: 42, width: 13, height: 22, radius: 5),
        Part(left: 47, top: 67, width: 26, height: 34, radius: 6),
        Part(left: 28, top: 61, width: 12, height: 36, radius: 6),
        Part(left: 80, top: 61, width: 12, height: 36, radius: 6),
        Part(left: 25, top: 100, width: 11, height: 38, radius: 5.5),
        Part(left: 84, top: 100, width: 11, height: 38, radius: 5.5),
        Part(left: 46, top: 104, width: 28, height: 17, radius: 6),
        Part(left: 43, top: 124, width: 15, height: 52, radius: 7.5),
        Part(left: 62, top: 124, width: 15, height: 52, radius: 7.5),
        Part(left: 44, top: 196, width: 12, height: 40, radius: 6),
        Part(left: 64, top: 196, width: 12, height: 40, radius: 6),
    ]
}

#Preview("Body map · front · dark") {
    BodyMapView(view: .front, injuries: [InjuryDto(bodyArea: "knee", side: "left", note: nil)]) { _ in }
        .padding()
        .background(Color.yb.background)
        .preferredColorScheme(.dark)
}
