// Profile's body-stats editor (a sheet from the Body stats rows; only opened with a current health consent): the
// same weight / height / age boxes and sex choice as s-body-stats, in the user's units, with Cancel and Save. An empty
// box leaves that value as it is: clearing one value comes later (M17); turning off AI use in Privacy & data clears
// them all. Android twin: ui/profile/AccountDetail.kt (BodyStatsDialog).
import Shared
import SwiftUI

struct BodyStatsEditor: View {
    let model: ProfileModel
    @State private var weight = ""
    @State private var height = ""
    @State private var feet = ""
    @State private var inches = ""
    @State private var age = ""
    @State private var sex: String?
    @State private var invalidField: String?
    @State private var noticeSeen = 0

    private var state: ProfileUiState {
        model.state
    }

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: Tokens.Space.lg) {
                    BodyStatsFields(
                        weightUnit: state.weightUnit,
                        heightUnit: state.heightUnit,
                        invalidField: invalidField,
                        weight: $weight,
                        height: $height,
                        feet: $feet,
                        inches: $inches,
                        age: $age
                    ) { Color.clear.frame(maxWidth: .infinity) }
                    FieldLabel(text: "Sex, for the calorie formula")
                    YBSegmented(
                        segments: ProfileTexts.sexes,
                        selection: sex ?? ProfileTexts.skipSex,
                        testId: TestIds.shared.ONBOARDING_SEX,
                        onSelect: { sex = $0 == ProfileTexts.skipSex ? nil : $0 }
                    )
                    if let invalidField {
                        YBBanner(text: ProfileTexts.invalidField(invalidField), tone: .error)
                    }
                    Text("Used only for calorie estimates. An empty box keeps what’s saved.")
                        .ybTextStyle(.caption)
                        .foregroundStyle(Color.yb.textSecondary)
                }
                .padding(Tokens.Space.xl)
                .frame(maxWidth: Tokens.Layout.MaxWidth.form)
                .frame(maxWidth: .infinity)
            }
            .scrollDismissesKeyboard(.interactively)
            .background(Color.yb.background)
            .navigationTitle(Text("Body stats"))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("Cancel") { model.closeSheet() }
                }
                ToolbarItem(placement: .confirmationAction) {
                    Button("Save", action: save)
                        .disabled(state.busy)
                        .accessibilityIdentifier("body_stats_save")
                }
            }
        }
        .tint(Color.yb.text)
        .onAppear(perform: fill)
        .onChange(of: model.noticeCount) { _, count in
            guard count != noticeSeen else { return }
            noticeSeen = count
            if case let .invalid(field) = model.notice {
                invalidField = field
            }
        }
    }

    private func fill() {
        noticeSeen = model.noticeCount
        let text = BodyStatsText(
            weightKg: state.profile.weightKg?.doubleValue,
            heightCm: state.profile.heightCm?.doubleValue,
            age: state.age?.intValue,
            weightUnit: state.weightUnit
        )
        weight = text.weight
        height = text.height
        feet = text.feet
        inches = text.inches
        age = text.age
        sex = state.profile.sex
    }

    private func save() {
        invalidField = nil
        model.saveBodyStats(BodyStatsInput(
            weight: NumberInput.decimal(weight),
            heightCm: NumberInput.whole(height),
            feet: NumberInput.whole(feet),
            inches: NumberInput.whole(inches),
            age: NumberInput.whole(age),
            sex: sex
        ))
    }
}
