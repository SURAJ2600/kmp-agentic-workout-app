// Text styles from the design tokens (Tokens.Typography). Archivo (bundled, see Info.plist UIAppFonts) for
// headlines and numerals; the system font (SF Pro) for UI text. Every style scales with Dynamic Type.
import SwiftUI

/// A design-token text style plus the system text style it grows with (Dynamic Type). For the UI roles the
/// system style's default size equals the token size, so the system font can be used as-is.
struct YBTextStyle: Sendable {
    let token: YBTypeToken
    let relativeTo: Font.TextStyle

    static let numeralXL = YBTextStyle(token: Tokens.Typography.numeralXL, relativeTo: .largeTitle)
    static let numeralL = YBTextStyle(token: Tokens.Typography.numeralL, relativeTo: .largeTitle)
    static let headlineL = YBTextStyle(token: Tokens.Typography.headlineL, relativeTo: .largeTitle)
    static let headlineM = YBTextStyle(token: Tokens.Typography.headlineM, relativeTo: .title)
    static let titleL = YBTextStyle(token: Tokens.Typography.titleL, relativeTo: .title2)
    static let titleM = YBTextStyle(token: Tokens.Typography.titleM, relativeTo: .headline)
    static let bodyL = YBTextStyle(token: Tokens.Typography.bodyL, relativeTo: .body)
    static let bodyM = YBTextStyle(token: Tokens.Typography.bodyM, relativeTo: .subheadline)
    static let labelL = YBTextStyle(token: Tokens.Typography.labelL, relativeTo: .callout)
    static let labelM = YBTextStyle(token: Tokens.Typography.labelM, relativeTo: .footnote)
    static let caption = YBTextStyle(token: Tokens.Typography.caption, relativeTo: .caption)

    /// The same style at [factor]× its size, still growing with Dynamic Type (the rest countdown is numeralXL × 1.5:
    /// it is read from a bench, not held).
    func scaled(_ factor: CGFloat) -> YBTextStyle {
        YBTextStyle(
            token: YBTypeToken(
                fontFamily: token.fontFamily,
                size: token.size * factor,
                lineHeight: token.lineHeight * factor,
                weight: token.weight,
                width: token.width,
                letterSpacingEm: token.letterSpacingEm,
                tabularNumerals: token.tabularNumerals
            ),
            relativeTo: relativeTo
        )
    }

    /// PostScript name of the bundled Archivo instance, or nil for the system font.
    var archivoFontName: String? {
        guard token.fontFamily.first == "Archivo" else { return nil }
        if token.width == 75 {
            return "ArchivoCondensed-Bold"
        }
        return token.weight >= 700 ? "Archivo-Bold" : "Archivo-SemiBold"
    }

    var font: Font {
        let base: Font = if let name = archivoFontName {
            .custom(name, size: token.size, relativeTo: relativeTo)
        } else {
            .system(relativeTo, weight: Font.Weight(cssWeight: token.weight))
        }
        return token.tabularNumerals ? base.monospacedDigit() : base
    }
}

private extension Font.Weight {
    init(cssWeight: Int) {
        self = switch cssWeight {
        case ..<500: .regular
        case 500 ..< 600: .medium
        case 600 ..< 700: .semibold
        default: .bold
        }
    }
}

extension View {
    /// Font + letter spacing for a design-token text style.
    func ybTextStyle(_ style: YBTextStyle) -> some View {
        font(style.font).tracking(style.token.letterSpacingEm * style.token.size)
    }
}
