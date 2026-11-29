// `Color.yb.text` etc.: the theme colours (YBColors is generated into Tokens.generated.swift from
// docs/design/tokens.json; each colour has a light and a dark value, so it follows the system appearance).
// Never use hard-coded colours.
import SwiftUI

extension Color {
    // swiftlint:disable:next identifier_name - short on purpose: `Color.yb.text` mirrors Android's YbTheme names
    static let yb = YBColors()
}
