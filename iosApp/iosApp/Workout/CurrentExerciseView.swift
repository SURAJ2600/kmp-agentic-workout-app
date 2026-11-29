// The current exercise inside the session (s-active-session): "Exercise 3 of 6 · set 3 of 4", the name with Swap,
// the "Last time … · try …" hint, the two big steppers for the next set (or one time stepper for cardio and holds),
// the set table and Add set. Split out of SessionView.swift to keep files short.
import Shared
import SwiftUI

/// Position, name, hint, swap; the steppers for the next set; the set table; Add set.
struct CurrentExerciseView: View {
    let current: CurrentExercise
    let unit: String
    let actions: SessionActions

    var body: some View {
        VStack(alignment: .leading, spacing: Tokens.Space.xs) {
            Text(verbatim: current.position)
                .ybTextStyle(.caption)
                .foregroundStyle(Color.yb.textSecondary)
            HStack(alignment: .firstTextBaseline) {
                Text(verbatim: current.name)
                    .ybTextStyle(.titleL)
                    .foregroundStyle(Color.yb.text)
                    .accessibilityAddTraits(.isHeader)
                    .accessibilityIdentifier(TestIds.shared.SESSION_EXERCISE_NAME)
                    .frame(maxWidth: .infinity, alignment: .leading)
                Button {
                    actions.swapExercise(current)
                } label: {
                    Image(systemName: "arrow.left.arrow.right")
                        .foregroundStyle(Color.yb.text)
                        .frame(width: Tokens.Size.touchMin, height: Tokens.Size.touchMin)
                        .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
                .accessibilityLabel(Text("Swap \(current.name)"))
                .accessibilityIdentifier(TestIds.shared.SESSION_SWAP)
            }
            if let hint = current.hint {
                Text(verbatim: hint)
                    .ybTextStyle(.bodyM)
                    .foregroundStyle(Color.yb.textSecondary)
                    .accessibilityIdentifier(TestIds.shared.SESSION_HINT)
            }
        }
        if let next = current.next {
            steppers(next)
        } else {
            Text("All sets done. Add a set or pick the next exercise.")
                .ybTextStyle(.bodyM)
                .foregroundStyle(Color.yb.textSecondary)
        }
        VStack(spacing: Tokens.Space.sm) {
            SetTableHeader(unit: unit, timeBased: current.timeBased)
            ForEach(current.sets, id: \.setId) { row in
                SetRowView(
                    row: row,
                    isCurrent: row.setId == current.nextSetId,
                    timeBased: current.timeBased,
                    onToggle: { actions.toggleSet(row.setId) },
                    onRemove: { actions.removeSet(row.setId) }
                )
            }
            Button {
                actions.addSet(current.workoutExerciseId)
            } label: {
                YBButtonLabel(title: "Add set", systemImage: "plus")
            }
            .buttonStyle(YBButtonStyle(kind: .tonal))
            .accessibilityIdentifier(TestIds.shared.SESSION_ADD_SET)
        }
    }

    private func steppers(_ next: SetRow) -> some View {
        VStack(spacing: Tokens.Space.md) {
            if current.timeBased {
                StepperView(
                    value: next.duration,
                    unit: "",
                    name: "Time",
                    ids: StepperIds(
                        minus: TestIds.shared.SESSION_WEIGHT_MINUS,
                        value: TestIds.shared.SESSION_DURATION_VALUE,
                        plus: TestIds.shared.SESSION_WEIGHT_PLUS
                    ),
                    onStep: { actions.stepDuration(next.setId, $0) }
                )
            } else {
                StepperView(
                    value: next.weight,
                    unit: unit,
                    name: "Weight",
                    ids: StepperIds(
                        minus: TestIds.shared.SESSION_WEIGHT_MINUS,
                        value: TestIds.shared.SESSION_WEIGHT_VALUE,
                        plus: TestIds.shared.SESSION_WEIGHT_PLUS
                    ),
                    onStep: { actions.stepWeight(next.setId, $0) },
                    onTapValue: { actions.typeValue(next, .weight) }
                )
                StepperView(
                    value: next.repsText,
                    unit: String(localized: "reps"),
                    name: "Reps",
                    ids: StepperIds(
                        minus: TestIds.shared.SESSION_REPS_MINUS,
                        value: TestIds.shared.SESSION_REPS_VALUE,
                        plus: TestIds.shared.SESSION_REPS_PLUS
                    ),
                    onStep: { actions.stepReps(next.setId, $0) },
                    onTapValue: { actions.typeValue(next, .reps) }
                )
            }
        }
        .padding(.vertical, Tokens.Space.sm)
    }
}
