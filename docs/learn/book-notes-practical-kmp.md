# Book notes: "Practical Kotlin Multiplatform" (Joe Birch) vs YeahBuddy

A learning guide for the owner. It compares what the book recommends with the choices YeahBuddy made, topic by topic.

- **Page numbers** are PDF page numbers, which match the printed numbers in your copy (e.g. "p223").
- Everything is **paraphrased**. Open the book at the page to read the original.
- **Book's age:** no publication date or Kotlin version is printed. The code shows it is recent (2026-era): `compileSdk = 37` (p217), the AGP `androidMultiplatformLibrary` plugin (p58, p216), and Navigation 3 `NavKey`/back stack (p628). So it is current with our AGP 9 setup. The author warns that versions and tooling will drift (p36).
- **What the book builds:** a journalling app ("Jrnl"). It has native Compose and SwiftUI UIs over shared logic (p33-p39). The backend is **Firebase over REST**, not an SDK (p56).
- **Legend:** ✅ same as us, ⚠️ different.

---

## TL;DR: what to change in YeahBuddy (max 7)

1. **Keep SKIE.** The book also uses it (p217, p223). It never shows a no-library setup, and it never mentions KMP-NativeCoroutines or Swift export. See Topic 1 for the full answer.
2. **Hold tokens in Keychain and EncryptedSharedPreferences, never plain prefs.** The book keeps the access token, refresh token and email in plain SharedPreferences and NSUserDefaults (p446-p451). Don't copy that. Firebase Auth's own SDK (planned M02) already stores tokens safely. Anything else secret should go behind an interface backed by the Keychain and Android Keystore.
3. **Make sure iOS stops the Store's work when the screen goes away.** The book puts a KMP `ViewModel` in SwiftUI `@State` (p811-p812, p815) and never says how its scope gets cancelled on iOS. We already call `store.close()` in `deinit`. Keep that rule, and add a test or checklist item for it.
4. **Consider one injected `AppDispatchers`-style wrapper if our `ioDispatcher` injection spreads.** The book wraps io, main and default dispatchers in one class (p227-p228), with `UnconfinedTestDispatcher` in tests (p315). We inject one `ioDispatcher`, which is fine for now. Revisit only if it gets repetitive.
5. **Keep our offline-first outbox; do not copy the book's cache.** The book's cache is "fetch from network, delete all, save all" (p349). Its own text says this is the simple version (p349-p350). Our DB-as-source-of-truth with an outbox (M05-M06) is the stronger design.
6. **Keep fakes over mocks.** The book uses the Mokkery mocking library (p217, p258-p260). Mocks check *calls*, fakes check *behaviour*, and fakes survive refactors better. No change needed, just don't get pulled the other way.
7. **Add an explicit rule for dates.** The book keeps date formatting in each UI (p654-p656 Android; p953 iOS) and only uses kotlinx-datetime for `Clock` (p256). We already inject `Clock`. Add "format dates in the UI, store and send UTC `Instant`" to the architecture skill.

Nothing in the book says "stop using X". The main verdict: **our architecture is the same family as the book's, with a stronger data layer**.

---

## Reading guide: which chapters for which milestone

The book is about **one feature set** (auth + a CRUD list). It is a good fit for M01-M07 only. M08 onward (billing, AI chat, SSE, notifications, email, privacy, store launch) is not covered at all. Use the official docs there.

| Milestone | Read in the book | Why / how to use it |
|---|---|---|
| **M01** Foundation | p41-p46 (project wizard and layout), p216-p224 (shared module build file), p801-p803 (Xcode run-script phase) | Compare with our `shared/build.gradle.kts` and `iosApp/project.yml`. Same `embedAndSignAppleFrameworkForXcode` idea. |
| **M02** Accounts | p56-p67 (Ktor client setup), p246-p257 (repository, token refresh), p294-p312 (form state, validation, errors), p445-p452 (prefs). Skip p62-p147 endpoint by endpoint | Book uses Firebase REST by hand. We use the native SDK, so read only for the *shape* of sign-in state and error mapping (p297-p299). |
| **M03** Exercise library | p329-p354 (Room entity, DAO, repository + cache), p378-p385 (use cases) | Read to see a cache. Ours uses SQLDelight and ETag/304, so skim. |
| **M04** Onboarding & profile | p294-p312 (form state, per-field validation `isFormValid()`) | Good template for onboarding forms in a Store. |
| **M05** Workout logging | p329-p354, p390-p403 (feed state, events, side effects), p404-p416 (testing a ViewModel) | Read the "state + events + side-effects" split (p390-p393). Ignore its cache strategy. |
| **M06** Sync | Nothing real. p346-p354 shows a cache only, no outbox | Do not rely on the book. Use our `kmp-architecture` skill. |
| **M07** Today dashboard | p390-p403 (list screen state), p662-p690 (Compose list), p884-p920 (SwiftUI list) | UI patterns only. |
| **M08-M14** Billing, AI, chat, notifications | Only the platform-interface idea: `expect fun provideSettings()` and `platformModule()` (p450-p452, p504-p507) | The book has no billing, SSE streaming or push. |
| **M15-M16** Email, import/PDF | Nothing | |
| **M17** Privacy & data rights | p448-p449 (clear everything on sign-out) | Only the sign-out wipe. Account deletion is in p136-p146. |
| **M18-M19** Analytics, launch | Nothing (no CI, no release chapter) | |

---

## Topic 1: iOS interop and Swift (your main question)

### What the book does
- **Uses SKIE** and enables it in the shared module's build file (p217, p223). Two settings: `coroutinesInterop` (p223) turns `suspend` functions and `Flow` into things Swift can `await` and observe; `enableSwiftUIObservingPreview` (p223) generates SwiftUI helpers.
- **Reading state in Swift:** SKIE's SwiftUI **`Observing(viewModel.uiState) { state in ... }`** view (p816, p918 and every screen after). It re-renders the content when the Kotlin `StateFlow` changes.
- **One-shot events:** SKIE's **`.collect(flow: viewModel.navigationCommands) { command in ... }`** modifier (p819).
- **Sealed classes:** plain `is` / `as!` casts (p820, p917, p964), for example `case is FeedAlert.DeleteItem:`. The book does **not** use SKIE's `onEnum(of:)`. We do, and ours is safer (see below).
- **Calling Kotlin from Swift:** a hand-written `KoinIOS` bridge class (p509-p510) that exposes each ViewModel, because Swift can't call Koin's generic `get<T>()`. A global `let koin = KoinIOS()` in Swift (p811).
- **Naming:** it opts into `@ObjCName` (p223-p224) to rename Kotlin types for Swift.
- **Cancellation:** the book never discusses it. It does not say how a ViewModel's scope is cancelled when a SwiftUI view disappears.
- **What is not in the book:** KMP-NativeCoroutines (zero mentions), Swift export (zero mentions), and plain Objective-C export with hand-written wrappers. It does not compare options or explain why it picked SKIE.

### What YeahBuddy does
SKIE 0.10.16. `for await state in store.state` (a `StateFlow` as an `AsyncSequence`), `suspend` becomes `async throws`, and `onEnum(of:)` for sealed types. The Swift model is `@Observable` and calls `store.close()` in `deinit`.

### Verdict: ✅ same tool, ⚠️ different usage
We both use SKIE. We use its stable core (`AsyncSequence`, `onEnum`). The book also uses the preview SwiftUI helpers (`Observing`, `.collect`), which are labelled "preview" in the book's own setting name (p223).

### Direct answer to "do we need SKIE or can it work without a third-party library?"
- **The book gives no no-library path.** It simply uses SKIE. So the book can't settle this for us.
- **From my own knowledge, not the book (verify before relying on it):**
  - Without SKIE, plain Kotlin-to-Objective-C export still works. Swift sees a `suspend` function as a completion-handler function that can also be called as `async`. But cancellation is weak, and a `Flow` becomes an opaque type that you must collect by writing your own `FlowCollector`. Sealed classes lose exhaustive `switch`. Kotlin enums and default arguments also come out clumsy.
  - **Swift export** is JetBrains' own future replacement. I'm not sure how complete it is at Kotlin 2.4. Check the Kotlin docs before depending on it.
- **Recommendation: keep SKIE.** It is the least code for the most safety (cancellation, exhaustive enums). The cost is one more third-party plugin, and SKIE can lag new Kotlin versions. Mitigation: pin the version, and keep the Swift-facing API small (Stores with named functions and `StateFlow`), so replacing SKIE later means changing a few Swift files, not the shared code.

---

## Topic 2: Project structure and modules

| | Book | YeahBuddy | Verdict |
|---|---|---|---|
| Created with | Android Studio KMP wizard, "Do Not Share UI" for iOS (p41-p44) | Hand-built template, XcodeGen for iOS | ⚠️ ours is more reproducible |
| Gradle modules | `androidApp`, `sharedLogic`, `iosApp` from the wizard (p45-p46), **plus** an extra `:firebase` KMP module for networking (p57), **plus** Android UI sub-modules per feature (authentication, dashboard, feed, settings, composer; p512, p542, p639, p650, p714, p753) | One `:shared` module split by packages; `:androidApp`; `:server:api` | ⚠️ |
| Source sets | `commonMain`, `androidMain`, `iosMain` (p46); `commonTest` | Same, plus `jvmMain` for the server and fast tests | ✅ |
| Android library plugin | `androidMultiplatformLibrary` (p216) | `com.android.kotlin.multiplatform.library` (AGP 9) | ✅ |
| iOS framework | **One umbrella XCFramework** `JrnlKit`, static, linker flag `-lsqlite3` (p217-p218) | One static framework `Shared`, `-lsqlite3` | ✅ |
| Xcode integration | **Gradle run-script phase** calling `embedAndSignAppleFrameworkForXcode`, plus Framework Search Paths (p801-p803). No CocoaPods, no SPM | Same script and search paths, via `project.yml` | ✅ |
| Build secrets | **BuildKonfig** plugin generates a multiplatform `BuildConfig` from `local.properties` (p222) | `gradle.properties` / `Config.xcconfig` | ⚠️ |

**Recommendation:**
- **Keep one `:shared` module.** The book itself uses just two shared modules (`firebase` + `sharedLogic`) and says you can share as much or as little as you like (p40). Our package split is enough. Split later only if build times hurt, as our skill already says.
- **Consider BuildKonfig later** if build-time constants (API keys, flags) multiply. Reason: it is one place that feeds both Android and iOS.
- **Keep XcodeGen.** The book's manual Xcode clicks (p801-p803) are exactly what `project.yml` automates.
- **Android sub-modules per feature:** the book does this for UI, but we have only one Android app module. Consider only when the app is big.

---

## Topic 3: Architecture

| | Book | YeahBuddy | Verdict |
|---|---|---|---|
| Shared presentation | **Shared KMP ViewModels** that extend `androidx.lifecycle.ViewModel` in `commonMain` (p219, p233, p300), used directly by both apps | **Shared Store** (plain class + injected `CoroutineScope`), wrapped by an Android `ViewModel` and an iOS `@Observable` | ⚠️ |
| Layers | repository interface + data implementation (p246, p346) → **use case** (`UseCase<T, Params>` with `suspend fun run`, p225) → ViewModel | repository → rules → Store | ⚠️ |
| State | One immutable `data class` state in a `MutableStateFlow`, exposed as `StateFlow` (p301); update with `.copy()` (p303) | Same, `_state.update { it.copy(...) }` | ✅ |
| Events in | One `handleEvent(sealed class)` with a `when` (p301, p310) | Named intent functions or a sealed `Intent` | ✅ (both allowed) |
| One-shot events | `Channel` + `receiveAsFlow()` (p235) for navigation; a "side effect" sealed class for others (p393) | `Channel` + `receiveAsFlow()` | ✅ |
| Alerts | Part of the state (`alert: FeedAlert?`), so they survive rotation (p391-p392) | Same advice | ✅ |
| Navigation | Shared `NavigationViewModel` + `NavigationCommand`/`Destination` sealed classes (p229-p236); it auto-navigates when the token appears or disappears (p234-p235). Android uses Navigation 3 (p627-p637); iOS an `AppRouter` + `NavigationStack` (p808-p810) | Navigation lives in each platform | ⚠️ |
| Dispatchers | `AppDispatchers` (io/main/default), injected (p227) | An injected `ioDispatcher` | ⚠️ minor |
| Error type | `ErrorType` enum mapped from Firebase strings (p297-p299); responses carry `data` OR `errorType` (p238-p239) | `ApiResult` + sealed `AppError`, branch on `code` | ✅ ours is richer |

Why the book can use a KMP `ViewModel` directly: `androidx.lifecycle.viewmodel` has a multiplatform version (p219). Android gets lifecycle handling for free. On iOS the same class works, but **nothing calls `onCleared()` for you**. That is the gap in the book (p815 simply puts it in `@State`). Our Store-plus-wrapper pattern avoids this: the iOS wrapper owns the lifecycle explicitly.

**Recommendations:**
- **Keep Store + thin wrappers.** Reason: the lifecycle is explicit on iOS, and the Store has no androidx dependency.
- **Consider a shared navigation intent only if** you want auth-state-driven navigation in one place (p234-p235 is a neat idea: "token gone, go to sign-in"). Today each platform can do this from a `StateFlow<AuthState>`.
- **Skip the Use Case layer.** The book's use cases are thin wrappers around one repository call (p278-p279). Our rules and repositories already cover that. Add a use case only when logic is shared across several Stores.
- **Consider catching `Exception` carefully.** The book's `catch (e: Exception)` (p308) would also swallow `CancellationException`. Our skill already says to always rethrow it. Keep that.

---

## Topic 4: DI, networking, persistence, settings, dates, Firebase

### Dependency injection
- **Book:** Koin with a `commonModule` and an `expect fun platformModule()` (p499, p504). `factory` for repositories, ViewModels and use cases (p500-p502). `single` for the database, the navigation channel, and anything holding state (p502-p503, p506). `initKoin { androidContext(...) }` from `Application` (p508, p516). iOS uses the `KoinIOS` bridge (p509-p510). Android gets ViewModels with `koinViewModel()` (p625).
- **Us:** Koin, `expect val platformModule`, `IosDependencies` bridge, `single` for ApiClient/DB, `factory` for Stores.
- **✅ same. Keep ours.** One gotcha the book also shows: `factory` ViewModels created inside SwiftUI `@State (...)` initialisers (p812). SwiftUI can re-run that initialiser, creating throwaway instances. In our wrapper, create the model once and hold it.

### Networking (Ktor)
- **Book:** `HttpClient` with `ContentNegotiation` + `Json { ignoreUnknownKeys = true }` (p65-p66). The engine is passed into the constructor so tests can swap it (p63-p64). Engines: **CIO on Android, Darwin on iOS** (p60-p61). Base URLs held as constants (p66-p67).
- **Token refresh:** done **by hand** with a `validateToken()` the repository calls **before every request** (p255-p257, p348). It compares "now" to a stored expiry and refreshes if needed. It does not use Ktor's `Auth` plugin.
- **Errors:** the Firebase JSON error string is mapped to an enum (p297-p299). Unknown errors fall back to `DEFAULT_ERROR`.
- **Us:** OkHttp on Android, Darwin on iOS; a typed `ApiError` envelope.
- **⚠️ Engine:** we use OkHttp, which is the usual Android choice (connection pooling, HTTP/2, interceptors). Keep ours.
- **Token refresh recommendation:** with Firebase Auth's SDK, you ask it for a fresh ID token per request and it handles refresh. Do that, rather than the book's manual expiry bookkeeping. **Consider Ktor's `Auth`/bearer plugin later** if you want automatic retry-on-401.

### Persistence
- **Book:** **Room KMP** (p216-p221, p329-p340), with KSP per target (p221), `@ConstructedBy` + `expect`/`actual` (p338-p339), and the bundled SQLite driver on iOS (p340). It is a **cache** after the network call: `entries()` fetches, wipes the table, saves everything (p349). It admits this is a simple version (p349-p350). `loadEntry` reads only from cache (p353-p354). No outbox, no queue of offline writes, no offline-first writes.
- **Us:** SQLDelight, offline-first, outbox sync (planned M05-M06).
- **⚠️ Different, and ours is stronger.** Room KMP is a fine alternative, and it should feel familiar to you. But the book gives no help on sync. **Keep SQLDelight** (SQL-first, no KSP-per-target wiring, already working). **Do not copy** the wipe-and-reload cache.

### Settings and storage
- **Book:** the **multiplatform-settings** library behind a `PreferencesRepository` (p445-p447). Android uses SharedPreferences, iOS NSUserDefaults (p450-p452). The access token is a `StateFlow` so the UI can react to sign-in or sign-out (p446). Sign-out calls `settings.clear()` then nulls the token (p448-p449).
- **⚠️ Security gotcha:** tokens and email in plain SharedPreferences and NSUserDefaults. Neither is encrypted. See TL;DR item 2.
- **Recommendation:** for non-secret settings (theme, last tab), multiplatform-settings is **worth considering later**. For secrets, use Keychain and Keystore behind a `platform/` interface.

### Dates
- **Book:** `kotlinx-datetime` is a dependency (p219), but it is only used for `Clock.System.now().epochSeconds` token expiry (p256). Display formatting is **per platform** (Java `DateTimeFormatter` in a composable, p654-p656; Swift `Date` on iOS, p953). The Firestore timestamp is passed around as a string (p330).
- **✅ Close to us.** **Recommendation:** keep `Instant`s in shared code, format in the UI. Inject `Clock` (the book does it as a default parameter, p256, for testability, same idea as ours).

### Firebase
- **Book:** no SDK. It says there is no officially supported KMP SDK, so it **calls the REST APIs with Ktor** (p56, p62). Auth endpoints at `identitytoolkit.googleapis.com` and `securetoken.googleapis.com` (p66-p67). It uses email/password only, and Firestore in "test mode" (p48-p52). Test mode lets anyone read and write, so never ship it (p52).
- **Us:** Firebase Auth planned in M02 through the **native SDK on each platform**, behind a shared `AuthProvider` interface, while our own Ktor server is the real backend.
- **⚠️ Different. Keep ours.** The REST route means you re-implement sign-in, token refresh, and every error code by hand (the book spends p62-p147 on that), and you lose Google/Apple sign-in, anonymous accounts, and App Check. Our M02 needs all of these. The book's own approach is only sensible for a small email/password demo.

---

## Topic 5: UI, native vs Compose Multiplatform

- **Book:** **native UI on both platforms.** It chose this on purpose: shared UI trades away platform UX and API access, and each platform can keep building natively (p38). Compose Multiplatform is mentioned once, as a newer option the author chose not to focus on (p38). The wizard option is "Do Not Share UI" (p43).
- **Us:** native Compose and SwiftUI, "do not share UI".
- **✅ Same. Keep ours.** The book argues the same trade-off we made.
- **Book details worth knowing:** UI is a thin layer that reads the state and sends events (p800). On Android a stateless `...Content` composable gets `state` and `handleEvent` from a small entry composable that calls `koinViewModel()` (p625-p626). That is the same Route/Screen split as our `compose-ui` skill. The book uses `collectAsState()` (p626); we use `collectAsStateWithLifecycle`, which is better because it stops collecting in the background.
- **iOS theming:** the book keeps a `ThemeManager` as an `ObservableObject` (p806). Ours moves to `@Observable` and follows the system theme.

---

## Topic 6: Testing

| | Book | YeahBuddy | Verdict |
|---|---|---|---|
| Where | `commonTest` for everything (p219-p220, p60) | `commonTest` + `jvmTest` | ✅ |
| Network | Ktor **`MockEngine`** with a JSON content-type header (p68-p70) | Same | ✅ |
| Doubles | **Mocking library Mokkery**: `mock<T>()`, `everySuspend {...} calls {...}` (p217, p258-p260) | **Fakes**, MockK only on JVM/Android | ⚠️ |
| Flows | **Turbine**: `.test { awaitItem(); expectNoEvents() }` (p318, p320) | Turbine | ✅ |
| Dispatchers | `AppDispatchers(UnconfinedTestDispatcher() x3)` (p315) | Injected dispatcher + test dispatchers | ✅ |
| Test data | A `DataFactory` / `makeAuthenticationResponse()` (p243-p244) | Fakes and builders | ✅ |
| Peeking state | VM `_uiState` marked `internal` so tests set it directly (p301, p318) | Drive through intents | ⚠️ |
| What's tested | Every layer: remote, repository, use case, ViewModel (with success, failure and exception cases) | rules, stores, repositories, sync, API client | ✅ |
| iOS tests / CI / UI tests | **None.** No Swift tests, no CI chapter, no Maestro/XCUITest | Swift Testing, CI, Maestro | ⚠️ we do more |

**Recommendations:**
- **Keep fakes.** Mocks tie tests to *how* code calls its collaborators; fakes check *what* the code does. This matters most for the sync engine.
- **Don't set private state from tests** (the book's `internal _uiState`). Drive via intents and assert on the `StateFlow` with Turbine. It tests the same path the UI uses.
- Copy the book's habit of **three cases per operation** (success, error response, thrown exception) for every repository and Store function.

---

## Topic 7: Gotchas and best practices the book stresses

1. **Wizard output can be incomplete or outdated.** The author tells you to follow the build-file sections even when the wizard made them (p58, p216). Always diff against ours.
2. **Add `-lsqlite3` for iOS** when using a SQLite database (p218). We already have it.
3. **Static framework + XCFramework** is the pattern (p217-p218). Ours is the same.
4. **Let Gradle build the framework from Xcode** rather than adding a prebuilt binary (p801-p802). That keeps iOS in sync with the shared code. We do this.
5. **Put the run-script phase before "Compile Sources"** (p802). Wrong order gives "No such module" errors.
6. **Make types and fields testable by design**: inject `HttpClientEngine`, dispatchers, `Clock`/`currentTime` (p63-p64, p227-p228, p256).
7. **Alerts belong in state**, not one-shot flags, so they survive rotation (p391-p392).
8. **Deleting remotely first, then locally, only on success** (p350-p351): if the delete fails the item stays, so the user can retry. A good rule for any write, and our outbox improves on it.
9. **Firestore test mode expires after 30 days and is open to everyone** (p52-p53). Not relevant to us unless we use Firestore.
10. **Don't ship secrets in committed code.** The book routes keys through `local.properties` and BuildKonfig (p222, p54-p55). Same idea as our `.xcconfig` / gradle properties. (Note an API key in a client app is still not truly secret.)
11. **What the book misses that we must handle:** secure token storage, iOS ViewModel/Store cancellation, real offline-first sync, billing, push, streaming responses, CI, release process, privacy and account deletion on both platforms, and iOS-side tests.

---

## Quick scorecard

| Topic | Same as us | Keep ours | Adopt / consider |
|---|---|---|---|
| SKIE | ✅ | keep | none |
| One shared module + umbrella framework | ✅ | keep | BuildKonfig later |
| Koin + expect/actual `platformModule` | ✅ | keep | hold the iOS model once, not per re-render |
| Shared ViewModel (androidx) | ⚠️ | keep Store + wrappers | none |
| Use-case layer | ⚠️ | skip | only for shared logic |
| Ktor | ✅ | OkHttp | Ktor `Auth` plugin later |
| Room KMP | ⚠️ | SQLDelight + outbox | none |
| multiplatform-settings | ⚠️ | n/a yet | non-secret prefs later |
| Secure token storage | ⚠️ (book is weak) | Keychain/Keystore | do this in M02 |
| Firebase via REST | ⚠️ | native SDKs | none |
| Native UI | ✅ | keep | none |
| Mokkery mocks | ⚠️ | fakes | none |
| Turbine / MockEngine | ✅ | keep | none |
