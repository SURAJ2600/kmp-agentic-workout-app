# The Android app — shared Store → ViewModel → Compose

A guide for the owner. You already know Android, so this guide skips "what is a ViewModel" and focuses on **what is different in this project**: AGP 9, a ViewModel that wraps a *shared* Store, theming from `docs/design/tokens.json`, foldables, and test tags for Maestro.

How the whole KMP project fits together (modules, source sets, `expect/actual`, the request path from screen to server) is in **[kmp-project-guide.md](kmp-project-guide.md)**. This guide does not repeat it, so read §1–§4 there first.

> **Status: updated through M05.** Sections 1 to 9b were written at M01 to M03 and still explain the build, Koin, theming and the sign-in screens (some say "Today" for code that has since grown). **§9c is the current map of the Android code** (onboarding, profile, appearance, workouts, session, rest timer, tests). Labels used in the older sections:
> - **Today** = code that existed when that section was written.
> - **Target** = a pattern from the skills (`.claude/skills/compose-ui`, `kmp-architecture`). Many are built now; §9c says where.
> - **Planned (Mxx)** = a feature from a later milestone.

---

## 1. The files in `androidApp/`

| File | What it does | Today / target |
|---|---|---|
| `androidApp/build.gradle.kts` | Module build: plugins, SDK levels, `BuildConfig`, dependencies (incl. `:shared`) | Today |
| `androidApp/src/main/AndroidManifest.xml` | Declares the `Application` class, the one `Activity`, the INTERNET permission | Today |
| `androidApp/src/main/kotlin/app/yeahbuddy/android/YeahBuddyApp.kt` | `Application`: starts Koin | Today |
| `androidApp/src/main/kotlin/app/yeahbuddy/android/MainActivity.kt` | The only Activity: theme + Today screen | Today |
| `…/android/ui/TodayViewModel.kt` | ViewModel wrapping the shared `TodayStore` | Today |
| `…/android/ui/TodayScreen.kt` | `TodayScreen` (gets ViewModel) + `TodayContent` (pure UI) + a preview | Today |
| `…/android/ui/Theme.kt` | `YeahBuddyTheme`: lime placeholder colours | Today (placeholder) |
| `…/android/ui/{onboarding,consent,profile,workout}/`, `…/android/workout/` | M04 + M05 screens, ViewModels and the rest-timer service | **See §9c** (the file names in the rows above are the original M01 template; the code has since moved into `ui/today/`, `ui/theme/` and the folders listed here) |
| `res/values/strings.xml`, `res/font/archivo.ttf`, `ui/theme/*` | Strings, the brand font, generated theme | **Target (M01)** — don't exist yet |

There is **no** `res/values/strings.xml` yet: the app name comes from `resValue(...)` in Gradle (see §2), and screen texts like `"Server"` are hard-coded. The M01 checklist has "Strings in resources from day one".

---

## 2. `build.gradle.kts` — and what AGP 9 changed

```kotlin
plugins {
    alias(libs.plugins.android.application)   // com.android.application (AGP 9.5.1)
    alias(libs.plugins.compose.compiler)      // org.jetbrains.kotlin.plugin.compose
}
```
(`androidApp/build.gradle.kts:4-7`)

Line by line:
- `android.application` — the normal app plugin you know.
- `compose.compiler` — since Kotlin 2.0 the Compose compiler ships **with Kotlin**, as a Kotlin compiler plugin. You no longer set `composeOptions { kotlinCompilerExtensionVersion = … }`. Its version is the Kotlin version (`libs.versions.toml`: `compose-compiler = { id = "org.jetbrains.kotlin.plugin.compose", version.ref = "kotlin" }`), so Kotlin and Compose compiler can never drift.
- **Missing on purpose:** `org.jetbrains.kotlin.android`. AGP 9 has **built-in Kotlin**: it compiles `.kt` files itself. Adding the old plugin is an error. Most tutorials still show it — ignore them.

```kotlin
val appId = providers.gradleProperty("app.id").get()     // "app.yeahbuddy" from gradle.properties
val appName = providers.gradleProperty("app.name").get() // "YeahBuddy"

android {
    namespace = "app.yeahbuddy.android"   // package for R and BuildConfig
    defaultConfig {
        applicationId = appId              // the id on the phone / Play Store
        resValue("string", "app_name", appName)
        buildConfigField("String", "API_BASE_URL", "\"http://10.0.2.2:8080/\"")
    }
    buildFeatures { compose = true; buildConfig = true; resValues = true }
}
```
(`androidApp/build.gradle.kts:9-44`, shortened)

- `namespace` vs `applicationId`: the namespace is the **Kotlin package** for the generated `R` and `BuildConfig` classes (`app.yeahbuddy.android.BuildConfig`). The applicationId is the **install id** (`app.yeahbuddy`). They are allowed to differ. iOS uses the same id (`APP_ID` in `iosApp/Config.xcconfig`), which is why one Maestro flow with `appId: app.yeahbuddy` works on both phones.
- `resValue("string", "app_name", …)` generates `R.string.app_name` at build time from `gradle.properties`. Change the name there, not in XML.
- `buildConfigField(... API_BASE_URL ...)` creates `BuildConfig.API_BASE_URL`. **`10.0.2.2`** is a special address: inside the Android emulator it means "the Mac's localhost". (iOS simulator uses `localhost`; a real phone needs your Mac's Wi-Fi IP.)
- In AGP 9 both `buildConfig` and `resValues` are **off by default**, so we switch them on.

```kotlin
dependencies {
    implementation(project(":shared"))                     // the KMP module — just a module dependency
    implementation(platform(libs.compose.bom))             // BOM = one version for all Compose libs
    implementation(libs.compose.material3)
    implementation(libs.compose.ui.tooling.preview)
    debugImplementation(libs.compose.ui.tooling)           // preview rendering, debug only
    implementation(libs.androidx.activity.compose)         // setContent {}
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.runtime.compose) // collectAsStateWithLifecycle
    implementation(platform(libs.koin.bom))
    implementation(libs.koin.android)                      // androidContext(), startKoin on Android
    implementation(libs.koin.androidx.compose)             // koinViewModel()
}
```
(`androidApp/build.gradle.kts:47-61`)

`implementation(project(":shared"))` is how the app "consumes" KMP: Gradle picks the **Android variant** of `:shared` automatically (built by the `com.android.kotlin.multiplatform.library` plugin — see kmp-project-guide §3). From the app's point of view, `app.yeahbuddy.today.TodayStore` is just a class from another module.

> **Gotcha — `usesCleartextTraffic="true"`.** The manifest (`AndroidManifest.xml:12`) allows plain `http://` so the emulator can reach the local server. It must go before release (planned: dev/staging/prod flavors are an M01 item, prod uses https).

> **Gotcha — manifest theme.** `android:theme="@android:style/Theme.Material.NoActionBar"` is the *window* theme (what you see for a split second before Compose draws). It is not `YeahBuddyTheme`. When the real theme lands, add a splash/window background that matches `color.dark.background` / `color.light.background`, or you get a flash of the wrong colour.

---

## 3. App start: Koin and `viewModelOf`

```kotlin
class YeahBuddyApp : Application() {
    override fun onCreate() {
        super.onCreate()
        startKoin {
            androidContext(this@YeahBuddyApp)
            modules(sharedModules(BuildConfig.API_BASE_URL) + module { viewModelOf(::TodayViewModel) })
        }
    }
}
```
(`YeahBuddyApp.kt:12-20`)

1. `startKoin { }` creates the dependency container once per process. Hilt analogy: this is `@HiltAndroidApp`, but **at runtime** — no annotation processing, no generated code.
2. `androidContext(...)` registers the `Context`. The shared Android module needs it for `AndroidSqliteDriver(…, androidContext(), "yeahbuddy.db")`.
3. `sharedModules(baseUrl)` comes from `shared/src/commonMain/.../di/SharedModule.kt`: `ApiClient` (single), the database (single) and `TodayStore` (factory), plus the platform module (OkHttp engine, SQLite driver).
4. `module { viewModelOf(::TodayViewModel) }` is an **Android-only** module added on top. `viewModelOf(::TodayViewModel)` reads the constructor (`TodayViewModel(api: ApiClient)`) and fills each parameter with `get()`. It is short for `viewModel { TodayViewModel(get()) }`.

Hilt → Koin cheat-sheet:

| Hilt | Koin (here) |
|---|---|
| `@Singleton @Provides` | `single { … }` |
| unscoped `@Provides` | `factory { … }` (new instance every time — used for Stores) |
| `@HiltViewModel` + `@Inject constructor` | `viewModelOf(::X)` in a module |
| `hiltViewModel()` | `koinViewModel()` |
| Compile-time graph check | **None** — a missing binding crashes at runtime. Test the graph (`koin-test` is an M01 item) |

---

## 4. The ViewModel wraps a shared Store

```kotlin
class TodayViewModel(api: ApiClient) : ViewModel() {
    private val store = TodayStore(api, viewModelScope)
    val state: StateFlow<TodayState> = store.state
    fun refresh() = store.refresh()
}
```
(`ui/TodayViewModel.kt:12-18`)

- **All logic is in `:shared`** (`shared/src/commonMain/kotlin/app/yeahbuddy/today/TodayStore.kt`). The ViewModel only adds Android lifecycle.
- `TodayStore(api, viewModelScope)`: the Store launches its coroutines in the scope it is given. Passing `viewModelScope` means "cancel everything in `onCleared()`". On iOS nobody passes a scope, so the Store uses its default `MainScope()` and iOS calls `store.close()` instead (see [ios-swiftui.md](ios-swiftui.md)).
- `state` is passed through unchanged. No `map`, no copying.
- `refresh()` just forwards the intent.

> **Gotcha — Koin builds `TodayViewModel` with `ApiClient`, not `TodayStore`.** `SharedModule.kt` also registers `factory { TodayStore(api = get()) }`, but that one uses `MainScope()`; Android must not use it, or the Store would never be cancelled. Rule: on Android the ViewModel **creates** the Store with `viewModelScope`; the Koin `factory` is for iOS (`IosDependencies.todayStore()`).

**Target (kmp-architecture skill):** bigger screens also expose `events: Flow<XEvent>` (one-shot navigation/snackbar, a `Channel` in the Store) and either named intent functions or one `onIntent(intent)`:

```kotlin
class WorkoutSessionViewModel(repo: WorkoutRepository, clock: Clock) : ViewModel() {
    private val store = WorkoutSessionStore(repo, clock, viewModelScope)
    val state = store.state
    val events = store.events
    fun onIntent(intent: WorkoutSessionIntent) = store.onIntent(intent)
}
```
(`.claude/skills/kmp-architecture/SKILL.md` › Platform wrappers — planned M05)

---

## 5. The screen: Route / Screen split and state hoisting

### Today
```kotlin
@Composable
fun TodayScreen(appName: String, viewModel: TodayViewModel = koinViewModel()) {   // stateful
    val state by viewModel.state.collectAsStateWithLifecycle()
    TodayContent(appName, state, onRefresh = viewModel::refresh)
}

@Composable
fun TodayContent(appName: String, state: TodayState, onRefresh: () -> Unit) {     // stateless
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(Modifier.safeDrawingPadding().padding(20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            …
            Text(
                when (val s = state.server) {
                    ServerStatus.Loading -> "Checking…"
                    is ServerStatus.Online -> "Online · min Android ${s.minAndroid} · ${s.dailyCredits} credits/day"
                    is ServerStatus.Offline -> "Offline: ${s.reason}"
                },
            )
            Button(onClick = onRefresh) { Text("Refresh") }
```
(`ui/TodayScreen.kt:26-51`)

Line by line:
- `koinViewModel()` — gets (or creates) the ViewModel for the nearest `ViewModelStoreOwner` (here, the Activity). Like `hiltViewModel()`.
- `collectAsStateWithLifecycle()` — turns the `StateFlow` into Compose `State` and **stops collecting when the app goes to the background** (below `STARTED`). Plain `collectAsState()` keeps collecting in the background — don't use it.
- `by` — property delegate, so `state` reads as a `TodayState`, not `State<TodayState>`.
- `viewModel::refresh` — a method reference. Compose treats it as stable, so `TodayContent` can skip recomposition when nothing changed.
- `TodayContent` takes **only values and lambdas**. That is **state hoisting**: the state lives above, the composable just draws it and reports events up. It can be previewed and tested without Koin.
- `when (val s = state.server)` — `ServerStatus` is a `sealed interface` in shared code, so the `when` is exhaustive. Add a subtype in Kotlin and this stops compiling until you handle it.
- `safeDrawingPadding()` — because `MainActivity` calls `enableEdgeToEdge()`, content draws under the status/navigation bars; this pads it back out.

### Target (compose-ui skill)
Same idea, with the names and rules from `.claude/skills/compose-ui/SKILL.md`:

| Today | Target |
|---|---|
| `TodayScreen` (stateful) | `TodayRoute` — knows ViewModel, Koin, navigation, events |
| `TodayContent` (stateless) | `TodayScreen(state, onX…, modifier = Modifier)` |
| Hard-coded `"Server"`, `20.dp`, `16.dp` | `stringResource(R.string.…)`, `YeahBuddyTheme.space.*` tokens |
| One `@Preview` | `@PreviewLightDark` + `@PreviewFontScale` + `@PreviewScreenSizes`, one per state (loading/empty/content/error/offline) |
| No `modifier` param | First optional param is `modifier: Modifier = Modifier`, applied to the root only |

```kotlin
@Composable
fun WorkoutSessionRoute(onFinished: (String) -> Unit, viewModel: WorkoutSessionViewModel = koinViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    LaunchedEffect(viewModel) {                         // one-shot events, collected once
        viewModel.events.collect { e -> when (e) { is WorkoutSessionEvent.Finished -> onFinished(e.workoutId) } }
    }
    WorkoutSessionScreen(state = state, onSetCompleted = viewModel::onSetCompleted, /* … */)
}
```
- `LaunchedEffect(viewModel)` runs the block once per ViewModel instance and cancels it when the composable leaves. Never collect or call the ViewModel in the composable body — the body runs on **every** recomposition.
- Navigation comes in as a lambda (`onFinished`). The Screen never sees a `NavController`.

### Previews
```kotlin
@Preview
@Composable
private fun TodayPreview() = YeahBuddyTheme {
    TodayContent("YeahBuddy", TodayState(server = ServerStatus.Online("1.0.0", "1.0.0", 50)), onRefresh = {})
}
```
(`ui/TodayScreen.kt:65-69`)

You can construct shared state classes directly (`TodayState(...)`) because they are plain Kotlin data classes. Previews must **never** start Koin or hit the network. Target: preview data in a `PreviewData` object (compose-ui reference.md).

> **Gotcha — stability of shared classes.** The Compose compiler treats classes from another module that doesn't use Compose (like `:shared`) as **unstable**, so composables taking `TodayState` can't skip. The target fix is a stability config file, not copying the classes:
> ```
> // androidApp/compose_compiler_config.conf   (target, not in repo yet)
> app.yeahbuddy.*.*State
> app.yeahbuddy.*.*Ui
> app.yeahbuddy.model.*
> ```
> and `composeCompiler { stabilityConfigurationFiles.add(layout.projectDirectory.file("compose_compiler_config.conf")) }` in `build.gradle.kts`. Only list classes that are truly immutable.

---

## 6. Theming from tokens

### Today: a lime placeholder
```kotlin
private val Lime = Color(0xFFC6F432)

@Composable
fun YeahBuddyTheme(darkTheme: Boolean = true, content: @Composable () -> Unit) {
    val colors = if (darkTheme) {
        darkColorScheme(primary = Lime, onPrimary = Color.Black, background = Color(0xFF0E0F11), surface = Color(0xFF17191C))
    } else {
        lightColorScheme(primary = Color(0xFF4A6300))
    }
    MaterialTheme(colorScheme = colors, content = content)
}
```
(`ui/Theme.kt:10-20`)

This is from before the design system existed. Three things are **wrong for the target**: the accent is lime (target: Olympic orange `#FF8A2A`), `darkTheme = true` ignores the phone setting (target: follow the system), and the colours are hard-coded hex instead of coming from `tokens.json`. All three are M01 items:
- "YeahBuddyTheme light + dark from tokens.json, follows system appearance; one orange accent"
- "Design tokens → generated `YeahBuddyTheme` (colors, type, shapes, spacing) + Archivo font bundled"

### Target: generated from `docs/design/tokens.json`
`tokens.json` is the single source of truth for both apps (what tokens are and how they are organised: [design-system.md](design-system.md)). The plan (M01) is a small generator that reads it and writes Kotlin, so nobody types hex codes by hand. The mapping to Material 3 is fixed in `docs/design/design-system.html` › *Platform mapping*:

| Token (dark / light) | Material 3 role | Use |
|---|---|---|
| `background` `#0D1726` / `#F3F6FA` | `background`, `surface` | Screen ground |
| `surface` `#14213A` / `#FFFFFF` | `surfaceContainer` | Cards, rows, tab bar |
| `surfaceRaised` `#1C2C47` / `#E8EEF5` | `surfaceContainerHigh` | Sheets, inputs, selected rows |
| `outline` / `outlineStrong` | `outlineVariant` / `outline` | Dividers / input borders |
| `text` `#EEF2F7` / `#0D1726` | `onBackground`, `onSurface` | Body text |
| `textSecondary` | `onSurfaceVariant` | Supporting text |
| `accent` `#FF8A2A` (both) | `primary` | **Start and Complete only** |
| `onAccent` `#0D1726` | `onPrimary` | Text on orange |
| `error`, `scrim` | `error`, `scrim` | — |
| `textTertiary`, `accentInk`, `warning`, `split.*` | *none in Material* → extended colours | via `YeahBuddyTheme.colors.*` |

Material 3 has no slot for "accent used as text" or the five split hues (push sky, pull meadow, legs lime, core silver, cardio lavender), so the target exposes an **extended** colour object through a `CompositionLocal`, read as `YeahBuddyTheme.colors.split.push`. Type, space, radius and size come the same way: `YeahBuddyTheme.type.numeralXL`, `YeahBuddyTheme.space.lg`, `YeahBuddyTheme.size.touchMin`.

A sketch of the target shape (**not in the repo**; the generator will produce the colour/type values):

```kotlin
@Composable
fun YeahBuddyTheme(
    appearance: Appearance = Appearance.System,          // Profile → Appearance: System / Dark / Light
    content: @Composable () -> Unit,
) {
    val dark = when (appearance) {
        Appearance.System -> isSystemInDarkTheme()        // follow the phone
        Appearance.Dark -> true
        Appearance.Light -> false
    }
    val colors = if (dark) DarkTokens else LightTokens       // generated from tokens.json
    CompositionLocalProvider(LocalYbColors provides colors.extended, LocalYbSpace provides Space) {
        MaterialTheme(
            colorScheme = colors.material,                  // background, primary = accent, …
            typography = YbTypography,                      // Archivo + Roboto, from `type`
            shapes = YbShapes,                              // from `radius`
            content = content,
        )
    }
}
```
- `isSystemInDarkTheme()` reads the system UI mode; changing it in Quick Settings recomposes the app.
- The **Appearance override** (planned, Profile screen) is stored in local settings (shared, M01 "local settings storage") and passed in at the root in `MainActivity`.
- Why follow the system? Research in `docs/design/research-notes.md` §4: light mode reads better in bright gyms and for people with astigmatism. Dark is still the **brand** look (store screenshots, web).

**Type scale.** Display text uses **Archivo**, a variable font with a *width* axis (`wdth`): numerals are condensed (`width: 75`), titles normal (`width: 100`). Body/labels use the platform face (Roboto) so font scaling feels native. In Compose a variable-font axis is set with `FontVariation.Settings(FontVariation.weight(700), FontVariation.width(75f))` on a `Font(R.font.archivo, …)` — supported from API 26, which is our `minSdk`. Map:

| Token | Size/line (sp) | Weight · width | Material slot |
|---|---|---|---|
| `numeralXL` | 64/64 | 700 · 75, tabular | custom (active set weight × reps) |
| `numeralL` | 40/44 | 700 · 75 | `displaySmall` (rest timer) |
| `headlineL` | 34/40 | 700 · 100 | `headlineLarge` (screen titles) |
| `headlineM` | 28/34 | 700 · 100 | `headlineMedium` |
| `titleL` | 22/28 | 600 · 100 | `titleLarge` (card titles) |
| `titleM` · `bodyL` · `bodyM` | 17/22 · 17/24 · 15/20 | Roboto | `titleMedium` · `bodyLarge` · `bodyMedium` |
| `labelL` · `labelM` · `caption` | 16/20 · 13/18 · 12/16 | Roboto | `labelLarge` · `labelMedium` · `labelSmall` |

All sizes are `sp`, so the user's font scale (up to 200%) applies. "Tabular numerals" (`fontFeatureSettings = "tnum"`) keep digits the same width so `62.5` doesn't jiggle when it changes to `65`.

**Shapes.** `radius.xs 4 → Shapes.extraSmall`, `sm 8 → small` (set rows, chips), `md 12 → medium` (buttons, cards), `lg 20 → large` (bottom sheets), `full → CircleShape` (pictogram roundels). "Radius follows hierarchy": small things crisper, big containers softer.

**Sizes.** `size.touchMin = 48` (every tappable thing — use `Modifier.minimumInteractiveComponentSize()` or `heightIn(min = 48.dp)`), `buttonPrimary 56`, `stepper 56`, `setRow 64`.

> **Gotcha — token names in the skill differ from tokens.json.** `.claude/skills/compose-ui` uses `Spacing(xs 4, s 8, m 16, l 24, xl 32)` and `Sizes.minTouch`; `tokens.json` uses `space.xxs 2 … 6xl 64` (with `md = 12`, `lg = 16`, `xl = 20`) and `size.touchMin`. **`tokens.json` wins**; the generator in M01 will use its names. Don't hand-write a `Spacing` class from the skill.

> **Gotcha — orange is rare on purpose.** `primary` = accent. Material's `Button` uses `primary` by default, so a plain `Button("Save")` would be orange. Target rule (design-system.html › Usage rules): only Start workout / Complete set / Finish / the PR moment are orange; Save, Continue, purchases use a neutral filled button. Expect a `YbPrimaryButton` vs neutral button pair in the component layer.

---

## 7. Adaptive layouts and foldables (target)

None of this is built yet (the template has one screen and no navigation). The rules come from `CLAUDE.md` › Conventions, `.claude/skills/compose-ui/SKILL.md` › Adaptive layouts and `tokens.json` › `layout`. Libraries needed (not in `libs.versions.toml` yet): `androidx.compose.material3.adaptive:*`, `material3-adaptive-navigation-suite`, `androidx.window:window`.

**Rule 1: decide by window width, never by device.** A foldable's half, a split-screen window or a tablet are all just "a window of N dp". Android 16+ even ignores orientation locks on large screens.

| Window class | Width | Navigation | Layout |
|---|---|---|---|
| compact | < 600dp | bottom navigation bar | 1 column, 4 grid columns, 20dp margin |
| medium | 600–839 | navigation rail (80dp) | 2 columns / list-detail with list collapsible |
| expanded | 840–1199 | rail | list-detail or supporting pane (list pane 360dp) |
| large | ≥ 1200 | rail | same, content capped at 1200 |

```kotlin
val sizeClass = currentWindowAdaptiveInfo().windowSizeClass   // compose material3-adaptive
```
Read the class at the top and pass a simple flag/enum down. (The exact helper names — e.g. `isWidthAtLeastBreakpoint(...)` — have changed between adaptive library versions; check the version you add.)

**Rule 2: let the Material 3 adaptive scaffolds do the switching.**
- `NavigationSuiteScaffold` — give it the 4 tabs (Today, Workouts, Companion, Profile); it shows a bottom bar on compact and a rail on medium/expanded. Android analogy: like `BottomNavigationView` that turns itself into a `NavigationRailView`.
- `ListDetailPaneScaffold` — Exercises, History, Profile/settings. Phone: list, tap → detail (one pane). Unfolded: list and detail side by side. Navigate with `rememberListDetailPaneScaffoldNavigator()` and let it handle back (predictive back works).
- `SupportingPaneScaffold` — Chat (+ today's plan / memories) and Active session (+ the course of exercises).

**Rule 3: postures.** Read the fold from Jetpack WindowManager:
```kotlin
WindowInfoTracker.getOrCreate(context).windowLayoutInfo(activity)   // Flow<WindowLayoutInfo>
    // .displayFeatures.filterIsInstance<FoldingFeature>()
```
- **Tabletop** = `state == FoldingFeature.State.HALF_OPENED && orientation == HORIZONTAL` (phone half-folded on a bench). Active session / Rest timer: numerals in the top half, steppers + Complete set in the bottom half.
- **Book** = vertical fold → split panes at `folding.bounds`.
- Never put text or a touch target across the fold. Add `space.lg` (16) each side of the hinge.
- Forms (onboarding, paywall, sign-in) are centred at `maxWidth.form` 560dp; the chat column caps at `maxWidth.reading` 680dp.

**Rule 4: folding is a configuration change.** Keep state in the ViewModel/Store so unfolding mid-set never loses the active set. That is why the Store pattern matters here.

Design frames for these: `docs/design/design-system.html` › *Adaptive layouts* (`s-ad-today`, `s-ad-session`, `s-ad-tabletop`, `s-ad-exercises`, …).

---

## 8. Test tags for Maestro

Maestro (the mobile E2E tool) reads the **accessibility tree**. Today our smoke flow `e2e/mobile/flows/smoke_today.yaml` finds things by visible text (`assertVisible: "Server"`), which works on both platforms because the texts match. Once screens have real content, the target convention (`.claude/skills/e2e/SKILL.md` › Selectors) is stable ids:

```kotlin
// Root composable — once (target, M01 item "testTagsAsResourceId on the root")
Box(Modifier.semantics { testTagsAsResourceId = true }) { … }

// Each element
Button(onClick = onRefresh, modifier = Modifier.testTag(TestIds.TODAY_REFRESH)) { … }
```
```yaml
- tapOn: { id: "today_refresh" }   # same line works on iOS (.accessibilityIdentifier)
```
- `testTagsAsResourceId = true` exposes Compose `testTag`s as Android **resource-ids** (what UI Automator and Maestro see). Without it Maestro can't see tags. (In some Compose versions this API needs `@OptIn(ExperimentalComposeUiApi::class)`.)
- `TestIds` is **planned (M01)**: a constants object in `:shared` so Compose and SwiftUI use the *same* strings. Naming: `<screen>_<element>`, snake_case (`today_refresh`, `session_add_set`).
- `testTag` is for tests only — never a substitute for `contentDescription`.

---

## 9. Build, install, run

From the repo root (`CLAUDE.md` › Commands):

```sh
docker compose -f infra/local/docker-compose.yml up -d postgres   # local DB
./gradlew :server:api:run                                         # API on :8080 (keep running)

emulator -list-avds                       # list emulators (yours: Pixel8_API34)
emulator -avd Pixel8_API34 &              # start one in the background
./gradlew :androidApp:assembleDebug       # build the APK → androidApp/build/outputs/apk/debug/
./gradlew :androidApp:installDebug        # build + install on the running emulator/phone
adb shell am start -n app.yeahbuddy/app.yeahbuddy.android.MainActivity   # launch it
```
- `-n <applicationId>/<activity class>`: the applicationId is `app.yeahbuddy`, but the Activity class lives in the **namespace** package `app.yeahbuddy.android`.
- Server down? The Today card shows `Offline: …` — expected, and the smoke flow still passes.

Handy while testing:

| Want | Command |
|---|---|
| Logs from the app | `adb logcat --pid=$(adb shell pidof app.yeahbuddy)` |
| Screenshot | `adb exec-out screencap -p > today-android.png` |
| Switch dark/light | `adb shell cmd uimode night yes` / `no` |
| 200% font | `adb shell settings put system font_scale 2.0` (reset: `1.0`) |
| Fold posture | Emulator › Extended controls › Virtual sensors › Posture (Pixel Fold AVD) |
| Smoke E2E | `cd e2e/mobile && maestro test flows/smoke_today.yaml` |
| Lint | `./gradlew :androidApp:lintDebug` (Spotless/detekt are M01 items, not set up) |

---

## 9b. Sign-in screens (M02): the root screen follows `SessionState`

No Navigation graph decides "welcome or app?" — the shared `SessionStore.state` does. `ui/root/RootRoute.kt` is one
`when (session)`:

| `SessionState` | Screen | File |
|---|---|---|
| `Loading` | empty background (a few ms) | `RootRoute.kt` |
| `Welcome` | 3 pages: Get started → Continue → Get started / Skip / I already have an account | `ui/welcome/WelcomePager.kt` |
| `Ready` | the 4-tab `AppShell` (Profile → `ui/profile/AccountSection.kt`: Save your progress, Sign out) | — |
| `NeedsConsent` | "One last step" (16+, Terms & Privacy, optional marketing; no Back) | `ui/auth/ConsentScreen.kt` + `ConsentViewModel` |
| `NeedsSignIn` | "Please sign in again" | `ui/auth/SignInAgainScreen.kt` |

Create account / Sign in are a tiny back stack inside `RootRoute` (`rememberSaveable` + `BackHandler`); Save your
progress is a `ModalBottomSheet` (`SaveProgressSheet.kt`). *Android analogy:* like observing a `LiveData<AuthState>` in
`MainActivity` and swapping the root fragment — but the state lives in shared Kotlin, so iOS swaps its views the same way.

**Firebase, dev only:** `android/auth/FirebaseSetup.kt` builds `FirebaseOptions` in code for the `demo-yeahbuddy`
project and calls `useEmulator("10.0.2.2", 9099)` (10.0.2.2 = your Mac from the emulator). `FirebaseAuthGateway.kt`
implements the shared `AuthGateway`; `FirebaseErrorMapping.kt` turns Firebase exceptions into `AuthOutcome`
(never a crash). The fake Google/Apple dialog lives in `src/dev/` only, so it can't ship in prod; staging/prod use
`UnavailableAuthGateway` until real Firebase projects exist (M19). Try it: [run-the-apps.md](run-the-apps.md) §6.

## 9c. M04 + M05: the Android code that exists now

> **Status (after M05).** Sections 1–9b above were written at M01–M03 and still explain the build, Koin and theming. The repo is no longer a template: it has onboarding, a Profile tab, a Workouts tab, a full workout session and a rest timer. This section is the map of that code. For the cross-platform story of each feature, see [how-it-all-works.md](how-it-all-works.md) §5.3 (onboarding, consent, profile) and §5.6 (workout logging). Here we go deeper on the Android side only.

All paths below start at `androidApp/src/main/kotlin/app/yeahbuddy/android/`.

### 9c.1 The root decides what you see

`ui/root/RootRoute.kt` is still one `when (session)` (see §9b). M04 added one more switch inside `SessionState.Ready`:

```
Ready ──► needsOnboarding?  yes ► OnboardingRoute()          (instead of the tabs)
                            no  ► AppShell (4 tabs) + ReconsentPrompt on top when showReconsent
```
- `needsOnboarding` and `showReconsentPrompt` are `StateFlow`s in `ui/root/RootViewModel.kt`, both taken from the shared `OnboardingGate` (see [kmp-project-guide.md](kmp-project-guide.md) §8b). Android analogy: a `LiveData<Boolean>` that `MainActivity` uses to pick the start fragment.
- While the re-consent prompt shows, the whole shell is wrapped in `Modifier.clearAndSetSemantics {}`. The shell stays composed (it keeps its tab and its open workout), but TalkBack can no longer reach it. Without this, TalkBack still read the tabs behind a modal.
- `AppShell` (`ui/shell/AppShell.kt`) now takes an `activeWorkout` slot: `ActiveWorkoutRoute(content = ...)` wraps the tabs and hands them a `miniBar` composable to place above the tab bar. See 9c.6.
- Many composables take their heavy parts as **slots** (`todayContent`, `onboarding`, `reconsent`, `activeWorkout`) so unit tests can swap Koin-backed screens for stand-ins.

### 9c.2 Onboarding (`ui/onboarding/`)

| File | What it does |
|---|---|
| `OnboardingViewModel.kt` | Thin wrapper over the shared `OnboardingStore` (created with `viewModelScope`, same rule as §4). One forwarder function per intent (`onGoalSelected`, `onTrainingDayToggle`, `onInjuryToggle`, `onHeightChange` ...). `state: StateFlow<OnboardingUiState>` and `events: Flow<OnboardingEvent>` come straight from the store. Rotation keeps the answers; process death starts at question 1. |
| `OnboardingRoute.kt` | Collects state, renders the step for `state.step`, and owns Back (`BackHandler` goes to the previous question). The health-consent screen sits between "Where do you train?" and the injury question. |
| `QuestionScaffold.kt` | The shared frame of every question: progress, title, content, Continue / Skip. |
| `ChoiceSteps.kt` | Goal, experience and location: lists of `YbOptionCard`. |
| `ScheduleStep.kt` | Days per week (`YbStepper`), day toggles (`YbChip`), session length (`YbSegmented`). |
| `InjuriesStep.kt`, `InjuryLabels.kt` | s-injuries: the body map plus a chip per picked joint with an optional note. |
| `BodyMapCanvas.kt` | The tappable body (next paragraph). |
| `BodyStatsStep.kt`, `BodyStatsInput.kt` | Height, weight (kg/lb switch), age, sex. `BodyStatsInput` parses what you type (comma or dot) into `Double?`; an empty box is `null`, meaning "unknown". |

**`BodyMapCanvas` (the interesting one).** It uses two layers inside one `Box`:
1. `Figure(...)`: a `Canvas` that paints the 120 x 240 figure from the shared `BodyMap` table. It has `clearAndSetSemantics {}`, so TalkBack ignores the drawing.
2. One `JointToggle` per `BodyMapRegion`, absolutely positioned on top, each a 48 dp `Modifier.toggleable(role = Role.Checkbox)` with `stateDescription`. TalkBack therefore finds each joint as a checkbox ("Left knee, selected"), and Maestro can tap it by test id.

*Android analogy:* a custom `View` that draws a picture, plus an `ExploreByTouchHelper` that exposes virtual child views. In Compose you do not write the helper: you put real (invisible) nodes on top. The shared table guarantees the 48 dp squares never overlap at 2 dp per unit. The front view is mirrored: your left is the screen's right, and the R / L letters under the feet say so.

### 9c.3 Health consent (`ui/consent/`)

`HealthConsentScreen.kt` + `HealthConsentViewModel.kt` (wraps the shared `HealthConsentStore`; loads the privacy-policy link from `GET /v1/config`, and if you are offline the link is just not shown). The same screen is used in **three places**: inside onboarding, from Profile (before editing body stats, or to turn AI use back on), and as the dismissible re-consent prompt over the app after the policy text changed. It has an unticked "I'm 16 or older" box when age is not confirmed yet; "I agree" stays disabled until ticked. Nothing is pre-ticked.

### 9c.4 Profile: list-detail (`ui/profile/`)

| File | What it does |
|---|---|
| `ProfilePane.kt` | The scaffold. `rememberListDetailPaneScaffoldNavigator<ProfileDestination>()` + `NavigableListDetailPaneScaffold`: one pane on a phone (Back returns to the list), two panes when the window is wide, with Account open by default. Also runs the store's one-time events (a save closes its editor; tapping body stats without a current consent opens the consent screen over the pane; a refused value shows a message). |
| `ProfileScreen.kt` | The list (`s-profile`): grouped `YbList` rows with the current value on the right. |
| `AccountDetail.kt`, `AccountSection.kt` | Units, Appearance (a `YbSegmented` of System/Dark/Light), save-progress and Sign out. |
| `BodyStatsDetail.kt`, `TrainingDetail.kt`, `PrivacyDetail.kt` | Editors for body stats, training days, and Privacy and data (turn AI use off = withdrawal). |
| `DetailScaffold.kt`, `ProfileFormat.kt` | Shared detail frame; value formatting (kg/lb, ft-in). |
| `ProfileViewModel.kt` | Wraps `ProfileStore` **and** `AppearanceStore`. It also owns the `ViewModelStore` of the consent screen it opens, so that screen opens unticked next time. |

*Android analogy:* `ListDetailPaneScaffold` is the Material 3 successor of `SlidingPaneLayout`. See §7 for the rules on window size.

### 9c.5 Appearance: store, theme and edge-to-edge

`AppearanceStore` (shared, `settings/`) holds `Appearance.SYSTEM | DARK | LIGHT` in `AppSettings`. `MainActivity.kt` does two things with it:
```kotlin
val appearance by appearanceStore.appearance.collectAsStateWithLifecycle()
val dark = appearance.isDark(isSystemInDarkTheme())      // ui/theme: maps the choice to a Boolean
DisposableEffect(dark) { enableEdgeToEdge(statusBarStyle = SystemBarStyle.auto(...) { dark }, navigationBarStyle = ...) }
YeahBuddyTheme(darkTheme = dark) { RootRoute() }
```
Why call `enableEdgeToEdge` again: the status-bar and nav-bar icon colours were chosen from the **system** theme at startup. If you pick Light while the phone is Dark, the icons would be white on a light background. Re-applying the style whenever `dark` changes fixes it. (The old gotcha "theme ignores the phone's dark/light" in §11 is gone: `darkTheme` now follows this.)

### 9c.6 New design-system components (`ui/components/`)

| Component | What it is | TalkBack |
|---|---|---|
| `YbSegmented` | A segmented control (design `.seg`), never orange. | Each segment is a radio button, at least 48 dp tall. |
| `YbStepper` | 56 dp round - / + around a big number and unit (onboarding days; the same look logs sets). | Value is a polite live region, so changes are read. |
| `YbOptionCard` | One answer of a single-choice question: icon, title, detail, radio dot. | The whole card is one radio button. |
| `YbChip` | 32 dp chip in a 48 dp target; `WARNING` colours a picked injury; `selected` makes it a toggle. | Read as a checkbox. |
| `YbList` | Inset grouped list (`YbListGroup`, rows with value + chevron). | - |

Rule from the design system: colour is never the only signal (a radio dot or a check icon backs it), and orange is only for Start / Complete.

### 9c.7 Workouts tab and programs (`ui/workout/`)

`WorkoutsTab.kt` is the tab: a `+` (start an empty workout) and a **Programs | Exercises** switch. Each side keeps its own state (scroll, open item) while the other is shown, through `SaveableStateHolder` (like keeping two fragments alive instead of recreating them). Programs: `ProgramListScreen.kt` (grouped by split; "No programs yet" is a designed state), `ProgramDetailScreen.kt` (exercises, the weight to lift next time, the orange Start), `ProgramsViewModel.kt` (`ProgramListViewModel` and `ProgramDetailViewModel`, over the shared `ProgramRepository` and `WorkoutRepository`). Exercises is the M03 library.

### 9c.8 The session overlay, mini bar and predictive back

The open workout is **app-wide**, not owned by a screen:

- `SessionViewModel` (`ui/workout/SessionViewModel.kt`) does not create a store. It forwards to the ONE `ActiveWorkoutStore` (a Koin `single` that `YeahBuddyApp.onCreate` creates at process start). So the mini bar, session and Start buttons all see the same workout.
- `ActiveWorkoutRoute` (in `ActiveWorkoutHost.kt`) is the **only** place that collects `ActiveWorkoutStore.events` (a `Channel` delivers each event to one collector). It turns events into UI: `Opened` expands, `AlreadyActive` shows "Resume / Discard", `PrAchieved` shows the celebration for 4 s, `ConfirmFinish` opens the finish sheet, `Finished` opens the summary and then (once) the notification prompt.
- `ActiveWorkoutHost` (stateless) draws two states over the tabs: **expanded** = full-screen `AdaptiveSession` in an `AnimatedVisibility` slide; **collapsed** = the 64 dp `MiniBar` above the tab bar on every tab. `expanded` is a `rememberSaveable` Boolean.
- **Predictive back:** the manifest sets `android:enableOnBackInvokedCallback="true"`. While expanded, `PredictiveBackHandler { progress -> ... }` collects the gesture progress into `backProgress`, and a `graphicsLayer` shrinks the session up to 10 percent toward the bottom (where the mini bar is). Finishing the gesture calls `onCollapse()`; cancelling it resets the scale. Nothing is lost because the workout lives in the store and DB. Android analogy: `OnBackPressedCallback` with `handleOnBackProgressed`.
- **Notification tap:** `workout/OpenSessionRequests.kt` is a Koin `single` with `pending: StateFlow<Boolean>`. `MainActivity` calls `openSession.handle(intent)` in `onCreate` (cold start) and `onNewIntent` (already running); `ActiveWorkoutRoute` expands the session when a workout is loaded, then `consume()`s. It is a StateFlow, not an event, so a request made before the screen is composed still waits.

Session screens (all in `ui/workout/`):

| File | What it does |
|---|---|
| `SessionScreen.kt` | The phone layout: top bar, course strip (dots per exercise), exercise header, `CurrentSteppers`, set table, "Complete set". `SessionOverlays` puts the rest panel and sheets on top. |
| `SessionLayouts.kt` | `AdaptiveSession`, see 9c.9. |
| `SessionUi.kt`, `SetRow.kt`, `Stepper.kt` | Display helpers. `SetRow`: done / current / upcoming looks, a TalkBack custom action "remove set". `Stepper`: 56 dp buttons around a 64 sp numeral; tapping the number opens a number keyboard. |
| `AddSwapSheet.kt` | One sheet, two jobs (Swap / Add), reusing the offline exercise search in its own ViewModel instance. |
| `RestPanel.kt` | The rest sheet: big countdown, -15 s / +15 s / Skip rest, "Next: ...". Tapping the dimmed session pushes it aside and a 64 dp rest bar stays above Complete set. Everything is display-ready from the shared `RestState`. |
| `PrCelebration.kt` | The orange medal card and a haptic. Shown on top of the session; with system "Remove animations" it just appears. It must be drawn **above** the rest overlay (a bug found in E2E). |
| `FinishSheet.kt` | "Finish workout?": says exactly what is lost; copy comes from the shared `FinishConfirm`. |
| `SummaryScreen.kt`, `SummaryViewModel.kt` | Volume, sets, minutes, PRs with the previous best, calories always labelled "estimated". |
| `NotificationPrompt.kt` | After the first finished workout only: shows a lock-screen alert, then `rememberLauncherForActivityResult(RequestPermission())` for `POST_NOTIFICATIONS` (Android 13+). "Not now" just closes; the rest alarm still buzzes without permission. |

### 9c.9 Adaptive layouts and the tabletop posture

`SessionLayouts.kt` decides the layout from the **window**, never the device:
```kotlin
val info = currentWindowAdaptiveInfo()
val expanded = info.windowSizeClass.isWidthAtLeastBreakpoint(WindowSizeClass.WIDTH_DP_EXPANDED_LOWER_BOUND)
val layout = sessionLayout(expanded, info.windowPosture.isTabletop)   // TABLETOP > EXPANDED > COMPACT
val fold = info.windowPosture.hingeList.firstOrNull { ... }?.bounds
```
- `windowPosture` is Material 3 adaptive's wrapper over Jetpack WindowManager's `FoldingFeature` (`HALF_OPENED` + horizontal fold = tabletop). So the code in §7 "Rule 3" is real now, but through `windowPosture`, not by hand.
- **TABLETOP:** top half is output only (big "80 kg x 8" or the rest countdown), bottom half has all controls. `FoldColumn` / `FoldRow` keep a gap on each side of the hinge so nothing sits on the crease.
- **EXPANDED (840 dp and up):** the course becomes a left supporting pane; logging stays on the right.
- Folding is a configuration change, but all state is in the store, so the active set is never lost.

### 9c.10 The rest timer, step by step (`workout/`)

Shared `ActiveWorkoutStore` decides *when* a rest ends and saves the end time in the DB. It calls the `RestAlarm` interface (`shared/.../platform/RestAlarm.kt`). Android's implementation:

```
ActiveWorkoutStore ─ schedule(endsAtMs, title, body) ─► AndroidRestAlarm
    1. RestNotifications.clearAlert()            remove an old "Rest done"
    2. RestAlarmFallback.set()                   AlarmManager backup (first, so it exists even if step 3 fails)
    3. startForegroundService(RestTimerService)  the exact timer
```

| File | Role |
|---|---|
| `AndroidRestAlarm.kt` | Implements `RestAlarm`. Koin: `restAlarmModule` in `YeahBuddyApp.kt` is listed **last**, so it replaces the shared no-op (a later definition of the same type wins in Koin). `cancel()` stops the alarm, the service and the alert. Catches `IllegalStateException`: Android 12+ refuses to start a foreground service from the background, and the backup alarm covers that. |
| `RestTimerService.kt` | Foreground service with `foregroundServiceType="shortService"` (manifest). `run()` calls `startForeground` at once (Android demands it within seconds), takes a `PARTIAL_WAKE_LOCK` for the remaining time plus 10 s, and posts a `Handler` that fires at the end. `onTimeout()` is called by Android 14 after about 3 minutes: it hands the rest of the wait to the alarm and stops. `START_NOT_STICKY`: after process death, `ActiveWorkoutStore` restores the rest itself. The notification's Skip button sends `ACTION_SKIP` here, which calls `onSkipRest()`. |
| `RestAlarmFallback.kt` | `AlarmManager.setAndAllowWhileIdle(RTC_WAKEUP, ...)`: needs no exact-alarm permission and fires in Doze, maybe a bit late. `RestAlarmReceiver` (same file, declared in the manifest, `exported=false`) posts the alert. Same request code means a new alarm replaces the old. Whoever fires first wins; the other re-posts silently because of `setOnlyAlertOnce`. |
| `RestNotifications.kt` | Two **channels**: `rest_timer` (high importance, "Rest done" with sound, vibration, lock-screen visible) and `rest_timer_running` (low, the quiet ongoing countdown the service must show). Created in `YeahBuddyApp.onCreate`. If notifications are off, `buzzAndRing` still vibrates and plays the sound with *notification* usage (so silent mode and Do Not Disturb still win). |
| `RestAlert.kt` | `data class (endsAtMs, title, body)` carried in Intent extras between the three classes. |

**PendingIntents are all `FLAG_IMMUTABLE | FLAG_UPDATE_CURRENT`.** Immutable means another app that got hold of the intent cannot change where it goes (required on Android 12+ unless you need mutability). The tap-to-open intent uses `SINGLE_TOP | CLEAR_TOP` so the running `MainActivity` gets `onNewIntent` instead of a second copy. Manifest permissions added in M05: `POST_NOTIFICATIONS`, `FOREGROUND_SERVICE`, `WAKE_LOCK`, `VIBRATE`.

Check it on a device: [run-the-apps.md](run-the-apps.md) §8 (`assert-rest-notification.sh`).

### 9c.11 Tests for this code (Robolectric)

Run: `./gradlew :androidApp:testDevDebugUnitTest`. Tests live in `androidApp/src/test/kotlin/app/yeahbuddy/android/` (`ui/onboarding`, `ui/profile`, `ui/workout`, `workout/`, ...). Robolectric runs Android on the JVM; `src/test/resources/robolectric.properties` sets `application=android.app.Application` (so tests do not boot Koin and Sentry) and `sdk=36`. `unitTests.isIncludeAndroidResources = true` in `build.gradle.kts` lets tests read resources.

**Native graphics for semantics.** Compose's `onNodeWithTag` sees *every* node, including ones hidden under a dialog. TalkBack does not. `src/test/.../testing/AccessibilityTree.kt` has `accessibleLabels(view)`, which asks the real accessibility node provider what is visible. That only works with `@GraphicsMode(GraphicsMode.Mode.NATIVE)` because Compose works out "what is covered" with `android.graphics.Region`, which Robolectric's default LEGACY mode only fakes (nothing is ever covered). `PrAndPromptTest.kt` uses it to prove the PR banner is reachable above the rest overlay. Service and alarm tests (`RestTimerServiceTest`, `AndroidRestAlarmTest`, `RestNotificationsTest`, `OpenSessionRequestsTest`) use Robolectric's shadows of `AlarmManager` and notification manager.

## 10. Do it yourself: add a new screen

Example: a "Settings → About" screen that shows the server's `minAppVersion`. Bottom-up, as in kmp-project-guide §7.2.

1. **Shared Store.** In `shared/src/commonMain/kotlin/app/yeahbuddy/about/AboutStore.kt` write `data class AboutState(...)` and `class AboutStore(api: ApiClient, scope: CoroutineScope = MainScope())` exposing `val state: StateFlow<AboutState>` and `fun close()`. Copy the shape of `TodayStore.kt` (remember to rethrow `CancellationException`).
2. **Test it.** `shared/src/commonTest/.../about/AboutStoreTest.kt` with a Ktor `MockEngine` (see `unit-testing` skill). Run `./gradlew :shared:jvmTest`.
3. **Register for iOS.** `factory { AboutStore(api = get()) }` in `SharedModule.kt`, and `fun aboutStore(): AboutStore = get()` in `shared/src/iosMain/.../IosKoin.kt`.
4. **ViewModel.** `androidApp/src/main/kotlin/app/yeahbuddy/android/ui/AboutViewModel.kt`:
   ```kotlin
   class AboutViewModel(api: ApiClient) : ViewModel() {
       private val store = AboutStore(api, viewModelScope)   // viewModelScope, not the Koin factory
       val state = store.state
   }
   ```
5. **Koin.** In `YeahBuddyApp.kt`: `module { viewModelOf(::TodayViewModel); viewModelOf(::AboutViewModel) }`.
6. **Route + Screen.** `AboutRoute(viewModel = koinViewModel())` collects with `collectAsStateWithLifecycle()` and calls `AboutScreen(state, modifier)`. `AboutScreen` takes only values/lambdas, reads colours from `MaterialTheme.colorScheme`, and puts `Modifier.testTag("about_version")` on the key text.
7. **Strings.** Create `androidApp/src/main/res/values/strings.xml` (if it still doesn't exist) and use `stringResource(R.string.about_title)`.
8. **Previews.** `@PreviewLightDark @PreviewFontScale` with a hand-built `AboutState(...)`. Check them in Android Studio's preview pane.
9. **Show it.** Until navigation exists (M01 4-tab shell), temporarily call `AboutRoute()` from `MainActivity.setContent { }` to see it.
10. **Run and check.** `./gradlew :androidApp:installDebug`, look at it in dark and light, at 200% font.
11. **E2E.** Add `e2e/mobile/flows/about.yaml` with `- assertVisible: { id: "about_version" }`; run with Maestro.

---

## 11. Gotchas summary

| Gotcha | Why / fix |
|---|---|
| Adding `kotlin("android")` | AGP 9 compiles Kotlin itself → build error. Use only `com.android.application` + `kotlin.plugin.compose`. |
| `BuildConfig` not found | AGP 9 turns it off; `buildFeatures { buildConfig = true }`. |
| App can't reach `localhost:8080` | In the emulator, `localhost` is the emulator. Use `10.0.2.2`. |
| Using Koin's `TodayStore` factory on Android | It runs in `MainScope()` and never gets cancelled. Build the Store inside the ViewModel with `viewModelScope`. |
| `collectAsState()` | Collects in the background too; use `collectAsStateWithLifecycle()`. |
| Shared classes make composables "unstable" | Stability config file (target), don't copy the classes. |
| `padding` before `clickable` | Shrinks the tap area. Size → clip → background → clickable → padding. |
| Plain `Button` is orange once primary = accent | Use the neutral button for non-Start/Complete actions. |
| Status-bar icons wrong after picking Light/Dark in Profile | Re-call `enableEdgeToEdge(SystemBarStyle.auto…)` when the appearance changes (§9c.5). |
| TalkBack reads tabs behind a modal | Wrap the background in `clearAndSetSemantics {}` while the modal shows (§9c.1). |
| Robolectric test "sees" a hidden node | Use `accessibleLabels` + `@GraphicsMode(NATIVE)` (§9c.11). |
| Foreground service refused from background (Android 12+) | Catch `IllegalStateException`; the AlarmManager backup alerts (§9c.10). |
| Mutable `PendingIntent` | Always `FLAG_IMMUTABLE` unless you must edit it. |
| Layout from `Configuration.orientation` | Wrong on foldables/multi-window; use window size class. |
| `testTag` not visible to Maestro | Set `testTagsAsResourceId = true` on the root. |

---

## 12. Check yourself

1. Why is there no `org.jetbrains.kotlin.android` plugin in `androidApp/build.gradle.kts`, and where does the Compose compiler version come from?
2. `TodayViewModel` creates `TodayStore(api, viewModelScope)` itself instead of asking Koin for a `TodayStore`. What would go wrong if it used the Koin factory?
3. What does `10.0.2.2` mean, and what URL would a real Pixel on your Wi-Fi need?
4. Which Material 3 colour role does the `accent` token map to, and why does that make a plain `Button("Save")` a design bug?
5. A Pixel Fold is half-open, hinge horizontal, on a bench. Which `FoldingFeature` values tell you that, and what goes in the top half of the Active session?
6. Maestro can't find `id: "today_refresh"` even though you added `Modifier.testTag("today_refresh")`. What is missing?

Next topics to `/explain`: Compose stability & strong skipping · Material 3 adaptive scaffolds · WindowManager postures · Koin vs Hilt in depth.

## M06 addendum: background sync on Android
`androidApp/.../sync/` holds `SyncWorker` (a WorkManager `CoroutineWorker` that calls the shared `SyncScheduler`) and `AndroidConnectivity`. Jobs: `sync` (10 s after a change), `sync_now` (expedited), `sync_periodic` (12 h). Profile > Account shows "Last backed up …", the sign-out dialogs and the ownership sheet. Details: [sync-across-devices.md](sync-across-devices.md).
