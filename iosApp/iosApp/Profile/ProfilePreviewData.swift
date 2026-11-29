// Fixed data for the onboarding, health-consent and Profile previews (never starts Koin or hits the network).
import Shared
import SwiftUI

#if DEBUG
    @MainActor
    final class PreviewProfileSource: ProfileSource {
        let currentState: ProfileUiState
        init(_ state: ProfileUiState) {
            currentState = state
        }

        func observeStates(_: (ProfileUiState) -> Void) async {}
        func observeEvents(_: (ProfileEvent) -> Void) async {}
        func onWeightUnitChange(units _: String) {}
        func onHeightUnitChange(unit _: String) {}
        func onBodyStatsOpened() {}
        func saveTraining(training _: TrainingSettings) {}
        func saveBodyStats(heightCm _: KotlinDouble?, weightKg _: KotlinDouble?, age _: KotlinInt?, sex _: String?) {}
        func withdrawHealthConsent() {}
        func refreshMemory() {}
        func refreshCoach() {}
        func onShown() {}
        func close() {}
    }

    @MainActor
    final class PreviewHealthConsentSource: HealthConsentSource {
        let currentState: HealthConsentUiState
        init(_ state: HealthConsentUiState) {
            currentState = state
        }

        func observeStates(_: (HealthConsentUiState) -> Void) async {}
        func observeAnswers(_: (Bool) -> Void) async {}
        func onAgeConfirmedChange(checked _: Bool) {}
        func agree() {}
        func notNow() {}
        func close() {}
    }

    @MainActor
    final class PreviewOnboardingSource: OnboardingSource {
        let currentState: OnboardingUiState
        init(_ state: OnboardingUiState) {
            currentState = state
        }

        func observeStates(_: (OnboardingUiState) -> Void) async {}
        func observeFinished(_: () -> Void) async {}
        func onGoalSelected(goal _: String) {}
        func onExperienceSelected(experience _: String) {}
        func onDaysPerWeekChange(days _: Int32) {}
        func onTrainingDayToggle(day _: Int32) {}
        func onSessionMinutesSelected(minutes _: Int32) {}
        func onLocationSelected(locationType _: String) {}
        func onInjuryToggle(bodyArea _: String, side _: String?) {}
        func onInjuryNoteChange(bodyArea _: String, note _: String) {}
        func onHeightChange(heightCm _: KotlinDouble?) {}
        func onWeightChange(weightKg _: KotlinDouble?) {}
        func onAgeChange(age _: KotlinInt?) {}
        func onSexSelected(sex _: String?) {}
        func next() {}
        func skip() {}
        func back() {}
        func onHealthConsentAnswered(agreed _: Bool) {}
        func close() {}
    }

    extension HealthConsentModel {
        static func preview(showAgeCheck: Bool = true, isReconsent: Bool = false) -> HealthConsentModel {
            HealthConsentModel(store: PreviewHealthConsentSource(HealthConsentUiState(
                showAgeCheck: showAgeCheck, ageConfirmed: false, isReconsent: isReconsent, busy: false
            )))
        }
    }

    extension ProfileModel {
        static func preview(consent: HealthConsentState = .granted) -> ProfileModel {
            let profile = ProfileDto(
                goal: "build_muscle", experience: "1_3y", daysPerWeek: 4, sessionMinutes: 60,
                locationType: "full_gym", trainingDays: [1, 3, 5, 6], heightCm: 180, weightKg: 78, birthYear: 1997,
                sex: "male", onboardingCompletedAt: nil, injuries: nil
            )
            let state = ProfileUiState(
                profile: profile, age: 29, weightUnit: Units.shared.KG, heightUnit: HeightUnits.shared.CM,
                healthConsent: consent, busy: false,
                memoryRow: ProfileMemoryRow(show: true, value: MemoryText.shared.itemCount(n: 8)), coachName: "Rex",
                coachRow: ProfileCoachRow(
                    show: true,
                    value: CompanionText.shared.coachRowValue(emoji: "🦖", name: "Rex", styleName: "Friend")
                )
            )
            return ProfileModel(store: PreviewProfileSource(state), makeHealthConsent: { .preview() })
        }
    }

    extension OnboardingModel {
        static func preview(_ step: OnboardingStep, answers: OnboardingAnswers = .preview) -> OnboardingModel {
            OnboardingModel(
                store: PreviewOnboardingSource(OnboardingUiState(
                    step: step, answers: answers, weightUnit: Units.shared.KG, heightUnit: HeightUnits.shared.CM,
                    busy: false, invalidField: nil
                )),
                makeHealthConsent: { .preview() },
                setWeightUnit: { _ in }
            )
        }
    }

    extension OnboardingAnswers {
        static var preview: OnboardingAnswers {
            OnboardingAnswers(
                goal: "build_muscle", experience: "1_3y", daysPerWeek: 4, trainingDays: [1, 3, 5, 6],
                sessionMinutes: 60, locationType: "full_gym",
                injuries: [InjuryDto(bodyArea: "knee", side: "left", note: nil)],
                heightCm: 180, weightKg: 78, age: 29, sex: "male"
            )
        }
    }

    #Preview("Goal · dark") {
        OnboardingView(model: .preview(.goal)).preferredColorScheme(.dark)
    }

    #Preview("Schedule · light") {
        OnboardingView(model: .preview(.schedule)).preferredColorScheme(.light)
    }

    #Preview("Injuries · dark") {
        OnboardingView(model: .preview(.injuries)).preferredColorScheme(.dark)
    }

    #Preview("Body stats · large type") {
        OnboardingView(model: .preview(.bodyStats)).environment(\.dynamicTypeSize, .accessibility3)
    }

    #Preview("Health consent · dark") {
        HealthConsentView(model: .preview(), onBack: {}).preferredColorScheme(.dark)
    }

    #Preview("Re-consent · light") {
        HealthConsentView(model: .preview(showAgeCheck: false, isReconsent: true), onBack: {})
            .preferredColorScheme(.light)
    }
#endif
