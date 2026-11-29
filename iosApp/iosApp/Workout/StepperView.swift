// The big −/+ stepper of the active set (s-active-session: "− 80 kg +", "− 8 reps +"): 56pt round buttons around a
// numeralXL value. Tapping the value opens the keypad. VoiceOver: the value is one adjustable element (swipe up/down
// steps it), and the two buttons stay separately reachable for Switch Control and E2E.
import SwiftUI

struct StepperView: View {
    /// "80", "8", "0:45"; empty = not set yet (shows "–").
    let value: String
    /// "kg", "reps" (verbatim: the unit symbol comes from shared code).
    let unit: String
    /// What VoiceOver calls it: "Weight", "Reps", "Time".
    let name: LocalizedStringResource
    let ids: StepperIds
    let onStep: (Int) -> Void
    /// Opens the keypad; nil = the value can't be typed (time).
    var onTapValue: (() -> Void)?

    var body: some View {
        HStack(spacing: Tokens.Space.sm) {
            stepButton(systemImage: "minus", label: "Decrease \(name)", steps: -1, id: ids.minus)
            valueView
                .frame(maxWidth: .infinity)
            stepButton(systemImage: "plus", label: "Increase \(name)", steps: 1, id: ids.plus)
        }
    }

    private var valueView: some View {
        Button {
            onTapValue?()
        } label: {
            HStack(alignment: .firstTextBaseline, spacing: Tokens.Space.xs) {
                Text(verbatim: value.isEmpty ? "–" : value)
                    .ybTextStyle(.numeralXL)
                    .foregroundStyle(Color.yb.text)
                    .lineLimit(1)
                    .minimumScaleFactor(Self.minimumScale)
                Text(verbatim: unit)
                    .ybTextStyle(.labelM)
                    .foregroundStyle(Color.yb.textSecondary)
            }
            .frame(maxWidth: .infinity, minHeight: Tokens.Size.stepper)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .disabled(onTapValue == nil)
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(Text(name))
        .accessibilityValue(Text(verbatim: value.isEmpty ? "–" : "\(value) \(unit)"))
        .accessibilityHint(onTapValue == nil ? Text(verbatim: "") : Text("Double-tap to type a value"))
        .accessibilityAdjustableAction { direction in
            switch direction {
            case .increment: onStep(1)
            case .decrement: onStep(-1)
            @unknown default: break
            }
        }
        .accessibilityIdentifier(ids.value)
    }

    private func stepButton(
        systemImage: String,
        label: LocalizedStringResource,
        steps: Int,
        id: String
    ) -> some View {
        Button {
            onStep(steps)
        } label: {
            Image(systemName: systemImage)
                .font(.title3.weight(.semibold))
                .foregroundStyle(Color.yb.text)
                .frame(width: Tokens.Size.stepper, height: Tokens.Size.stepper)
                .background(Color.yb.surfaceRaised, in: Circle())
                .contentShape(Circle())
        }
        .buttonStyle(.plain)
        .accessibilityLabel(Text(label))
        .accessibilityIdentifier(id)
    }

    private static let minimumScale = 0.5
}

/// The E2E ids of one stepper (shared TestIds).
struct StepperIds {
    let minus: String
    let value: String
    let plus: String
}

#Preview("Steppers") {
    VStack(spacing: Tokens.Space.lg) {
        StepperView(
            value: "80",
            unit: "kg",
            name: "Weight",
            ids: StepperIds(minus: "m", value: "v", plus: "p"),
            onStep: { _ in },
            onTapValue: {}
        )
        StepperView(
            value: "",
            unit: "reps",
            name: "Reps",
            ids: StepperIds(minus: "m", value: "v", plus: "p"),
            onStep: { _ in }
        )
    }
    .padding(Tokens.Space.xl)
    .background(Color.yb.background)
}
