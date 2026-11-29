// The onboarding steps with more than one control: s-schedule (days stepper, optional weekdays, session length and
// Rex restating the answer) and s-body-stats (weight, height, age, units, sex; all optional). The number boxes keep
// what the user types; every change goes to the store in kg and cm (OnboardingModel converts with BodyUnits).
// Android twin: ui/onboarding/ScheduleStep.kt + BodyStatsStep.kt.
import Shared
import SwiftUI

struct ScheduleStep: View {
    let model: OnboardingModel

    private var answers: OnboardingAnswers {
        model.state.answers
    }

    var body: some View {
        QuestionHeader(caption: QuestionHeader.question(model.questionNumber), title: "How often can you train?")
            .padding(.bottom, Tokens.Space.xl)
        ScheduleControls(
            daysPerWeek: answers.daysPerWeek?.intValue,
            trainingDays: answers.trainingDays.map(\.intValue),
            sessionMinutes: answers.sessionMinutes?.intValue,
            onDaysPerWeek: { model.setDaysPerWeek($0) },
            onToggleDay: { model.toggleTrainingDay($0) },
            onSessionMinutes: { model.selectSessionMinutes($0) }
        )
        if let line = ProfileTexts.scheduleLine(
            daysPerWeek: answers.daysPerWeek?.intValue,
            sessionMinutes: answers.sessionMinutes?.intValue,
            trainingDays: answers.trainingDays.map(\.intValue)
        ) {
            CompanionLine(text: line).padding(.top, Tokens.Space.xl)
        }
    }
}

/// Days per week, which days, and session length (also Profile › Training).
struct ScheduleControls: View {
    let daysPerWeek: Int?
    let trainingDays: [Int]
    let sessionMinutes: Int?
    let onDaysPerWeek: (Int) -> Void
    let onToggleDay: (Int) -> Void
    let onSessionMinutes: (Int) -> Void

    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            FieldLabel(text: "Days per week")
            YBStepper(
                value: daysPerWeek,
                range: 1 ... 7,
                unit: daysPerWeek == 1 ? "day" : "days",
                decreaseLabel: "Fewer days",
                increaseLabel: "More days",
                testId: TestIds.shared.ONBOARDING_DAYS_STEPPER,
                onChange: onDaysPerWeek
            )
            HStack(spacing: Tokens.Space.xs) {
                FieldLabel(text: "Which days?")
                Text("Optional").ybTextStyle(.bodyM).foregroundStyle(Color.yb.textTertiary)
                    .padding(.bottom, Tokens.Space.sm)
            }
            .padding(.top, Tokens.Space.xl2)
            YBDayToggles(
                selected: trainingDays,
                maxCount: daysPerWeek,
                testId: TestIds.shared.ONBOARDING_DAY_TOGGLE,
                onToggle: onToggleDay
            )
            FieldLabel(text: "Session length").padding(.top, Tokens.Space.xl2)
            YBSegmented(
                segments: ProfileTexts.sessionLengths,
                selection: ProfileTexts.sessionLengthChip(sessionMinutes),
                testId: TestIds.shared.ONBOARDING_LENGTH_CHIP,
                onSelect: onSessionMinutes
            )
            Text("Minutes, warm-up included.")
                .ybTextStyle(.caption)
                .foregroundStyle(Color.yb.textSecondary)
                .padding(.top, Tokens.Space.xs + Tokens.Space.xxs)
        }
    }
}

/// A small label above a control (`t-lab`).
struct FieldLabel: View {
    let text: LocalizedStringResource

    var body: some View {
        Text(text)
            .ybTextStyle(.labelL)
            .foregroundStyle(Color.yb.text)
            .padding(.bottom, Tokens.Space.sm)
            .accessibilityAddTraits(.isHeader)
    }
}

/// Rex restating an answer in plain words (`.companion-line`).
struct CompanionLine: View {
    let text: String

    var body: some View {
        HStack(alignment: .firstTextBaseline, spacing: Tokens.Space.sm) {
            Text(verbatim: "🦖").accessibilityHidden(true)
            (Text("Rex:").bold() + Text(verbatim: " \(text)"))
                .ybTextStyle(.bodyM)
                .foregroundStyle(Color.yb.text)
                .fixedSize(horizontal: false, vertical: true)
        }
        .accessibilityElement(children: .combine)
    }
}

struct BodyStatsStep: View {
    let model: OnboardingModel
    @State private var weight = ""
    @State private var height = ""
    @State private var feet = ""
    @State private var inches = ""
    @State private var age = ""

    private var state: OnboardingUiState {
        model.state
    }

    var body: some View {
        QuestionHeader(
            caption: QuestionHeader.question(model.questionNumber, optional: true),
            title: "Your body stats",
            help: "Used for calorie estimates only. Skip any of them."
        )
        .padding(.bottom, Tokens.Space.xl)
        BodyStatsFields(
            weightUnit: state.weightUnit,
            heightUnit: state.heightUnit,
            invalidField: state.invalidField,
            weight: $weight,
            height: $height,
            feet: $feet,
            inches: $inches,
            age: $age
        ) {
            VStack(alignment: .leading, spacing: Tokens.Space.xs + Tokens.Space.xxs) {
                Text("Units").ybTextStyle(.labelM).foregroundStyle(Color.yb.textSecondary)
                YBSegmented(
                    segments: ProfileTexts.weightUnits,
                    selection: state.weightUnit,
                    height: Tokens.Size.buttonPrimary,
                    testId: TestIds.shared.ACCOUNT_UNITS,
                    onSelect: { model.setWeightUnit($0) }
                )
            }
        }
        FieldLabel(text: "Sex, for the calorie formula").padding(.top, Tokens.Space.lg)
        YBSegmented(
            segments: ProfileTexts.sexes,
            selection: state.answers.sex ?? ProfileTexts.skipSex,
            testId: TestIds.shared.ONBOARDING_SEX,
            onSelect: { model.selectSex($0 == ProfileTexts.skipSex ? nil : $0) }
        )
        Label("Calories = MET × body weight × time, always labelled “estimated”.", systemImage: "info.circle")
            .ybTextStyle(.caption)
            .foregroundStyle(Color.yb.textSecondary)
            .padding(.top, Tokens.Space.lg)
            .onAppear(perform: fillFromAnswers)
            .onChange(of: state.weightUnit) { _, _ in fillFromAnswers() }
            .onChange(of: state.heightUnit) { _, _ in fillFromAnswers() }
            .onChange(of: weight) { _, text in model.setWeight(NumberInput.decimal(text)) }
            .onChange(of: height) { _, text in model.setHeightCm(NumberInput.whole(text)) }
            .onChange(of: feet) { _, _ in sendFeetInches() }
            .onChange(of: inches) { _, _ in sendFeetInches() }
            .onChange(of: age) { _, text in model.setAge(NumberInput.whole(text)) }
    }

    private func sendFeetInches() {
        model.setHeight(feet: NumberInput.whole(feet), inches: NumberInput.whole(inches))
    }

    /// The boxes show the stored answers in the current units (on open, and when the units change).
    private func fillFromAnswers() {
        let fields = BodyStatsText(
            weightKg: state.answers.weightKg?.doubleValue,
            heightCm: state.answers.heightCm?.doubleValue,
            age: state.answers.age?.intValue,
            weightUnit: state.weightUnit
        )
        weight = fields.weight
        height = fields.height
        feet = fields.feet
        inches = fields.inches
        age = fields.age
    }
}

/// The text a body-stats box starts with for a stored value.
struct BodyStatsText: Equatable {
    let weight: String
    let height: String
    let feet: String
    let inches: String
    let age: String

    init(weightKg: Double?, heightCm: Double?, age: Int?, weightUnit: String) {
        weight = weightKg.map { NumberInput.format(BodyUnits.shared.displayWeight(kg: $0, units: weightUnit)) } ?? ""
        height = heightCm.map { String(Int($0.rounded())) } ?? ""
        let feetInches = heightCm.map { BodyUnits.shared.feetInches(cm: $0) }
        feet = feetInches.map { String($0.feet) } ?? ""
        inches = feetInches.map { String($0.inches) } ?? ""
        self.age = age.map(String.init) ?? ""
    }
}

/// Weight + height on one row, age (and an optional control beside it) below: s-body-stats, and Profile's
/// body-stats editor.
struct BodyStatsFields<Accessory: View>: View {
    let weightUnit: String
    let heightUnit: String
    let invalidField: String?
    @Binding var weight: String
    @Binding var height: String
    @Binding var feet: String
    @Binding var inches: String
    @Binding var age: String
    @ViewBuilder var accessory: Accessory

    var body: some View {
        VStack(spacing: Tokens.Space.lg) {
            HStack(alignment: .top, spacing: Tokens.Space.md) {
                YBNumberBox(
                    label: "Weight",
                    text: $weight,
                    unit: weightUnit == Units.shared.LB ? "lb" : "kg",
                    keyboard: .decimalPad,
                    isError: invalidField == "weightKg",
                    testId: TestIds.shared.ONBOARDING_WEIGHT
                )
                if heightUnit == HeightUnits.shared.FT_IN {
                    HStack(spacing: Tokens.Space.sm) {
                        YBNumberBox(
                            label: "Height", text: $feet, unit: "ft", isError: invalidField == "heightCm",
                            testId: TestIds.shared.ONBOARDING_HEIGHT
                        )
                        YBNumberBox(
                            label: "Inches", text: $inches, unit: "in", isError: invalidField == "heightCm",
                            testId: "\(TestIds.shared.ONBOARDING_HEIGHT)_inches"
                        )
                    }
                } else {
                    YBNumberBox(
                        label: "Height", text: $height, unit: "cm", isError: invalidField == "heightCm",
                        testId: TestIds.shared.ONBOARDING_HEIGHT
                    )
                }
            }
            HStack(alignment: .top, spacing: Tokens.Space.md) {
                YBNumberBox(
                    label: "Age", text: $age, unit: "years", isError: invalidField == "birthYear",
                    testId: TestIds.shared.ONBOARDING_AGE
                )
                accessory
            }
        }
    }
}
