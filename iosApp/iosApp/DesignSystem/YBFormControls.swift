// Form controls from the design (onboarding s-goal … s-body-stats, Profile › Account and Training):
//  - YBOptionCard: a radio card (`.radio`), surface; selected = surfaceRaised + 2pt text-coloured ring + filled dot
//  - YBSegmented:  a segmented control (`.seg`), surface track, selected segment surfaceRaised
//  - YBStepper:    − value + with 56pt round buttons (`.stepper`, the same control that logs sets)
//  - YBDayToggles: seven round weekday toggles (`.daychips`), on = text-coloured fill
//  - YBNumberBox:  a 56pt number field with its unit (s-body-stats `.field`)
// All neutral (no orange) with 48pt targets. Android twin: ui/components/YbFormControls.kt.
import SwiftUI

struct YBOptionCard: View {
    let title: LocalizedStringResource
    /// Nil: a title only (M10's report reasons).
    let subtitle: LocalizedStringResource?
    /// Nil: no icon (M10's persona cards).
    let systemImage: String?
    let isSelected: Bool
    let testId: String
    let action: () -> Void

    var body: some View {
        Button(action: action) {
            HStack(spacing: Tokens.Space.md) {
                if let systemImage {
                    Image(systemName: systemImage)
                        .font(.title3)
                        .foregroundStyle(Color.yb.text)
                        .frame(width: Tokens.Size.icon)
                        .accessibilityHidden(true)
                }
                VStack(alignment: .leading, spacing: Tokens.Space.xxs) {
                    Text(title).ybTextStyle(.titleM).foregroundStyle(Color.yb.text)
                    if let subtitle {
                        Text(subtitle).ybTextStyle(.bodyM).foregroundStyle(Color.yb.textSecondary)
                    }
                }
                .frame(maxWidth: .infinity, alignment: .leading)
                Circle()
                    .strokeBorder(
                        isSelected ? Color.yb.text : Color.yb.outlineStrong,
                        lineWidth: isSelected ? Self.dotRing : Tokens.Border.strong
                    )
                    .frame(width: Tokens.Size.icon, height: Tokens.Size.icon)
                    .accessibilityHidden(true)
            }
            .padding(.horizontal, Tokens.Space.lg)
            .padding(.vertical, Tokens.Space.md)
            .frame(maxWidth: .infinity, minHeight: Tokens.Size.setRow)
            .background(
                isSelected ? Color.yb.surfaceRaised : Color.yb.surface,
                in: RoundedRectangle(cornerRadius: Tokens.Radius.md)
            )
            .overlay {
                if isSelected {
                    RoundedRectangle(cornerRadius: Tokens.Radius.md)
                        .strokeBorder(Color.yb.text, lineWidth: Tokens.Border.strong)
                }
            }
            .contentShape(RoundedRectangle(cornerRadius: Tokens.Radius.md))
        }
        .buttonStyle(.plain)
        .accessibilityElement(children: .combine)
        .accessibilityAddTraits(isSelected ? [.isButton, .isSelected] : .isButton)
        .accessibilityIdentifier(testId)
    }

    /// The design's selected dot: a 7pt ring inside the 24pt circle.
    private static let dotRing: CGFloat = 7
}

/// One segment of a YBSegmented.
struct YBSegment<Value: Hashable & Sendable>: Identifiable, Sendable {
    let value: Value
    let title: LocalizedStringResource
    var id: Value {
        value
    }
}

struct YBSegmented<Value: Hashable & Sendable>: View {
    let segments: [YBSegment<Value>]
    let selection: Value?
    var height: CGFloat = Tokens.Size.touchMin
    let testId: String
    let onSelect: (Value) -> Void

    var body: some View {
        HStack(spacing: 0) {
            ForEach(segments) { segment in
                let selected = segment.value == selection
                Button {
                    onSelect(segment.value)
                } label: {
                    Text(segment.title)
                        .ybTextStyle(.labelL)
                        .foregroundStyle(selected ? Color.yb.text : Color.yb.textSecondary)
                        .lineLimit(1)
                        .minimumScaleFactor(Self.minScale)
                        .frame(maxWidth: .infinity, maxHeight: .infinity)
                        .background(
                            selected ? Color.yb.surfaceRaised : Color.clear,
                            in: RoundedRectangle(cornerRadius: Tokens.Radius.sm)
                        )
                        .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
                .accessibilityAddTraits(selected ? [.isButton, .isSelected] : .isButton)
                .accessibilityIdentifier("\(testId)_\(segment.value)")
            }
        }
        .padding(Self.trackInset)
        .frame(minHeight: height)
        .background(Color.yb.surface, in: RoundedRectangle(cornerRadius: Tokens.Radius.sm + Self.trackInset))
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier(testId)
    }

    private static var trackInset: CGFloat {
        3
    }

    private static var minScale: CGFloat {
        0.7
    }
}

struct YBStepper: View {
    /// Nil shows a dash (not answered yet); the first + picks the lowest value, the first − the highest.
    let value: Int?
    let range: ClosedRange<Int>
    let unit: LocalizedStringResource
    let decreaseLabel: LocalizedStringResource
    let increaseLabel: LocalizedStringResource
    let testId: String
    let onChange: (Int) -> Void

    var body: some View {
        HStack(spacing: Tokens.Space.sm) {
            roundButton(systemImage: "minus", label: decreaseLabel, enabled: canDecrease) {
                onChange(value.map { $0 - 1 } ?? range.upperBound)
            }
            HStack(alignment: .firstTextBaseline, spacing: Tokens.Space.xs + Tokens.Space.xxs) {
                Text(value.map { "\($0)" } ?? "–")
                    .ybTextStyle(.numeralL)
                    .foregroundStyle(Color.yb.text)
                Text(unit).ybTextStyle(.bodyM).foregroundStyle(Color.yb.textSecondary)
            }
            .frame(maxWidth: .infinity)
            .accessibilityHidden(true)
            roundButton(systemImage: "plus", label: increaseLabel, enabled: canIncrease) {
                onChange(value.map { $0 + 1 } ?? range.lowerBound)
            }
        }
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(Text(unit))
        .accessibilityValue(value.map { Text("\($0)") } ?? Text("Not set"))
        .accessibilityAdjustableAction { direction in
            switch direction {
            case .increment: onChange(min(value.map { $0 + 1 } ?? range.lowerBound, range.upperBound))
            case .decrement: onChange(max(value.map { $0 - 1 } ?? range.upperBound, range.lowerBound))
            @unknown default: break
            }
        }
        .accessibilityIdentifier(testId)
    }

    private var canDecrease: Bool {
        value.map { $0 > range.lowerBound } ?? true
    }

    private var canIncrease: Bool {
        value.map { $0 < range.upperBound } ?? true
    }

    private func roundButton(
        systemImage: String,
        label: LocalizedStringResource,
        enabled: Bool,
        action: @escaping () -> Void
    ) -> some View {
        Button(action: action) {
            Label { Text(label) } icon: { Image(systemName: systemImage) }
                .labelStyle(.iconOnly)
                .font(.title2)
                .foregroundStyle(Color.yb.text)
                .frame(width: Tokens.Size.stepper, height: Tokens.Size.stepper)
                .background(Color.yb.surfaceRaised, in: Circle())
                .contentShape(Circle())
        }
        .buttonStyle(.plain)
        .disabled(!enabled)
        .opacity(enabled ? 1 : Self.disabledAlpha)
    }

    private static var disabledAlpha: Double {
        0.45
    }
}

struct YBDayToggles: View {
    /// ISO weekdays, 1 = Monday … 7 = Sunday.
    let selected: [Int]
    /// Days not yet picked can't be turned on once this many are (the store ignores them too).
    let maxCount: Int?
    let testId: String
    let onToggle: (Int) -> Void

    var body: some View {
        HStack(spacing: Tokens.Space.xs + Tokens.Space.xxs) {
            ForEach(1 ... 7, id: \.self) { day in
                let isOn = selected.contains(day)
                let full = !isOn && selected.count >= (maxCount ?? 0)
                Button {
                    onToggle(day)
                } label: {
                    Text(Weekday.letter(day))
                        .ybTextStyle(.labelL)
                        .foregroundStyle(isOn ? Color.yb.background : Color.yb.textSecondary)
                        .frame(maxWidth: .infinity, minHeight: Self.chip)
                        .background(isOn ? Color.yb.text : Color.clear, in: Capsule())
                        .overlay {
                            if !isOn {
                                Capsule().strokeBorder(Color.yb.outlineStrong, lineWidth: Tokens.Border.hairline)
                            }
                        }
                        .frame(minHeight: Tokens.Size.touchMin)
                        .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
                .disabled(full)
                .opacity(full ? Self.fullAlpha : 1)
                .accessibilityLabel(Text(Weekday.name(day)))
                .accessibilityAddTraits(isOn ? [.isButton, .isSelected] : .isButton)
                .accessibilityIdentifier("\(testId)_\(day)")
            }
        }
    }

    private static var chip: CGFloat {
        44
    }

    private static var fullAlpha: Double {
        0.45
    }
}

/// Weekday names for ISO days (1 = Monday), in the user's language.
enum Weekday {
    /// "M", "T", … (the calendar's very short symbols).
    static func letter(_ day: Int) -> String {
        symbol(Calendar.current.veryShortStandaloneWeekdaySymbols, day)
    }

    /// "Mon", "Tue", …
    static func short(_ day: Int) -> String {
        symbol(Calendar.current.shortStandaloneWeekdaySymbols, day)
    }

    /// "Monday", …
    static func name(_ day: Int) -> String {
        symbol(Calendar.current.standaloneWeekdaySymbols, day)
    }

    /// Calendar symbols start on Sunday; ISO day 7 is Sunday.
    private static func symbol(_ symbols: [String], _ day: Int) -> String {
        guard (1 ... 7).contains(day), symbols.count == 7 else { return "" }
        return symbols[day % 7]
    }
}

struct YBNumberBox: View {
    let label: LocalizedStringResource
    @Binding var text: String
    let unit: LocalizedStringResource
    var keyboard: UIKeyboardType = .numberPad
    var isError = false
    let testId: String
    @FocusState private var focused: Bool

    var body: some View {
        VStack(alignment: .leading, spacing: Tokens.Space.xs + Tokens.Space.xxs) {
            Text(label)
                .ybTextStyle(.labelM)
                .foregroundStyle(Color.yb.textSecondary)
                .accessibilityHidden(true)
            HStack(alignment: .firstTextBaseline, spacing: Tokens.Space.sm) {
                TextField(text: $text, prompt: Text(verbatim: "–")) { Text(label) }
                    .keyboardType(keyboard)
                    .ybTextStyle(.numeralL)
                    .foregroundStyle(Color.yb.text)
                    .tint(Color.yb.text)
                    .focused($focused)
                    .accessibilityLabel(Text(label))
                    .accessibilityValue(Text(verbatim: text))
                    .accessibilityHint(Text(unit))
                    .accessibilityIdentifier(testId)
                Text(unit).ybTextStyle(.bodyM).foregroundStyle(Color.yb.textSecondary).accessibilityHidden(true)
            }
            .padding(.horizontal, Tokens.Space.lg)
            .frame(minHeight: Tokens.Size.buttonPrimary)
            .background(Color.yb.surfaceRaised, in: RoundedRectangle(cornerRadius: Tokens.Radius.sm))
            .overlay {
                RoundedRectangle(cornerRadius: Tokens.Radius.sm).strokeBorder(
                    isError ? Color.yb.error : (focused ? Color.yb.text : Color.yb.outlineStrong),
                    lineWidth: focused || isError ? Tokens.Border.strong : Tokens.Border.hairline
                )
            }
            .contentShape(Rectangle())
            .onTapGesture { focused = true }
        }
    }
}

/// A number typed in a box: whole numbers, or decimals with "." or ",". Nil for empty or not a number.
enum NumberInput {
    static func decimal(_ text: String) -> Double? {
        Double(text.trimmingCharacters(in: .whitespaces).replacingOccurrences(of: ",", with: "."))
    }

    static func whole(_ text: String) -> Int? {
        Int(text.trimmingCharacters(in: .whitespaces))
    }

    /// 78.0 → "78", 78.5 → "78.5" (one decimal at most).
    static func format(_ value: Double) -> String {
        value == value.rounded() ? String(Int(value)) : String(format: "%.1f", value)
    }
}

#Preview("Form controls") {
    ScrollView {
        VStack(spacing: Tokens.Space.lg) {
            YBOptionCard(
                title: "Build muscle", subtitle: "Hypertrophy, 8–12 reps", systemImage: "dumbbell",
                isSelected: true, testId: "a"
            ) {}
            YBOptionCard(
                title: "Lose fat", subtitle: "Keep muscle, add conditioning", systemImage: "flame",
                isSelected: false, testId: "b"
            ) {}
            YBStepper(
                value: 4, range: 1 ... 7, unit: "days", decreaseLabel: "Fewer days",
                increaseLabel: "More days", testId: "s"
            ) { _ in }
            YBDayToggles(selected: [1, 3, 5, 6], maxCount: 4, testId: "d") { _ in }
            YBSegmented(
                segments: [YBSegment(value: 30, title: "30"), YBSegment(value: 60, title: "60")],
                selection: 60, testId: "g"
            ) { _ in }
            YBNumberBox(label: "Weight", text: .constant("78"), unit: "kg", testId: "w")
        }
        .padding(Tokens.Space.xl)
    }
    .background(Color.yb.background)
}
