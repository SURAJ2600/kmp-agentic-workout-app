---
name: compose-ui
description: Build yeahbuddy Android screens and components in Jetpack Compose + Material 3 — Route/Screen split over a ViewModel that wraps a shared Store, stateless composables with hoisted state, previews (dark + light + large font), YeahBuddyTheme tokens (theme follows system, one orange accent), modifier order, lazy list keys/contentType, stability and recomposition, side effects, collectAsStateWithLifecycle, accessibility (48dp targets, contentDescription, semantics) and string resources. Use when creating or changing any composable, screen, theme, list, dialog, sheet or Android UI.
---

# Compose UI (yeahbuddy)

Compose renders state from a shared Store. **No business logic in composables** —
progression, PR detection, validation, formatting rules live in `:shared`.

More examples (theme tokens, list item, stepper, previews, tests): [reference.md](reference.md).

## Workflow for a new screen

1. Make sure the shared Store + `State` exist (see `kmp-architecture`).
2. ViewModel in `androidApp/.../<feature>/` wrapping the Store with `viewModelScope`.
3. `XRoute` (stateful: gets the ViewModel, collects state + events).
4. `XScreen` (stateless: `state` + lambdas only). Build it from small private composables.
5. Previews of `XScreen` for each meaningful state, dark and light.
6. Strings in `androidApp/src/main/res/values/strings.xml`.
7. Accessibility pass (targets, labels, headings, TalkBack order).
8. Compose UI test for the main interaction (see `unit-testing`).

## Route / Screen split

```kotlin
@Composable
fun WorkoutSessionRoute(
    onFinished: (workoutId: String) -> Unit,
    viewModel: WorkoutSessionViewModel = koinViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()

    LaunchedEffect(viewModel) {                       // one-shot events
        viewModel.events.collect { event ->
            when (event) {
                is WorkoutSessionEvent.Finished -> onFinished(event.workoutId)
            }
        }
    }

    WorkoutSessionScreen(
        state = state,
        onSetCompleted = viewModel::onSetCompleted,
        onWeightChanged = viewModel::onWeightChanged,
        onFinishClicked = viewModel::onFinishClicked,
    )
}

@Composable
fun WorkoutSessionScreen(
    state: WorkoutSessionState,
    onSetCompleted: (setId: String) -> Unit,
    onWeightChanged: (setId: String, kg: Double) -> Unit,
    onFinishClicked: () -> Unit,
    modifier: Modifier = Modifier,
) { /* Scaffold + content, no ViewModel, no Koin */ }
```

- Only the Route knows about the ViewModel, Koin and navigation. The Screen is
  previewable and testable with plain values.
- Pass **lambdas per action** (or one `onIntent: (Intent) -> Unit`) — never the ViewModel.
- Navigation callbacks (`onFinished`) come in from the nav graph; the Screen never
  holds a `NavController`.
- Use `collectAsStateWithLifecycle()` (stops collecting when the app is in the
  background), not `collectAsState()`.

## Composable rules

- First optional parameter is `modifier: Modifier = Modifier`; apply it to the
  **root** element only, once.
- Stateless by default. Hoist state to the lowest common parent that needs it.
  UI-only state (expanded, text field focus, scroll) may stay local with
  `remember` / `rememberSaveable` (`rememberSaveable` survives rotation/process death).
- Name event params `onXxx` in present tense: `onSetCompleted`, `onRetry`.
- Don't format numbers/dates with business meaning in UI (e.g. "62.5 kg", "PR!").
  The Store's `State` should already hold display-ready values, or a shared formatter does.
- Keep composables < ~80 lines; extract private sub-composables.

## Theme and design tokens

Wrap the app (in `MainActivity`) once in `YeahBuddyTheme` — it follows the system (`isSystemInDarkTheme()`) unless the user picked Dark or Light in Profile → Appearance. Both schemes come from `docs/design/tokens.json`.

- **One accent** (`colorScheme.primary` = Olympic orange `#FF8A2A` from tokens) for **start / complete** actions only.
  Everything else uses neutral surface/onSurface roles.
- Read colours and type from `MaterialTheme.colorScheme` / `MaterialTheme.typography`.
  **No hard-coded `Color(0x...)` or `sp` sizes in screens.**
- Spacing/size tokens live in one place (`LocalSpacing`, `Sizes`) with the **same names as `docs/design/tokens.json`**: `xxs 2, xs 4, sm 8, md 12, lg 16, xl 20 (screen margin), xl2 24, xl3 32, …`, `Sizes.touchMin 48dp`, `Sizes.buttonPrimary 56dp`. Same names on iOS (`Tokens.Space`, `Tokens.Size`).
- High contrast for gym lighting: body text uses `onSurface`, not low-alpha greys.

Details and code: [reference.md](reference.md#theme-tokens).

## Modifier order matters

Modifiers apply outside-in, top to bottom:

```kotlin
Modifier
    .fillMaxWidth()
    .heightIn(min = 48.dp)               // size first
    .clip(MaterialTheme.shapes.medium)   // clip before background/click so ripple is clipped
    .background(MaterialTheme.colorScheme.surfaceContainer)
    .clickable(onClickLabel = stringResource(R.string.open_exercise)) { onClick() }
    .padding(16.dp)                      // padding AFTER clickable = whole area is tappable
```

`padding` before `clickable` shrinks the tap area — a common bug.

## Lists

```kotlin
LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
    item(key = "header", contentType = "header") { SessionHeader(state.title) }
    items(
        items = state.sets,
        key = { it.id },                  // stable id → correct animations, state kept on reorder
        contentType = { "set" },         // lets Compose reuse compositions across same-type rows
    ) { set -> SetRow(set, onCompleted = { onSetCompleted(set.id) }) }
}
```

- Always give `key` (use the UUID, never the index) and `contentType` for mixed lists.
- No `LazyColumn` inside a vertically scrolling `Column`.
- Use `Modifier.animateItem()` for insert/remove animation.

## Stability and recomposition

- Strong skipping is on by default (Kotlin 2.x), so composables skip when params are
  equal — but only if they're *stable* or the *same instance*.
- State classes are immutable `data class`es with `val`s. Classes from `:shared` are
  seen as unstable by the Compose compiler (other module, no compose runtime). Add them to a
  **stability configuration file** (`compose_compiler_config.conf`, e.g. `app.yeahbuddy.*.*State`,
  `app.yeahbuddy.*.*Ui`) rather than wrapping or copying them.
- Don't create new objects/lambdas that capture changing values in hot paths; method
  references (`viewModel::onSetCompleted`) are stable.
- Read fast-changing values (scroll offset, animation) as late as possible: use lambda
  modifiers (`Modifier.offset { }`, `graphicsLayer { }`) and `derivedStateOf` for derived booleans
  (`val showFab by remember { derivedStateOf { listState.firstVisibleItemIndex > 0 } }`).
- Check with Layout Inspector recomposition counts before "optimising".

## Side effects

| Need | Use |
|---|---|
| Collect events / run suspend work tied to a key | `LaunchedEffect(key)` |
| Launch from a click (e.g. animate scroll, show snackbar) | `rememberCoroutineScope()` |
| Register/unregister a listener | `DisposableEffect(key) { ...; onDispose { } }` |
| Use the latest lambda inside a long effect | `rememberUpdatedState(onTimeout)` |
| Turn non-Compose state into Compose state | `produceState` |
| Lifecycle (resume/pause) | `LifecycleResumeEffect` / `LifecycleStartEffect` |

Never call ViewModel functions or launch coroutines directly in the composable body —
it runs on every recomposition.

## Accessibility (gym-first)

- **Minimum 48dp** touch target for every interactive element (`Modifier.minimumInteractiveComponentSize()`
  or `heightIn(min = 48.dp)`); primary actions (log set, start, finish) larger and in thumb reach.
- Icons: `contentDescription = stringResource(...)` if meaningful, `null` if decorative.
- Merge rows into one TalkBack node: `Modifier.semantics(mergeDescendants = true) { }`.
- Mark section titles: `Modifier.semantics { heading() }`.
- Custom controls get a role and state: `Modifier.toggleable(value, role = Role.Checkbox, onValueChange = ...)`,
  `stateDescription = "Completed"`.
- Steppers: expose `onClickLabel`s ("Increase weight") and announce new values.
- Support font scale up to 200%: no fixed heights on text containers; test with the
  large-font preview.
- Don't convey state with colour alone (completed set = check icon + colour).
- `testTag` only for tests; never use it as a label. Use the shared ids (`Modifier.testTag(TestIds.TODAY_REFRESH)`,
  `app.yeahbuddy.testing.TestIds`) so one Maestro flow works on both apps (e2e skill).
- Build and run: `./scripts/run-android.sh` (dev flavor); checks: `:androidApp:lintDevDebug :androidApp:testDevDebugUnitTest`.

## Strings and resources

- Every user-visible string in `res/values/strings.xml`: `stringResource(R.string.x)`.
- Plurals with `pluralStringResource(R.plurals.sets_count, n, n)`.
- Units and numbers come from shared formatting / state, not string concatenation in UI.

## Previews

```kotlin
@PreviewLightDark
@PreviewFontScale
@Composable
private fun WorkoutSessionScreenPreview() {
    YeahBuddyTheme {
        WorkoutSessionScreen(state = PreviewData.sessionInProgress, onSetCompleted = {}, onWeightChanged = { _, _ -> }, onFinishClicked = {})
    }
}
```

- Preview each state: loading, empty, content, error, offline.
- Preview data lives in a `PreviewData` object in the same source set (`debug` or `main`
  with `internal`); never call Koin or the network from a preview.

## Don'ts

- No business rules, DB or Ktor calls in composables or ViewModels beyond forwarding.
- No `GlobalScope`, no `runBlocking`.
- No hard-coded colours, sizes in `sp`, or strings.
- No `MutableState` / `mutableStateListOf` inside shared `State` classes.
- Don't pass `ViewModel`, `NavController` or `Context` down the tree.

## Adaptive layouts (foldables, tablets, multi-window)

Tokens: `docs/design/tokens.json` › `layout`. Designs: `docs/design/design-system.html` › Adaptive layouts.
- Decide layout from `currentWindowAdaptiveInfo().windowSizeClass` (compact < 600dp, medium 600–839, expanded ≥ 840) — never from device model, `Configuration.orientation` or screen size. The window may be a fold half or a multi-window split; Android 16+ ignores orientation/resizability locks on large screens.
- Navigation: `NavigationSuiteScaffold` (bottom bar on compact → navigation rail on medium/expanded).
- Canonical layouts: `ListDetailPaneScaffold` for Exercises, History, Profile/settings; `SupportingPaneScaffold` for Chat (+ today's plan / memories) and Active session (+ course). Handle back through the scaffold navigator so predictive back works.
- Postures: read `FoldingFeature` from Jetpack WindowManager (`WindowInfoTracker`). Tabletop = `state == HALF_OPENED && orientation == HORIZONTAL` → Active session / Rest timer put numerals above the fold, steppers + Complete set below. Book = vertical fold → split panes at `folding.bounds`. Never place text or touch targets across the fold.
- Forms (onboarding, paywall, sign-in) are centered at `maxWidth.form` (560dp); chat column capped at `maxWidth.reading` (680dp).
- Preview every screen at compact, medium and expanded (`@PreviewScreenSizes`, plus a foldable device preview), and keep state in the ViewModel/Store so folding/unfolding (a configuration change) never loses the active set.
