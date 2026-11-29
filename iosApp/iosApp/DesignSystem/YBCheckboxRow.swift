// A checkbox with its label (s-create-account `.checkrow`), at least 48pt tall. The square is the toggle (it carries
// the E2E id and reads as one toggle in VoiceOver); tapping the label toggles too. A label may contain links
// (Terms, Privacy Policy): tapping a link opens it, and VoiceOver reaches the links on the label.
// Android twin: ui/components/YbCheckboxRow.kt.
import SwiftUI

struct YBCheckboxRow: View {
    let isOn: Bool
    let label: AttributedString
    let testId: String
    let onToggle: (Bool) -> Void

    var body: some View {
        HStack(alignment: .center, spacing: Tokens.Space.sm) {
            Button {
                onToggle(!isOn)
            } label: {
                Image(systemName: isOn ? "checkmark.square.fill" : "square")
                    .font(.title2)
                    .foregroundStyle(isOn ? Color.yb.text : Color.yb.outlineStrong)
                    .frame(minWidth: Tokens.Size.touchMin, minHeight: Tokens.Size.touchMin)
                    .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .accessibilityLabel(Text(String(label.characters)))
            .accessibilityAddTraits(.isToggle)
            .accessibilityValue(isOn ? Text("On") : Text("Off"))
            .accessibilityIdentifier(testId)

            Text(label)
                .ybTextStyle(.bodyL)
                .foregroundStyle(Color.yb.text)
                .tint(Color.yb.text)
                .frame(maxWidth: .infinity, alignment: .leading)
                .contentShape(Rectangle())
                .onTapGesture { onToggle(!isOn) }
                // Without links the square already says everything; with links VoiceOver needs the label to reach them.
                .accessibilityHidden(!Self.hasLinks(label))
        }
        .frame(minHeight: Tokens.Size.touchMin)
    }

    static func hasLinks(_ text: AttributedString) -> Bool {
        text.runs.contains { $0.link != nil }
    }
}

#Preview("Checkbox rows") {
    VStack {
        YBCheckboxRow(isOn: true, label: AttributedString("I’m 16 or older"), testId: "age") { _ in }
        YBCheckboxRow(
            isOn: false,
            label: AttributedString("Send me training tips and product news"),
            testId: "m"
        ) { _ in
        }
    }
    .padding(Tokens.Space.xl)
    .background(Color.yb.background)
}
