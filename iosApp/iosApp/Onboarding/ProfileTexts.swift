// What the onboarding questions and the Profile screens show for the shared values (ProfileRules ids such as
// "build_muscle", "knee" + "left", 75 minutes): titles, subtitles, symbols and one-line summaries. Kept apart from the
// views so tests can check the texts. SF Symbols are an intentional difference from the design's Material Symbols.
// Android twin: ui/onboarding/OnboardingTexts.kt.
import Foundation
import Shared

/// One answer of a single-choice question (s-goal, s-experience, s-location).
struct ProfileOption: Identifiable {
    let value: String
    let title: LocalizedStringResource
    let subtitle: LocalizedStringResource
    let systemImage: String
    var id: String {
        value
    }
}

enum ProfileTexts {
    static let goals: [ProfileOption] = [
        ProfileOption(
            value: "build_muscle", title: "Build muscle", subtitle: "Hypertrophy, 8–12 reps", systemImage: "dumbbell"
        ),
        ProfileOption(
            value: "lose_fat", title: "Lose fat", subtitle: "Keep muscle, add conditioning", systemImage: "flame"
        ),
        ProfileOption(
            value: "get_stronger", title: "Get stronger", subtitle: "Heavier, fewer reps",
            systemImage: "chart.line.uptrend.xyaxis"
        ),
        ProfileOption(
            value: "general_fitness", title: "General fitness", subtitle: "Feel better, move well",
            systemImage: "figure.run"
        ),
    ]

    static let experiences: [ProfileOption] = [
        ProfileOption(value: "new", title: "New to it", subtitle: "Form cues on every exercise", systemImage: "leaf"),
        ProfileOption(
            value: "under_1y", title: "Under a year", subtitle: "Simple full-body plans", systemImage: "arrow.right"
        ),
        ProfileOption(
            value: "1_3y", title: "1–3 years", subtitle: "Splits like push, pull, legs", systemImage: "stairs"
        ),
        ProfileOption(
            value: "over_3y", title: "3+ years", subtitle: "Heavier work, smarter progressions",
            systemImage: "medal"
        ),
    ]

    static let locations: [ProfileOption] = [
        ProfileOption(
            value: "full_gym", title: "Full gym", subtitle: "Barbells, machines, cables", systemImage: "dumbbell"
        ),
        ProfileOption(
            value: "home_dumbbells", title: "Home with dumbbells", subtitle: "Dumbbells and a bench",
            systemImage: "house"
        ),
        ProfileOption(
            value: "bodyweight", title: "Bodyweight only", subtitle: "Floor, maybe a pull-up bar",
            systemImage: "figure.mind.and.body"
        ),
    ]

    static func title(of value: String?, in options: [ProfileOption]) -> LocalizedStringResource? {
        options.first { $0.value == value }?.title
    }

    // MARK: - Session length

    /// The chips: 30, 45, 60, 75+ (75 stands for 75 and more).
    static let sessionLengths: [YBSegment<Int>] = ProfileRules.shared.sessionLengthChips.map { chip in
        let minutes = chip.intValue
        return YBSegment(
            value: minutes,
            title: minutes == Int(ProfileRules.shared.OPEN_ENDED_MINUTES) ? "\(minutes)+" : "\(minutes)"
        )
    }

    /// The chip to highlight for a stored length (e.g. 50 → 45, 90 → 75+).
    static func sessionLengthChip(_ minutes: Int?) -> Int? {
        ProfileRules.shared.sessionLengthChip(minutes: minutes.map { KotlinInt(value: Int32($0)) })?.intValue
    }

    // MARK: - Schedule summary (the Rex line on s-schedule, the Training days row)

    /// "4 sessions of about 60 minutes. Rest days land on Tue, Thu and Sun." Nil until days and length are answered.
    static func scheduleLine(daysPerWeek: Int?, sessionMinutes: Int?, trainingDays: [Int]) -> String? {
        guard let daysPerWeek, let sessionMinutes else { return nil }
        let length = sessionMinutes >= Int(ProfileRules.shared.OPEN_ENDED_MINUTES)
            ? String(localized: "\(Int(ProfileRules.shared.OPEN_ENDED_MINUTES)) minutes or more")
            : String(localized: "about \(sessionMinutes) minutes")
        var line = String(localized: "\(daysPerWeek) sessions of \(length).")
        if trainingDays.count == daysPerWeek, daysPerWeek < 7 {
            let rest = (1 ... 7).filter { !trainingDays.contains($0) }.map(Weekday.short)
            let list = ListFormatter.localizedString(byJoining: rest)
            line += " " + String(localized: "Rest days land on \(list).")
        }
        return line
    }

    /// The Training days row: "M W F S", or "4 days a week" without chosen days, or "Not set".
    static func trainingDays(daysPerWeek: Int?, trainingDays: [Int]) -> String {
        if !trainingDays.isEmpty {
            return trainingDays.sorted().map(Weekday.letter).joined(separator: " ")
        }
        guard let daysPerWeek else { return String(localized: "Not set") }
        return String(localized: "\(daysPerWeek) days a week")
    }

    // MARK: - Body areas (s-injuries)

    /// "Left knee", "Shoulder, both sides", "Lower back", "Other" (as on Android).
    static func injuryName(bodyArea: String, side: String?) -> String {
        let area = areaName(bodyArea)
        switch side {
        case ProfileRules.shared.SIDE_LEFT: return String(localized: "Left \(area)")
        case ProfileRules.shared.SIDE_RIGHT: return String(localized: "Right \(area)")
        case ProfileRules.shared.SIDE_BOTH: return String(localized: "\(capitalised(area)), both sides")
        default: return capitalised(area)
        }
    }

    private static func areaName(_ bodyArea: String) -> String {
        switch bodyArea {
        case "neck": String(localized: "neck")
        case "shoulder": String(localized: "shoulder")
        case "elbow": String(localized: "elbow")
        case "wrist": String(localized: "wrist")
        case "upper_back": String(localized: "upper back")
        case "lower_back": String(localized: "lower back")
        case "hip": String(localized: "hip")
        case "knee": String(localized: "knee")
        case "ankle": String(localized: "ankle")
        default: String(localized: "other")
        }
    }

    private static func capitalised(_ text: String) -> String {
        text.prefix(1).uppercased() + text.dropFirst()
    }

    // MARK: - Body stats

    static let sexes: [YBSegment<String>] = [
        YBSegment(value: "female", title: "Female"),
        YBSegment(value: "male", title: "Male"),
        YBSegment(value: skipSex, title: "Skip"),
    ]

    /// The "Skip" segment: no answer (null).
    static let skipSex = "skip"

    static let weightUnits: [YBSegment<String>] = [
        YBSegment(value: Units.shared.KG, title: "kg"),
        YBSegment(value: Units.shared.LB, title: "lb"),
    ]

    static let heightUnits: [YBSegment<String>] = [
        YBSegment(value: HeightUnits.shared.CM, title: "cm"),
        YBSegment(value: HeightUnits.shared.FT_IN, title: "ft in"),
    ]

    /// "78 kg", "172 lb".
    static func weight(_ weightKg: Double?, units: String) -> String? {
        guard let weightKg else { return nil }
        let value = NumberInput.format(BodyUnits.shared.displayWeight(kg: weightKg, units: units))
        return "\(value) \(units == Units.shared.LB ? "lb" : "kg")"
    }

    /// "180 cm", "5′11″".
    static func height(_ heightCm: Double?, unit: String) -> String? {
        guard let heightCm else { return nil }
        if unit == HeightUnits.shared.FT_IN {
            let feetInches = BodyUnits.shared.feetInches(cm: heightCm)
            return "\(feetInches.feet)′\(feetInches.inches)″"
        }
        return "\(Int(heightCm.rounded())) cm"
    }

    static func sex(_ value: String?) -> String? {
        switch value {
        case "female": String(localized: "Female")
        case "male": String(localized: "Male")
        case "other": String(localized: "Other")
        case "undisclosed": String(localized: "Prefer not to say")
        default: nil
        }
    }

    /// The field ProfileRules refused, as the user knows it.
    static func invalidField(_ field: String) -> LocalizedStringResource {
        switch field {
        case "heightCm": "Check your height: 50–260 cm."
        case "weightKg": "Check your weight: 20–400 kg."
        case "birthYear": "Check your age: you need to be 16 or older."
        case "trainingDays": "Pick as many training days as days per week, or none."
        case "injuries": "Check the injuries: up to 10 areas, notes up to 300 characters."
        default: "Something in your answers isn’t allowed. Check them and try again."
        }
    }
}
