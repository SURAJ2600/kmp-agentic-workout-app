// The last 7 days on Today (s-today "week"): one cell per local day, oldest first, today last and outlined. A day
// with a workout is tinted in its split's hue with the split's pictogram; a rest day shows a small dot. VoiceOver reads
// each cell as "Tuesday 10, pull workout" (colour never carries the meaning alone). Android twin:
// ui/today/WeekStrip.kt.
import Shared
import SwiftUI

struct WeekStripView: View {
    let days: [StripDay]

    var body: some View {
        HStack(spacing: Tokens.Space.xs) {
            ForEach(days, id: \.self) { day in
                StripCell(day: day)
            }
        }
    }
}

private struct StripCell: View {
    let day: StripDay

    var body: some View {
        let hue = day.sessions > 0 ? SplitArt.color(day.split) ?? Color.yb.textSecondary : nil
        VStack(spacing: Tokens.Space.xs) {
            Text(verbatim: CalendarDays.date(day.day).formatted(.dateTime.weekday(.abbreviated)))
                .ybTextStyle(.caption)
                .foregroundStyle(Color.yb.textTertiary)
                .lineLimit(1)
                .minimumScaleFactor(Self.minimumScale)
            Text(verbatim: "\(day.day.day)")
                .ybTextStyle(.labelL)
                .monospacedDigit()
                .foregroundStyle(Color.yb.text)
            slot(hue: hue)
                .frame(width: Self.slot, height: Self.slot)
        }
        .padding(.vertical, Tokens.Space.sm)
        .frame(maxWidth: .infinity)
        .background(
            hue.map { $0.opacity(Tokens.Color.Split.tintAlpha) } ?? Color.yb.surface,
            in: RoundedRectangle(cornerRadius: Tokens.Radius.sm)
        )
        .background(Color.yb.surface, in: RoundedRectangle(cornerRadius: Tokens.Radius.sm))
        .overlay {
            if day.isToday {
                RoundedRectangle(cornerRadius: Tokens.Radius.sm)
                    .strokeBorder(Color.yb.text, lineWidth: Tokens.Border.strong)
            }
        }
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(Text(Self.label(day)))
    }

    @ViewBuilder private func slot(hue: Color?) -> some View {
        if let hue {
            Image(systemName: SplitArt.symbol(day.split) ?? "figure.mixed.cardio")
                .font(.system(size: Self.symbol))
                .foregroundStyle(hue)
        } else {
            Circle()
                .fill(Color.yb.outlineStrong)
                .frame(width: Self.restDot, height: Self.restDot)
        }
    }

    /// "Tuesday 10, pull workout" / "Wednesday 11, workout" (no clear split) / "Thursday 12, rest".
    static func label(_ day: StripDay) -> String {
        let weekday = CalendarDays.date(day.day).formatted(.dateTime.weekday(.wide))
        let number = Int(day.day.day)
        guard day.sessions > 0 else {
            return String(localized: "\(weekday) \(number), rest")
        }
        if let split = SplitNames.name(day.split) {
            return String(localized: "\(weekday) \(number), \(split) workout")
        }
        return String(localized: "\(weekday) \(number), workout")
    }

    private static let minimumScale = 0.7
    private static let slot: CGFloat = 28
    private static let symbol: CGFloat = 18
    private static let restDot: CGFloat = 6
}

/// The split as words for VoiceOver ("pull"); nil for an unknown split.
enum SplitNames {
    static func name(_ split: String?) -> String? {
        switch split {
        case "push": String(localized: "push")
        case "pull": String(localized: "pull")
        case "legs": String(localized: "legs")
        case "core": String(localized: "core")
        case "cardio": String(localized: "cardio")
        case "upper": String(localized: "upper body")
        case "lower": String(localized: "lower body")
        case "full_body": String(localized: "full body")
        default: nil
        }
    }
}

#if DEBUG
    #Preview("Week strip · dark") {
        WeekStripView(days: TodayPreviewData.week())
            .padding()
            .background(Color.yb.background)
            .preferredColorScheme(.dark)
    }
#endif
