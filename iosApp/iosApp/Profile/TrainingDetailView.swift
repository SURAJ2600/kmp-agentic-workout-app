// Profile › Training (opened from the "Training days" row, an approved design delta: s-profile shows the row, the
// editor reuses the onboarding controls): goal, experience, days per week with optional weekdays, session length and
// where you train, then Save. Edits stay on this screen until Save; the store saves only what changed fields carry.
// Android twin: ui/profile/TrainingDetail.kt.
import Shared
import SwiftUI

/// The editor's answers (plain Swift values; turned into the shared TrainingSettings on Save).
struct TrainingDraft: Equatable {
    var goal: String?
    var experience: String?
    var daysPerWeek: Int?
    var trainingDays: [Int] = []
    var sessionMinutes: Int?
    var locationType: String?

    init(profile: ProfileDto) {
        goal = profile.goal
        experience = profile.experience
        daysPerWeek = profile.daysPerWeek?.intValue
        trainingDays = (profile.trainingDays ?? []).map(\.intValue).sorted()
        sessionMinutes = profile.sessionMinutes?.intValue
        locationType = profile.locationType
    }

    /// Weekdays are optional, but once picked there must be as many as days per week (ProfileRules).
    var isValid: Bool {
        trainingDays.isEmpty || trainingDays.count == daysPerWeek
    }

    mutating func setDaysPerWeek(_ days: Int) {
        daysPerWeek = days
        trainingDays = Array(trainingDays.prefix(days))
    }

    mutating func toggleDay(_ day: Int) {
        if let index = trainingDays.firstIndex(of: day) {
            trainingDays.remove(at: index)
        } else if trainingDays.count < (daysPerWeek ?? 0) {
            trainingDays = (trainingDays + [day]).sorted()
        }
    }

    /// No weekdays picked is sent as an empty list: ProfileRules reads it as "clear them" (the server stores NULL).
    var settings: TrainingSettings {
        TrainingSettings(
            goal: goal,
            experience: experience,
            daysPerWeek: daysPerWeek.map { KotlinInt(value: Int32($0)) },
            sessionMinutes: sessionMinutes.map { KotlinInt(value: Int32($0)) },
            trainingDays: trainingDays.map { KotlinInt(value: Int32($0)) },
            locationType: locationType
        )
    }
}

struct TrainingDetailView: View {
    let model: ProfileModel
    @State private var draft: TrainingDraft?
    @State private var message: ProfileNotice?
    @State private var noticeSeen = 0

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: Tokens.Space.xl2) {
                if let draft {
                    form(draft)
                }
            }
            .padding(.horizontal, Tokens.Space.xl)
            .padding(.vertical, Tokens.Space.lg)
            .frame(maxWidth: Tokens.Layout.MaxWidth.form, alignment: .leading)
            .frame(maxWidth: .infinity)
        }
        .scrollDismissesKeyboard(.interactively)
        .safeAreaInset(edge: .bottom) { saveBar }
        .background(Color.yb.background)
        .navigationTitle(Text("Training"))
        .navigationBarTitleDisplayMode(.inline)
        .onAppear {
            if draft == nil {
                draft = TrainingDraft(profile: model.state.profile)
            }
            noticeSeen = model.noticeCount
        }
        .onChange(of: model.noticeCount) { _, count in
            guard count != noticeSeen else { return }
            noticeSeen = count
            message = model.notice
        }
    }

    @ViewBuilder
    private func form(_ draft: TrainingDraft) -> some View {
        section("Main goal") {
            OptionList(options: ProfileTexts.goals, selected: draft.goal) { value in edit { $0.goal = value } }
        }
        section("Lifting for") {
            OptionList(options: ProfileTexts.experiences, selected: draft.experience) { value in
                edit { $0.experience = value }
            }
        }
        ScheduleControls(
            daysPerWeek: draft.daysPerWeek,
            trainingDays: draft.trainingDays,
            sessionMinutes: draft.sessionMinutes,
            onDaysPerWeek: { days in edit { $0.setDaysPerWeek(days) } },
            onToggleDay: { day in edit { $0.toggleDay(day) } },
            onSessionMinutes: { minutes in edit { $0.sessionMinutes = minutes } }
        )
        section("Where you train") {
            OptionList(options: ProfileTexts.locations, selected: draft.locationType) { value in
                edit { $0.locationType = value }
            }
        }
    }

    private func section(_ title: LocalizedStringResource, @ViewBuilder content: () -> some View) -> some View {
        VStack(alignment: .leading, spacing: 0) {
            FieldLabel(text: title)
            content()
        }
    }

    private var saveBar: some View {
        VStack(spacing: Tokens.Space.sm) {
            switch message {
            case .saved: YBBanner(text: "Saved.", systemImage: "checkmark.circle")
            case let .invalid(field): YBBanner(text: ProfileTexts.invalidField(field), tone: .error)
            case .withdrawn, nil: EmptyView()
            }
            Button {
                if let draft {
                    model.saveTraining(draft.settings)
                }
            } label: {
                YBButtonLabel(title: "Save", busy: model.state.busy)
            }
            .buttonStyle(YBButtonStyle())
            .disabled(!(draft?.isValid ?? false) || model.state.busy)
            .accessibilityIdentifier(TestIds.shared.TRAINING_SAVE)
        }
        .padding(.horizontal, Tokens.Space.xl)
        .padding(.top, Tokens.Space.sm)
        .padding(.bottom, Tokens.Space.lg)
        .frame(maxWidth: Tokens.Layout.MaxWidth.form)
        .frame(maxWidth: .infinity)
        .background(Color.yb.background)
    }

    private func edit(_ change: (inout TrainingDraft) -> Void) {
        guard var current = draft else { return }
        change(&current)
        draft = current
        message = nil
    }
}
