# SwiftUI reference

## App root: Koin, tint, colour scheme, tabs

```swift
import SwiftUI
import Shared

@main
struct YeahBuddyApp: App {
    init() {
        // once, before any Store is created; the environment (dev/staging/prod, API base URL, Sentry DSN) comes from
        // Info.plist, which iosApp/Config/<Env>.xcconfig fills in
        IosKoinKt.setUpKoin(env: AppEnvironment.fromInfoDictionary(Bundle.main.infoDictionary ?? [:]))
    }

    var body: some Scene {
        WindowGroup {
            RootTabView()
                .tint(Color.yb.text)               // neutral chrome; orange (Color.yb.accent) only on Start/Complete
                .preferredColorScheme(appearance.colorScheme) // nil = follow system; .dark/.light if the user chose
        }
    }
}

struct RootTabView: View {
    var body: some View {
        TabView {
            Tab("Today", systemImage: "sun.max") { TodayView() }
            Tab("Workouts", systemImage: "dumbbell") { WorkoutsTab() }
            Tab("Companion", systemImage: "bubble.left.and.bubble.right") { CompanionTab() }
            Tab("Profile", systemImage: "person") { ProfileTab() }
        }
    }
}
```

(`Tab` is iOS 18+. On iOS 17 use `.tabItem { Label(...) }`.)

## Switching on a sealed Kotlin state (SKIE `onEnum`)

Kotlin:

```kotlin
sealed interface ServerStatus {
    data object Loading : ServerStatus
    data class Online(val minAndroid: String, val minIos: String, val dailyCredits: Int) : ServerStatus
    data class Offline(val reason: String) : ServerStatus
}
```

Swift:

```swift
struct ServerStatusView: View {
    let status: ServerStatus
    let onRetry: () -> Void

    var body: some View {
        switch onEnum(of: status) {
        case .loading:
            ProgressView()
        case .online(let online):
            Text("Daily credits: \(online.dailyCredits)")
        case .offline:
            ContentUnavailableView {
                Label("You're offline", systemImage: "wifi.slash")
            } actions: {
                Button("Retry", action: onRetry)
                    .frame(minHeight: Tokens.Size.touchMin)
            }
        }
    }
}
```

The `switch` is exhaustive: adding a Kotlin subtype becomes a Swift compile error — good.

## Set row: 48pt, combined VoiceOver element

```swift
struct SetRow: View {
    let set: SetUi
    let onToggle: () -> Void

    var body: some View {
        Button(action: onToggle) {
            HStack(spacing: Tokens.Space.lg) {
                Text(set.indexLabel).font(.headline)
                Text(set.summary).font(.body).frame(maxWidth: .infinity, alignment: .leading)
                Image(systemName: set.completed ? "checkmark.circle.fill" : "circle")
                    .foregroundStyle(set.completed ? Color.yb.accent : .secondary)
                    .accessibilityHidden(true)
            }
            .frame(minHeight: Tokens.Size.touchMin)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityElement(children: .combine)
        .accessibilityValue(set.completed ? Text("Completed") : Text("Not completed"))
        .accessibilityAddTraits(set.completed ? .isSelected : [])
    }
}
```

## Weight stepper with VoiceOver adjustable action

```swift
struct WeightStepper: View {
    let valueLabel: String           // formatted by shared code, e.g. "62.5 kg"
    let onDecrease: () -> Void
    let onIncrease: () -> Void
    @ScaledMetric private var buttonSize: CGFloat = Tokens.Size.primaryAction

    var body: some View {
        HStack {
            Button(action: onDecrease) { Label("Decrease weight", systemImage: "minus").labelStyle(.iconOnly) }
                .frame(width: buttonSize, height: buttonSize)
            Text(valueLabel).font(.title).monospacedDigit()
            Button(action: onIncrease) { Label("Increase weight", systemImage: "plus").labelStyle(.iconOnly) }
                .frame(width: buttonSize, height: buttonSize)
        }
        .buttonStyle(.bordered)
        .accessibilityElement(children: .ignore)
        .accessibilityLabel("Weight")
        .accessibilityValue(valueLabel)
        .accessibilityAdjustableAction { direction in
            switch direction {
            case .increment: onIncrease()
            case .decrement: onDecrease()
            @unknown default: break
            }
        }
    }
}
```

## Adapting layout to Dynamic Type

```swift
struct StatsRow: View {
    let items: [StatUi]
    var body: some View {
        ViewThatFits(in: .horizontal) {
            HStack(spacing: Tokens.Space.lg) { ForEach(items, id: \.id) { StatCard(stat: $0) } }
            VStack(spacing: Tokens.Spacing.s) { ForEach(items, id: \.id) { StatCard(stat: $0) } }
        }
    }
}
```

## Calling a Kotlin suspend function from a button

```swift
@MainActor @Observable final class ProfileModel {
    private(set) var isSaving = false
    private(set) var errorMessage: LocalizedStringKey?
    @ObservationIgnored private let store: ProfileStore
    // ...

    func save() async {
        isSaving = true
        defer { isSaving = false }
        do {
            try await store.save()            // SKIE: suspend → async throws, cancellable
        } catch is CancellationError {
            return
        } catch {
            errorMessage = "Couldn't save. Try again."
        }
    }
}

// View
Button("Save") { Task { await model.save() } }
    .disabled(model.isSaving)
```

Prefer exposing errors through the Store's `State` (so Android and iOS show the same
thing); local catch is only for transport-level surprises.

## Preview data

```swift
#if DEBUG
extension WorkoutSessionState {
    static let previewInProgress = WorkoutSessionState(
        title: "Push day",
        sets: [
            SetUi(id: "1", indexLabel: "1", summary: "60 kg × 8", completed: true),
            SetUi(id: "2", indexLabel: "2", summary: "60 kg × 8", completed: false),
        ]
    )
}
#endif
```

Kotlin data-class constructors are callable from Swift; default arguments are not
(pass every parameter, or add a Kotlin factory function for previews).

## Swift-side tests

- Use **Swift Testing** (`import Testing`, `@Test`, `#expect`) for new tests; XCTest for UI tests.
- Test only the glue: the model maps state, routes events, and closes the Store.
  Logic tests belong in Kotlin `commonTest`.

```swift
import Testing
@testable import iosApp
import Shared

@MainActor
struct WorkoutSessionModelTests {
    @Test func finishedEventSetsNavigationId() async {
        // test-only accessor in iosMain that builds the Store with in-memory fakes
        let store = IosDependencies.shared.workoutSessionStoreForTests()
        let model = WorkoutSessionModel(store: store)
        let observing = Task { await model.observe() }
        model.finishTapped()
        try? await Task.sleep(for: .milliseconds(50))
        #expect(model.finishedWorkoutId != nil)
        observing.cancel()
    }
}
```
