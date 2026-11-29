// One finished workout as a row (Today's History block and the History list): the split roundel, the title and
// "Sat 14 Nov · 32 min", and a chevron. The whole row is one button. Android twin: ui/history/HistoryRow.kt.
import Shared
import SwiftUI

struct HistoryRowView: View {
    let entry: HistoryEntry
    let testId: String
    let onOpen: () -> Void

    var body: some View {
        Button(action: onOpen) {
            HStack(spacing: Tokens.Space.md) {
                SplitRoundel(split: entry.split ?? "", size: Tokens.Size.pictogram)
                VStack(alignment: .leading, spacing: Tokens.Space.xxs) {
                    Text(verbatim: entry.title)
                        .ybTextStyle(.titleM)
                        .foregroundStyle(Color.yb.text)
                        .lineLimit(1)
                        .truncationMode(.tail)
                    Text(verbatim: Self.subtitle(entry))
                        .ybTextStyle(.bodyM)
                        .foregroundStyle(Color.yb.textSecondary)
                }
                Spacer(minLength: Tokens.Space.sm)
                Image(systemName: "chevron.right")
                    .foregroundStyle(Color.yb.textTertiary)
                    .accessibilityHidden(true)
            }
            .padding(.horizontal, Tokens.Space.lg)
            .padding(.vertical, Tokens.Space.md)
            .frame(maxWidth: .infinity, minHeight: Tokens.Size.touchMin, alignment: .leading)
            .background(Color.yb.surface, in: RoundedRectangle(cornerRadius: Tokens.Radius.md))
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityElement(children: .combine)
        .accessibilityIdentifier(testId)
    }

    /// "Sat 14 Nov · 32 min", in the phone's time zone and language.
    static func subtitle(_ entry: HistoryEntry) -> String {
        String(localized: "\(SummaryContent.day(entry.startedAtMs)) · \(Int(entry.durationMinutes)) min")
    }
}

/// The shared `CalendarDay` (plain numbers, the phone's local day) as a Foundation `Date` for formatting.
enum CalendarDays {
    static func date(_ day: CalendarDay) -> Date {
        let parts = DateComponents(year: Int(day.year), month: Int(day.month), day: Int(day.day), hour: noon)
        return Calendar.current.date(from: parts) ?? Date()
    }

    /// "November 2026" for a month header.
    static func month(year: Int32, month: Int32) -> String {
        let parts = DateComponents(year: Int(year), month: Int(month), day: 1, hour: noon)
        let date = Calendar.current.date(from: parts) ?? Date()
        return date.formatted(.dateTime.month(.wide).year())
    }

    /// Noon, so a DST change at midnight can never move the date to the day before.
    private static let noon = 12
}
