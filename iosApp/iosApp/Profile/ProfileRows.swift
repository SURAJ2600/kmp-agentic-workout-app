// The Profile screens' grouped list pieces (design `.list`, `.lrow.s`, `.grp-h`, `.grp-f`): a surface card with
// hairline dividers (ProfileDivider between rows; iOS 17 has no API to add them for us), an optional header above and
// footer below; rows at least 48pt with an optional symbol, the
// value right-aligned in secondary text and a chevron; rows holding a segmented control or a switch.
// Android twin: ui/profile/ProfileRows.kt.
import SwiftUI

struct ProfileGroup<Content: View>: View {
    var header: LocalizedStringResource?
    var footer: LocalizedStringResource?
    @ViewBuilder let content: Content

    var body: some View {
        VStack(alignment: .leading, spacing: Tokens.Space.xs + Tokens.Space.xxs) {
            if let header {
                Text(header)
                    .ybTextStyle(.labelM)
                    .foregroundStyle(Color.yb.textSecondary)
                    .padding(.leading, Tokens.Space.lg)
                    .accessibilityAddTraits(.isHeader)
            }
            VStack(spacing: 0) {
                content
            }
            .background(Color.yb.surface, in: RoundedRectangle(cornerRadius: Tokens.Radius.md))
            if let footer {
                Text(footer)
                    .ybTextStyle(.caption)
                    .foregroundStyle(Color.yb.textTertiary)
                    .padding(.horizontal, Tokens.Space.lg)
            }
        }
    }
}

/// The hairline between two rows of a ProfileGroup.
struct ProfileDivider: View {
    var body: some View {
        Divider().overlay(Color.yb.outline)
    }
}

/// A tappable row: symbol, title, value, chevron. `isSelected` rings it (the open row in a split view).
struct ProfileRow: View {
    var systemImage: String?
    let title: LocalizedStringResource
    let value: String?
    var isSelected = false
    let testId: String
    let action: () -> Void

    var body: some View {
        Button(action: action) {
            HStack(spacing: Tokens.Space.md) {
                if let systemImage {
                    Image(systemName: systemImage)
                        .foregroundStyle(Color.yb.textSecondary)
                        .frame(width: Tokens.Size.icon)
                        .accessibilityHidden(true)
                }
                Text(title).ybTextStyle(.bodyL).foregroundStyle(Color.yb.text)
                Spacer(minLength: Tokens.Space.sm)
                if let value {
                    Text(verbatim: value)
                        .ybTextStyle(.bodyM)
                        .foregroundStyle(Color.yb.textSecondary)
                        .lineLimit(1)
                }
                Image(systemName: "chevron.right")
                    .font(.footnote.weight(.semibold))
                    .foregroundStyle(Color.yb.textTertiary)
                    .accessibilityHidden(true)
            }
            .padding(.horizontal, Tokens.Space.lg)
            .padding(.vertical, Tokens.Space.xs)
            .frame(minHeight: Tokens.Size.touchMin)
            .background(isSelected ? Color.yb.surfaceRaised : Color.clear)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityElement(children: .combine)
        .accessibilityAddTraits(isSelected ? [.isButton, .isSelected] : .isButton)
        .accessibilityIdentifier(testId)
    }
}

/// A title on the left, a segmented control on the right (Units, Appearance).
struct ProfileSegmentRow<Value: Hashable & Sendable>: View {
    let title: LocalizedStringResource
    let segments: [YBSegment<Value>]
    let selection: Value?
    let testId: String
    let onSelect: (Value) -> Void

    var body: some View {
        ViewThatFits(in: .horizontal) {
            HStack(spacing: Tokens.Space.md) {
                titleText
                Spacer(minLength: Tokens.Space.sm)
                control.frame(width: Self.controlWidth(segments.count))
            }
            VStack(alignment: .leading, spacing: Tokens.Space.sm) {
                titleText
                control
            }
        }
        .padding(.horizontal, Tokens.Space.lg)
        .padding(.vertical, Tokens.Space.xs)
        .frame(minHeight: Tokens.Size.touchMin)
    }

    private var titleText: some View {
        Text(title).ybTextStyle(.bodyL).foregroundStyle(Color.yb.text)
    }

    private var control: some View {
        YBSegmented(segments: segments, selection: selection, height: Self.height, testId: testId, onSelect: onSelect)
    }

    /// The design's in-row segmented control: 120pt wide for two segments, 36pt tall (each segment still gets a
    /// 48pt-tall hit area from the row).
    private static var height: CGFloat {
        40
    }

    private static func controlWidth(_ count: Int) -> CGFloat {
        CGFloat(count) * 64
    }
}

/// A title and a line of help on the left, a switch on the right (Privacy › Consent). On = text colour, never orange.
struct ProfileSwitchRow: View {
    let title: LocalizedStringResource
    let help: LocalizedStringResource
    let isOn: Bool
    let testId: String
    let onChange: (Bool) -> Void

    var body: some View {
        Toggle(isOn: Binding(get: { isOn }, set: { onChange($0) })) {
            VStack(alignment: .leading, spacing: Tokens.Space.xxs) {
                Text(title).ybTextStyle(.bodyL).foregroundStyle(Color.yb.text)
                Text(help).ybTextStyle(.caption).foregroundStyle(Color.yb.textSecondary)
            }
        }
        .tint(Color.yb.text)
        .padding(.horizontal, Tokens.Space.lg)
        .padding(.vertical, Tokens.Space.sm)
        .frame(minHeight: Tokens.Size.touchMin)
        .accessibilityIdentifier(testId)
    }
}
