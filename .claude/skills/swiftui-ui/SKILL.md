---
name: swiftui-ui
description: Build yeahbuddy iOS screens in SwiftUI (iOS 17+) as thin views over shared Kotlin Stores — @Observable @MainActor wrapper models, observing SKIE flows with .task, NavigationStack routing, previews, design tokens mirroring Android (theme follows system, one orange accent, 48pt targets), Dynamic Type, VoiceOver, task cancellation, Swift Concurrency, and SwiftLint/SwiftFormat. Use when creating or changing any SwiftUI view, iOS screen, navigation, iOS theme, or Swift glue around the shared framework.
---

# SwiftUI UI (yeahbuddy)

iOS renders state from the same shared Store Android uses. Swift code is **glue +
pixels**: no progression maths, no validation rules, no networking, no SQL.

Longer examples (tokens, navigation, sealed-state switch, previews with fakes): [reference.md](reference.md).

## Workflow for a new screen

1. Shared Store + `State` exist and are exposed via `IosDependencies` (see `kmp-architecture`).
2. `XModel`: `@MainActor @Observable final class` owning the Store.
3. `XView`: owns the model with `@State`, starts observation in `.task`.
4. `XContent`: a plain view taking `state` + closures (previewable without Kotlin runtime work).
5. `#Preview`s: dark, light, large Dynamic Type, each meaningful state.
6. Strings in `Localizable.xcstrings`.
7. Accessibility pass (VoiceOver labels, traits, 48pt targets, Dynamic Type).
8. `swiftformat` + `swiftlint` clean.

## The wrapper model

```swift
import Observation
import Shared

@MainActor
@Observable
final class WorkoutSessionModel {
    private(set) var state: WorkoutSessionState
    var finishedWorkoutId: String?            // drives navigation from an event
    @ObservationIgnored private let store: WorkoutSessionStore

    init(store: WorkoutSessionStore = IosDependencies.shared.workoutSessionStore()) {
        self.store = store
        self.state = store.state.value
    }

    /// Runs for the lifetime of the view's .task; cancelled automatically on disappear.
    func observe() async {
        await withTaskGroup(of: Void.self) { group in
            group.addTask { @MainActor in
                for await newState in self.store.state { self.state = newState }
            }
            group.addTask { @MainActor in
                for await event in self.store.events { self.handle(event) }
            }
        }
    }

    func setCompleted(_ setId: String) { store.onSetCompleted(setId: setId) }
    func finishTapped() { store.onFinishClicked() }

    private func handle(_ event: WorkoutSessionEvent) {
        switch onEnum(of: event) {
        case .finished(let finished): finishedWorkoutId = finished.workoutId
        }
    }

    isolated deinit { store.close() }
}
```

- `@Observable` (Observation framework), **not** `ObservableObject`/`@Published`.
- `@MainActor` on the class: all state writes happen on main, matching the Store's
  `Dispatchers.Main`.
- Mark non-UI stored properties `@ObservationIgnored`.
- SKIE turns `StateFlow` / `Flow` into `AsyncSequence`, `sealed` into `onEnum(of:)`,
  and `suspend` into `async throws`. Don't write your own flow-collector wrappers.
- Call `store.close()` when the model is deallocated: `isolated deinit { store.close() }`
  (Swift 6.2+). Don't close in `.onDisappear` — it also fires when a child screen is
  pushed on top, which would kill the Store while the screen is still in the stack.
  Without `close()` the Store's `MainScope` keeps running (a leak).

## The view

```swift
struct WorkoutSessionView: View {
    @State private var model = WorkoutSessionModel()
    let onFinished: (String) -> Void

    var body: some View {
        WorkoutSessionContent(
            state: model.state,
            onSetCompleted: model.setCompleted,
            onFinish: model.finishTapped
        )
        .task { await model.observe() }                 // auto-cancelled when the view disappears
        .onChange(of: model.finishedWorkoutId) { _, id in
            if let id { onFinished(id) }
        }
    }
}
```

- Own the model with `@State` in the view that creates it; pass it down as a plain
  property (or `@Bindable` when a child needs bindings). Use `@Environment` only for
  app-wide objects (router, tokens).
- **Use `.task` for async work, never `Task { }` in `onAppear`.** `.task` is cancelled
  automatically; `.task(id:)` restarts when the id changes.
- `body` must be cheap and side-effect free: no formatting with business meaning,
  no `IosDependencies` lookups, no sorting/filtering of big lists.
- Split into small subviews (a struct per row/card) so SwiftUI re-renders less.

## Navigation

- One `NavigationStack(path:)` per tab, driven by a typed route enum:

```swift
enum WorkoutsRoute: Hashable {
    case programDetail(id: String)
    case exerciseDetail(id: String)
}

@MainActor @Observable final class WorkoutsRouter { var path: [WorkoutsRoute] = [] }

NavigationStack(path: $router.path) {
    ProgramsView(onOpen: { router.path.append(.programDetail(id: $0)) })
        .navigationDestination(for: WorkoutsRoute.self) { route in
            switch route {
            case .programDetail(let id): ProgramDetailView(programId: id)
            case .exerciseDetail(let id): ExerciseDetailView(exerciseId: id)
            }
        }
}
```

- Views receive navigation as closures (`onOpen`, `onFinished`); they don't touch the
  router directly — mirrors the Android Route/Screen split.
- Tabs: `TabView` with Today, Workouts, Companion, Profile. The active workout is a
  `.fullScreenCover` that collapses to a mini bar (`.safeAreaInset(edge: .bottom)`).
- Sheets: `.sheet(item:)` with an `Identifiable` item, not boolean + separate state.

## Design tokens (mirror Android)

```swift
// Names match docs/design/tokens.json (2xl → xl2: names can't start with a digit).
enum Tokens {
    enum Space { static let xxs: CGFloat = 2, xs: CGFloat = 4, sm: CGFloat = 8, md: CGFloat = 12, lg: CGFloat = 16,
                 xl: CGFloat = 20, xl2: CGFloat = 24, xl3: CGFloat = 32, xl4: CGFloat = 40, xl5: CGFloat = 48, xl6: CGFloat = 64 }
    enum Size { static let touchMin: CGFloat = 48, buttonPrimary: CGFloat = 56 }
}
extension Color {
    enum yb { static let accent = Color("YBAccent") }   // Olympic orange; asset catalog holds dark + light variants
}
```

- **Follow the system appearance**: pass `nil` to `.preferredColorScheme(_:)` (system) unless the user chose Dark or Light in Profile → Appearance. Both schemes come from `docs/design/tokens.json`; design and test both.
- **One accent** (`.tint(Color.yb.accent)` at the root — Olympic orange `#FF8A2A`) for start / complete only.
- Use semantic colours (`.primary`, `.secondary`, `Color(.systemBackground)`, materials) for the rest.
- Use text styles (`.font(.title2)`, `.headline`, `.body`), never fixed point sizes, so
  Dynamic Type works. For custom sizes use `@ScaledMetric`.

## Accessibility

- **48pt minimum** tap target (Apple's minimum is 44pt; we use 48):
  `.frame(minWidth: Tokens.Size.touchMin, minHeight: Tokens.Size.touchMin)` + `.contentShape(Rectangle())`.
- Icon-only buttons: `Button { } label: { Image(systemName: "plus") }.accessibilityLabel("Increase weight")`.
  Prefer `Label("Increase weight", systemImage: "plus").labelStyle(.iconOnly)`.
- Group rows: `.accessibilityElement(children: .combine)`; add `.accessibilityValue("Completed")`
  and `.accessibilityAddTraits(.isSelected)` for state.
- Steppers: `.accessibilityAdjustableAction { direction in ... }` so VoiceOver users swipe up/down.
- Section titles: `.accessibilityAddTraits(.isHeader)`.
- Dynamic Type: test at `.accessibility3`; switch `HStack` → `VStack` with
  `ViewThatFits` or `@Environment(\.dynamicTypeSize)` when text gets large.
- Never colour alone for state; respect `\.accessibilityReduceMotion` for celebrations.

## Lists

- `List`/`LazyVStack` with `ForEach(state.sets, id: \.id)` — stable ids, never indices.
- Kotlin `List` arrives as a Swift array; don't re-sort or map heavy data in `body`;
  ask the Store for display-ready items.

## Concurrency

- Swift 6 language mode / strict concurrency on. Models are `@MainActor`.
- No `DispatchQueue.main.async` — use `@MainActor` and `await`.
- Calling a Kotlin `suspend` function: `try await store.save()` inside `.task` or a
  `Task { }` started from a button action; it's cancelled with the task.
- Never block the main actor waiting on Kotlin (no semaphores).

## Previews

```swift
#Preview("In progress · dark") {
    WorkoutSessionContent(state: .previewInProgress, onSetCompleted: { _ in }, onFinish: {})
        .preferredColorScheme(.dark)
}
#Preview("Large type") {
    WorkoutSessionContent(state: .previewInProgress, onSetCompleted: { _ in }, onFinish: {})
        .environment(\.dynamicTypeSize, .accessibility3)
}
```

Build preview state from Kotlin data class constructors in a `PreviewData.swift`
(`#if DEBUG`). Never start Koin or hit the network in a preview.

## Lint and format

- `swiftformat iosApp` then `swiftlint --strict` (configs at the repo root: `.swiftformat`, `.swiftlint.yml`),
  or `./scripts/lint.sh` for everything. Run via the `pre-commit-check` skill.
- Build and run the dev app: `./scripts/run-ios.sh`. Tests: `xcodebuild test … -scheme iosApp
  -destination 'platform=iOS Simulator,name=iPhone 17 Pro'` (target `iosAppTests`, see `CLAUDE.md` › Commands).
- E2E ids: `.accessibilityIdentifier(TestIds.shared.X)` from the shared `TestIds` list (e2e skill).
- Don't disable rules inline unless unavoidable; add a reason comment.

## Don'ts

- No business logic, networking, persistence or Koin lookups in views.
- No `ObservableObject`, `@Published`, `@StateObject` in new code (iOS 17+ Observation instead).
- No `Task { }` in `onAppear` for observation; no unstructured tasks you never cancel.
- No hard-coded colours/fonts/sizes outside `Tokens` and the asset catalog.
- No force unwraps on data from Kotlin.

## Adaptive layouts (iPhone Duo, iPad, Split View)

Tokens: `docs/design/tokens.json` › `layout`. Designs: `docs/design/design-system.html` › Adaptive layouts.
- Decide layout from `@Environment(\.horizontalSizeClass)` / `verticalSizeClass` and the actual container width (`GeometryReader` / `onGeometryChange`), never from device model or interface orientation. iPhone Duo: closed portrait = compact/regular, closed landscape = compact/compact (design it — Active session shows numbers left, controls right), open = regular/regular. Split View can make the app compact even when open.
- Navigation: `TabView` with `.tabViewStyle(.sidebarAdaptable)` (tab bar on compact → sidebar on regular). List-detail: `NavigationSplitView` for Exercises, History, Profile/settings; it collapses to a stack on compact automatically.
- Hinge: `.onHingeChange` (open / closed / partiallyOpen + angle). Partially open and held flat = tabletop: Active session / Rest timer put numerals in the top half, steppers + Complete set in the bottom half. Respect reserved regions (fold, cameras) and asymmetric safe areas; never place text or controls across the fold.
- Forms (onboarding, paywall, sign-in) centered at `maxWidth.form` (560pt); chat column capped at `maxWidth.reading` (680pt).
- Preview with `.previewDevice` for iPhone, iPhone Duo (open/closed) and iPad, and keep state in the shared Store so folding never resets the active set. Test in the iPhone Duo Simulator (Xcode 27.1+).
