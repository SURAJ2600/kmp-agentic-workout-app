// A text field as the design draws it (s-create-account, s-sign-in): the label above the box, a 56pt surfaceRaised
// box with an outlineStrong hairline, a 2pt text-coloured border when focused (error colour on an error) and a
// caption below. `secure` adds a show/hide button (the caller sets .textContentType: password or newPassword). Android
// twin: ui/components/YbTextField.kt.
import SwiftUI

struct YBTextField: View {
    let label: LocalizedStringResource
    @Binding var text: String
    var placeholder: LocalizedStringResource?
    /// The caption below the box; shown in the error colour when `isError`.
    var help: LocalizedStringResource?
    var isError = false
    var secure = false
    var testId: String

    @FocusState private var focused: Bool
    @State private var revealed = false

    var body: some View {
        VStack(alignment: .leading, spacing: Tokens.Space.xs + Tokens.Space.xxs) {
            Text(label)
                .ybTextStyle(.labelM)
                .foregroundStyle(Color.yb.textSecondary)
                .accessibilityHidden(true) // the field itself carries the label
            HStack(spacing: Tokens.Space.sm) {
                input
                    .ybTextStyle(.bodyL)
                    .foregroundStyle(Color.yb.text)
                    .tint(Color.yb.text)
                    .focused($focused)
                    .accessibilityLabel(Text(label))
                    .accessibilityHint(help.map { Text($0) } ?? Text(verbatim: ""))
                    .accessibilityIdentifier(testId)
                if secure {
                    Button {
                        revealed.toggle()
                    } label: {
                        Label(
                            revealed ? "Hide password" : "Show password",
                            systemImage: revealed ? "eye.slash" : "eye"
                        )
                        .labelStyle(.iconOnly)
                        .foregroundStyle(Color.yb.textSecondary)
                        .frame(minWidth: Tokens.Size.touchMin, minHeight: Tokens.Size.touchMin)
                        .contentShape(Rectangle())
                    }
                }
            }
            .padding(.leading, Tokens.Space.lg)
            .padding(.trailing, secure ? 0 : Tokens.Space.lg)
            .frame(minHeight: Tokens.Size.buttonPrimary)
            .background(Color.yb.surfaceRaised, in: RoundedRectangle(cornerRadius: Tokens.Radius.sm))
            .overlay {
                RoundedRectangle(cornerRadius: Tokens.Radius.sm)
                    .strokeBorder(
                        borderColor,
                        lineWidth: focused || isError ? Tokens.Border.strong : Tokens.Border.hairline
                    )
            }
            if let help {
                Text(help)
                    .ybTextStyle(.caption)
                    .foregroundStyle(isError ? Color.yb.error : Color.yb.textTertiary)
                    .accessibilityHidden(true) // read as the field's hint
            }
        }
    }

    @ViewBuilder private var input: some View {
        let prompt = placeholder.map { Text($0).foregroundStyle(Color.yb.textTertiary) }
        if secure, !revealed {
            SecureField(text: $text, prompt: prompt) { Text(label) }
        } else if secure {
            TextField(text: $text, prompt: prompt) { Text(label) }
                .textInputAutocapitalization(.never)
                .autocorrectionDisabled()
        } else {
            TextField(text: $text, prompt: prompt) { Text(label) }
        }
    }

    private var borderColor: Color {
        if isError {
            return Color.yb.error
        }
        return focused ? Color.yb.text : Color.yb.outlineStrong
    }
}

#Preview("Text fields") {
    VStack(spacing: Tokens.Space.lg) {
        YBTextField(label: "Email", text: .constant("sam.lee@mail.com"), testId: "email")
        YBTextField(
            label: "Password", text: .constant("short"), help: "Use at least 8 characters.", isError: true,
            secure: true, testId: "password"
        )
    }
    .padding(Tokens.Space.xl)
    .background(Color.yb.background)
}
