// One 64pt row of the set table (s-active-session): number, last session's same set, weight and reps (or time), and
// the check. Done = a filled orange check (the one accent, plus the icon, so colour never carries it alone); the
// current set gets the strong border. Long-press for "Remove set". Android twin: ui/workout/SetRow.kt.
import Shared
import SwiftUI

struct SetRowView: View {
    let row: SetRow
    let isCurrent: Bool
    let timeBased: Bool
    let onToggle: () -> Void
    let onRemove: () -> Void

    var body: some View {
        HStack(spacing: Tokens.Space.sm) {
            info
            checkButton
        }
        .padding(.leading, Tokens.Space.md)
        .padding(.trailing, Tokens.Space.xs)
        .frame(minHeight: Tokens.Size.setRow)
        .background(Color.yb.surface, in: shape)
        .overlay {
            if isCurrent {
                shape.strokeBorder(Color.yb.outlineStrong, lineWidth: Tokens.Border.strong)
            }
        }
        .contextMenu {
            Button("Remove set", systemImage: "trash", role: .destructive, action: onRemove)
        }
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier(TestIds.shared.SESSION_SET_ROW)
    }

    private var shape: RoundedRectangle {
        RoundedRectangle(cornerRadius: Tokens.Radius.sm)
    }

    private var info: some View {
        HStack(spacing: Tokens.Space.sm) {
            Text(verbatim: "\(row.number)")
                .ybTextStyle(.labelL)
                .foregroundStyle(Color.yb.textSecondary)
                .frame(width: SetTableLayout.number, alignment: .leading)
            Text(verbatim: row.previous ?? "–")
                .ybTextStyle(.bodyM)
                .foregroundStyle(Color.yb.textTertiary)
                .frame(maxWidth: .infinity, alignment: .leading)
            if timeBased {
                value(row.duration).frame(width: SetTableLayout.value * 2 + Tokens.Space.sm, alignment: .trailing)
            } else {
                value(row.weight).frame(width: SetTableLayout.value, alignment: .trailing)
                value(row.repsText).frame(width: SetTableLayout.value, alignment: .trailing)
            }
            if row.isPr {
                Text("PR")
                    .ybTextStyle(.labelM)
                    .foregroundStyle(Color.yb.accentInk)
            }
        }
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(Text(accessibilityText))
        .accessibilityValue(row.completed ? Text("Done") : Text("Not done"))
    }

    private func value(_ text: String) -> some View {
        Text(verbatim: text.isEmpty ? "–" : text)
            .ybTextStyle(.titleM)
            .monospacedDigit()
            .foregroundStyle(row.completed ? Color.yb.text : Color.yb.textSecondary)
    }

    private var checkButton: some View {
        Button(action: onToggle) {
            Image(systemName: row.completed ? "checkmark.circle.fill" : "circle")
                .font(.title2)
                .symbolRenderingMode(.palette)
                .foregroundStyle(
                    row.completed ? Color.yb.onAccent : Color.yb.outlineStrong,
                    row.completed ? Color.yb.accent : Color.yb.outlineStrong
                )
                .frame(width: Tokens.Size.touchMin, height: Tokens.Size.touchMin)
                .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityLabel(row.completed ? Text("Undo set \(row.number)") : Text("Complete set \(row.number)"))
        .accessibilityIdentifier(TestIds.shared.SESSION_SET_CHECK)
    }

    /// "Set 3, 80 × 8, previous 77.5 × 7, personal record".
    private var accessibilityText: String {
        let weight = row.weight.isEmpty ? "–" : row.weight
        let reps = row.repsText.isEmpty ? "–" : row.repsText
        let done = timeBased ? row.duration : "\(weight) × \(reps)"
        var parts = [String(localized: "Set \(row.number)"), done]
        if let previous = row.previous {
            parts.append(String(localized: "previous \(previous)"))
        }
        if row.isPr {
            parts.append(String(localized: "personal record"))
        }
        return parts.joined(separator: ", ")
    }
}

/// Column widths shared by the table header and the rows, so they line up.
enum SetTableLayout {
    static let number: CGFloat = 28
    static let value: CGFloat = 56
}

/// "Set · Previous · kg · Reps" over the rows.
struct SetTableHeader: View {
    let unit: String
    let timeBased: Bool

    var body: some View {
        HStack(spacing: Tokens.Space.sm) {
            Text("Set").frame(width: SetTableLayout.number, alignment: .leading)
            Text("Previous").frame(maxWidth: .infinity, alignment: .leading)
            if timeBased {
                Text("Time").frame(width: SetTableLayout.value * 2 + Tokens.Space.sm, alignment: .trailing)
            } else {
                Text(verbatim: unit).frame(width: SetTableLayout.value, alignment: .trailing)
                Text("Reps").frame(width: SetTableLayout.value, alignment: .trailing)
            }
            Color.clear.frame(width: Tokens.Size.touchMin, height: 1)
        }
        .ybTextStyle(.caption)
        .foregroundStyle(Color.yb.textTertiary)
        .padding(.leading, Tokens.Space.md)
        .padding(.trailing, Tokens.Space.xs)
        .accessibilityHidden(true) // each row reads its own values
    }
}
