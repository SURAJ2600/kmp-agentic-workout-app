<!-- M01 plan by the planner agent, 2026-11-17. Doubts in section 8 answered by the owner below once decided. -->

# M01 Foundation: plan (planner, read-only)

## 1. Goal
Build every M01 item that can run on this Mac: the lint gate, a modular server with DB roles, the Firebase Auth emulator, shared basics, tokens turned into themes, the 4-tab shell on both apps, environments, the web port, scripts, CI files and E2E. Both apps must show the server version from the **local** `GET /v1/config`, and the landing page must be served locally. Everything that needs the cloud goes on a "the owner items" list and the milestone ends 🔴 Blocked.

## 2. What exists today
- Branch check: only `main` and `m01/foundation` exist, there are no `docs/plans/`, and `gh pr list` returned nothing. The only uncommitted change is the one-line Log entry in `docs/status/M01-foundation.md`.
- Server, one module: `server/api` (`Application.kt:23` `configureApi`, `Plugins.kt` error shape and CallId, `db/Database.kt:46` runs Flyway on the app's own connection pool). `V001__init.sql` has the extensions plus `identity.users`.
- Shared: `ApiClient.kt:20` uses `expectSuccess=true` (no typed errors), the base URL is fixed in `defaultRequest`, and `TodayStore.kt` shows raw exception messages to the user. The hand-written `ConfigResponse.kt` is used by both the server and the apps.
- Android: `Theme.kt:10` uses **Lime #C6F432**, and `Theme.kt:13` sets `darkTheme = true` by default. There are no flavors and no strings in resources. `AndroidManifest.xml:12` allows cleartext in every build.
- iOS: `TodayView.swift:7` uses `ObservableObject`, `:35` uses `.green`, and `YeahBuddyApp.swift:15` forces `.preferredColorScheme(.dark)`. There is one `Config.xcconfig` and the deployment target is **iOS 17.0** (`project.yml:6`).
- Infra: `docker-compose.yml` runs Postgres as user `yeahbuddy` plus `mailpit:latest`. There is no emulator and no initdb script.
- E2E: `smoke_today.yaml:3` has `appId: app.yeahbuddy` and checks visible text. Playwright has one landing test. `design-shot.mjs` works.
- Web: a 27-line placeholder `index.html` plus privacy and delete-account pages. There is no terms page.
- **Contradictions found**
  1. "Done when" says "server version", but OpenAPI `Config` (`6-openapi.yaml:1255`) has no version field.
  2. `TabView .sidebarAdaptable` and the `Tab` API need **iOS 18**, but the minimum is iOS 17 (System Design line 2066).
  3. The compose-ui skill maps `primary` to orange, but tokens say "light accent: fill only, never as text". M3 uses `primary` as the text colour for `TextButton`, and orange text on the light background is about 2.2:1. M3 also uses `surfaceTint = primary`, which would tint raised surfaces orange.
  4. Database Design expects the local owner to be `app_owner` with initdb roles. The current compose file uses `yeahbuddy`.
  5. The Database Design Dockerfile uses `node:20` and `openjdk-17`. Node 20 is end-of-life and current firebase-tools needs JDK 21.
  6. `ConfigRoutes.kt:23` hard-codes `yeahbuddy.app` links, a domain that isn't owned. `/terms` and `/privacy.html` are also inconsistent with each other.
  7. `Plugins.kt:32` accepts any client `X-Request-Id` up to 64 characters (a log-injection risk). `:38` echoes the full URI, including any query tokens.
  8. System Design wants BuildKonfig per flavor, but `shared` is one library and the flavors live only in the app.

## 3. Approach

| Decision | Options | Pick and why |
|---|---|---|
| Token generator | (A) Kotlin JVM tool `tools/design-tokens`; (B) Node script; (C) Style Dictionary | **A.** Kotlin everywhere, unit-testable, runs with `./gradlew :tools:design-tokens:generate`. Generated files are **checked in**, so Xcode doesn't need Gradle first and diffs are reviewable. A `checkDesignTokens` task fails CI when they are stale. |
| Fonts | Variable Archivo with axes vs static instances | **Static instances** from upstream Omnibus-Type/Archivo, pinned to a commit: `Archivo-Bold` (headlines), `Archivo-SemiBold` (titleL), `ArchivoCondensed-Bold` (numerals, wdth 75). The licence is OFL with no Reserved Font Name. Rendering is the same on both platforms, Swift stays simple, and Dynamic Type works through `Font.custom(_:size:relativeTo:)`. The web self-hosts variable woff2 files (GDPR: no Google CDN). |
| Settings | multiplatform-settings 1.3.0 vs DataStore KMP 1.3.0 | **multiplatform-settings.** It is synchronous and small, wraps SharedPreferences/NSUserDefaults, and has a `MapSettings` test fake. DataStore brings Okio and file-path setup on iOS for no gain with a few keys. **Non-secret values only.** A `SecureStore` interface is added now; Keychain and Keystore implementations land in M02 with the Firebase tokens. |
| Crash reporting | Sentry KMP SDK vs native SDKs behind an interface | **KMP SDK 0.29.0** (as System Design says) behind a shared `CrashReporter` interface. sentry-cocoa **9.30.2** (the version KMP 0.29 is built against) is added through XcodeGen SPM. An empty DSN means no init. If iOS linking fails twice, fall back to native SDKs behind the same interface. |
| OpenAPI models | `kotlin` generator `library=multiplatform` + kotlinx_serialization vs hand-written | **Generator 7.27.0** (Gradle Plugin Portal; Maven Central's copy is stale at 7.14), **models only**. Output goes to `shared/build/generated/openapi`, package `app.yeahbuddy.model.api` (not checked in). The hand-written `ConfigResponse` stays. A contract test keeps the two in sync. |
| Web | Copy as-is / small static refactor / site generator | **Static refactor.** Shared `assets/site.css`, generated `assets/tokens.css` and `assets/site.js`; one HTML file per page; no build step. |
| Detekt | 1.23.8 (stable, embeds Kotlin 2.0.21) vs 2.0.0-alpha.6 | **1.23.8**, with the `detekt` configuration pinned to Kotlin 2.0.21 and no type resolution. If it can't parse Kotlin 2.4 code, switch to 2.0.0-alpha.6 and note it. |
| BuildKonfig | Add vs skip | **Skip.** Each app passes an `AppEnvironment` (name, fallback URL, DSN, version) into `sharedModules(env)`. Noted as a doc deviation. |
| Swift interop | SKIE vs Swift export | **Keep SKIE 0.10.16**, pinned in the catalog and upgraded only together with Kotlin. The Swift-facing API stays small (Stores expose `state` plus intent functions), so a later move to Swift export only touches the Swift glue. |

## 4. Item classification

| # | Item | Class | Reason |
|---|---|---|---|
| 1–2 | Ktor api, Flyway V001 | done | — |
| 3 | DB roles migration | local | V002 plus initdb with env passwords; IAM grants later (the owner, with GCP) |
| 4 | Docker: pg, Auth emulator, Mailpit | local | `demo-` project runs offline |
| 5 | server/core, modules, admin, worker | local | — |
| 6 | OpenAPI models | local | — |
| 7 | Security basics | local | — |
| 8 | Shared modules | done | — |
| 9 | Config + `api_base_url` | partial | Fallback, cache and resolver now; Firebase Remote Config needs a project |
| 10 | Shared basics | local | — |
| 11 | TestIds | local | — |
| 12 / 17 | Shells + theme | local | — |
| 13 / 18 | Sentry | partial | SDK wired as a no-op; DSN is the owner's |
| 14 / 19 | Tokens + font | local | — |
| 15 / 20 | Environments | partial | Dev works; real staging/prod URLs are the owner's (placeholders use `.invalid`) |
| 16 / 21 | Strings, testTagsAsResourceId, String Catalog | local | — |
| 22, 24 | Web pages + port | local | — |
| 23 | Hosting + domain + DNS | the owner | Needs a domain, Firebase and Cloudflare |
| 25 | GitHub CI | partial | Workflow written and checked with actionlint; first run needs a push |
| 26 | Staging GCP | the owner | Needs a GCP account and billing |
| 27 | Auto-deploy | the owner | Needs GCP and Workload Identity Federation; untestable YAML is not written now |
| 28 | Lint + format | local | — |
| 29 | Dependabot | local | Active after push |
| 30 | Scripts | local | — |
| 31 | Tests in CI | partial | Defined now; runs after push |
| 32 | Turbine, MockK, koin-test, Kover | local | — |
| 33 | E2E one command | local | — |

## 5. Edge cases (★ = not in the brief)
- Server offline, slow, or returning HTML: `AppError.Offline` or `Unexpected` gives a friendly text, never a raw exception (step 5 tests). ★
- Error body missing or not JSON: `AppError.Api(code="unknown")` with the HTTP status (step 5). ★
- Cached base URL is malformed, or uses http outside dev: rejected, fall back to the compiled URL (step 6 tests). ★
- Cache keys are per environment, so a staging URL can't leak into dev (step 6). ★
- Missing `X-Server-Version` header (older server): show "unknown" (step 6 test). ★
- Light and dark mode, following the system on both apps (step 9/10 previews and E2E matrix).
- Font scale 200% and Dynamic Type XXL: no fixed text heights (previews, plus one E2E run at large font). ★
- Tablet and foldable: rail or sidebar from 600dp (Pixel landscape and iPad Pro 11 checks in step 12). ★
- Tab state survives rotation and process death (`rememberSaveable`; iOS `@SceneStorage`). On Android, Back from a non-Today tab returns to Today. ★
- Existing `pgdata` volume created with the old `yeahbuddy` user: initdb won't re-run. `dev-up.sh` detects this and tells you to run `down -v` (step 4). ★
- Testcontainers runs as a superuser, not `app_owner`: the roles migration must still work there (step 4 test). ★
- iOS tab-bar buttons ignore `accessibilityIdentifier`: Maestro uses tab labels on iOS (step 12). ★
- Two installs side by side: the dev suffix allows dev and prod on one phone (steps 9/10). ★
- Web with JS disabled, `/privacy` without the `.html` extension, and a 404 page (step 11). ★
- Reduced motion on the web pass animation, which the design already handles; tested in step 11. ★

## 6. Security
- **Request IDs:** only accept `[A-Za-z0-9._-]{1,64}`, otherwise generate one (log injection).
- **404 messages and logs:** use the path only, never the query string (tokens in `/email/unsubscribe?token=`).
- **CORS:** an allow-list from config (local: `http://localhost:4173`). No wildcard, no credentials. Mobile apps don't need CORS.
- **Headers:** `X-Content-Type-Options: nosniff`, `Referrer-Policy: no-referrer`, `X-Frame-Options: DENY`, `Content-Security-Policy: default-src 'none'; frame-ancestors 'none'` for JSON, HSTS, and the `Server` header removed.
- **Body size:** 1 MB limit (API Design), returning `413 payload_too_large` in the standard error shape.
- **Logs:** JSON lines with requestId, method, path, status and latency. No bodies, no `Authorization` header, no PII.
- **DB least privilege:** `app_api` can't run DDL; `app_readonly` has no personal tables. Both are proven by tests.
- **Secrets:** local DB and role passwords live only in the git-ignored `infra/local/.env`, with defaults in `.env.example`. DSNs come from `local.properties` or xcconfig and stay empty in the repo.
- **Cleartext HTTP:** Android dev flavor only, through a network security config limited to `10.0.2.2` and `localhost`. The global `usesCleartextTraffic` is removed.
- **Secure storage rule:** secrets and tokens only in Keychain (iOS) or Keystore-backed storage (Android). The settings store's KDoc forbids secrets in it, and the `SecureStore` interface is added now.
- **Web:** fonts are self-hosted (no third-party requests), and the site has no inline `onsubmit`.
- IDOR, rate limits and billing: none apply in M01 (no user endpoints yet). Checked.

## 7. Gaps and improvements
- `ConfigRoutes` links move into `application.conf` as `app.links.*`, with the placeholder `https://yeahbuddy.invalid/...`.
- Theme fixes: Lime becomes orange; the forced dark theme becomes "follow the system"; iOS `.green` goes away.
- `surfaceTint = Transparent`, and `secondaryContainer = surfaceRaised` / `onSecondaryContainer = text`, so the M3 default navigation pill matches the design (selected tab = neutral text colour, not orange). This was confirmed in `design-system.html:485-491`.
- Database Design file names (`V001__extensions_and_roles`) differ from the repo. Keep the repo's `V001`, add `V002__roles.sql`, and note the difference in the journal.
- The Today progression demo moves out of the UI (its rule tests stay), because Today becomes a placeholder plus the server card.
- Optionally turn on `org.gradle.configuration-cache=true` (System Design asks for it) in step 1, and keep it only if all tasks pass.
- Dependabot's `swift` ecosystem can't read XcodeGen SPM packages. sentry-cocoa is bumped by hand together with the Sentry KMP SDK, and a comment in `dependabot.yml` says so.
- Docs to update: CLAUDE.md Commands and identity lines (now `iosApp/Config/Base.xcconfig`), `e2e/README.md`, and the skills' task names (`lintDevDebug`, `assembleDevDebug`).

## 8. Doubts and decisions for the owner
1. **What does "server version" mean?** `Config` has no version field and `6-openapi.yaml` must not be edited. **Recommend:** the server sends an `X-Server-Version: 0.1.0+<git sha>` header on every response (outside the body contract), `/healthz` also returns `version`, and the apps show it on Today. Alternative: an extra `serverVersion` body field (drifts from the contract).
2. **iOS 17 minimum vs `.sidebarAdaptable` (iOS 18 only).** **Recommend:** raise the minimum to **iOS 18**. Most devices run iOS 18 or later by late 2026, and it lets the code use the `Tab` API and the sidebar. Alternative: keep iOS 17 with `if #available(iOS 18, *)`, falling back to a plain tab bar on iOS 17.
3. **Orange as M3 `primary`, given the light-mode rule "never as text".** **Recommend:** keep `primary = accent` (as the skill says), but map `tertiary`/`secondary` to neutrals, set `surfaceTint` to transparent, and add a `YbTextButton` that uses `onSurface`. Accent text always uses `YbColors.accentInk`. Alternative: `primary = text` (neutral) and orange only through `YbColors.accent`, which is safer but contradicts the compose-ui skill.
4. **Landing waitlist and delete-account forms before M15 and M17.** The design's demo JavaScript "issues a pass" but saves nothing. **Recommend:** keep the design's form UI. On submit, show an honest state: "The waitlist opens soon. We haven't saved your email yet." The delete-account page offers a `mailto:` support link. The confirmed and unsubscribe pages are deferred to M15.
5. **Install SwiftLint** (not installed; SwiftFormat is). **Recommend:** `brew install swiftlint` once. GitHub's macOS runners ship it. Alternative: the SPM build-tool plugin.
6. **Local DB owner rename** from `yeahbuddy` to `app_owner` (matches Database Design). This needs a one-time `docker compose down -v`, which wipes local DB data (nothing important). **Recommend:** yes, and keep the database name `yeahbuddy`.

## 9. Plan
All steps are local commits on `m01/foundation`, one per step: `feat(M01): …`, author `<your-email>`, no co-author lines, never pushed. Each step runs `pre-commit-check` for the folders it touches.

**Order and parallel work**

```
1 → {2 → 3 → 4} ∥ {5 → 6 → 7} ∥ 8 → {9 ∥ 10} → 12 → 13 → 14
11 (web) runs in parallel with anything after 1
```

- 9 and 10 touch separate files (Android vs iOS).
- 2–4, 5–7 and 8 all touch `libs.versions.toml` and `settings.gradle.kts`. If they run in parallel worktrees, rebase in order 2 → 5 → 8.

**Versions**

| Group | Versions |
|---|---|
| Already in the catalog | Kotlin 2.4.21 (not 2.5-RC), Ktor 3.6.1, Koin BOM 4.2.2 (not 4.3-Beta), SKIE 0.10.16 |
| Lint | Spotless 8.11.0, ktlint 1.8.0, compose-rules (ktlint) 0.6.8, detekt 1.23.8, SwiftLint 0.65.1 (brew), SwiftFormat (installed) |
| Tests | Kover 0.9.11, Turbine 1.2.1, MockK 1.14.12, koin-test (BOM) |
| Shared | kotlinx-datetime 0.8.0, multiplatform-settings / -test / -coroutines 1.3.0 |
| Codegen and crash | OpenAPI Generator plugin 7.27.0, Sentry KMP 0.29.0 + sentry-cocoa 9.30.2 |
| Server | sentry + sentry-logback 8.64.0, logstash-logback-encoder 9.0, ktor-server-cors / default-headers / body-limit / call-logging 3.6.1 |
| Android UI | material3-adaptive-navigation-suite through Compose BOM 2026.09.00 (1.4.0) |
| Docker and npm | firebase-tools 15.36.0, mailpit v1.33.1, `node:24-trixie-slim`, Playwright 1.65.1 |
| GitHub Actions | checkout v7, setup-java v6, gradle/actions v6, setup-node v7, upload-artifact v7, cache v6 |
| UUIDs | stdlib `kotlin.uuid.Uuid.generateV7()` (opt-in `ExperimentalUuidApi`), no library |

---

**Step 1: Lint and format first** (`feat(M01): lint and format tooling`)
- **Files:** `build.gradle.kts` (Spotless at the root: `**/*.kt(s)` with ktlint 1.8.0 + compose rules, excluding `build/**` and generated code); `config/detekt/detekt.yml` (with compose rules); `.swiftlint.yml`; `.swiftformat` (Swift 6, 4 spaces, max width 120); `androidApp` `lint { abortOnError = true; warningsAsErrors = false; checkReleaseBuilds = true }`; `scripts/lint.sh` (spotlessCheck, detekt, swiftformat --lint, swiftlint --strict); `scripts/install-git-hooks.sh` (a pre-commit hook that runs `spotlessApply` and `swiftformat` on staged files); `libs.versions.toml`.
- **Tests first:** add a deliberately bad file locally and check that `spotlessCheck`, `detekt` and `swiftlint` each fail. Remove it before committing.
- **Change:** run `spotlessApply` and `swiftformat` over the existing code (formatting only, a separate logical block in the same commit).
- **Done when:** `./scripts/lint.sh` is green, and the full existing gate (shared, server, Android, iOS builds) still passes.

**Step 2: Server modules and build-logic** (`feat(M01): server core, identity module, admin and worker skeletons`)
- **Files:** `build-logic/` (included build) with convention plugins `yb.jvm-library` (Kotlin JVM, toolchain 21, JUnit) and `yb.ktor-service` (adds the application and Jib plugins). Server modules:
  - `server/core/`: `AppConfig`, `db/Database`, `DbConfig`, `http/ErrorResponse`, `http/Plugins.kt`, `BuildInfo`.
  - `server/modules/identity/`: `Users` table.
  - `server/api/`: routes and `Application`.
  - `server/admin/` and `server/worker/`: each has `Application.kt` with `/healthz`, an `application.conf` on port 8090 or 8091, and its own Jib image name.
  - `settings.gradle.kts` includes them all.
- **BuildInfo:** a Gradle task writes `build-info.properties` (version + short git SHA through `providers.exec`, falling back to `dev`).
- **Tests first:** keep `ApiTest` and `DatabaseIT` (only imports change). Add `AdminHealthTest` and `WorkerHealthTest` (testApplication returns 200), plus `BuildInfoTest`.
- **Done when:** `./gradlew :server:api:test :server:admin:test :server:worker:test` is green with Docker on, and `jibDockerBuild` works for api.

**Step 3: Server security, logging, version header, Sentry** (depends on 2)
- **Files:** `server/core/.../http/Security.kt`, `Logging.kt`, `Observability.kt`; `logback.xml` (LogstashEncoder, MDC `requestId`); `application.conf` (`cors.allowedOrigins`, `http.maxBodyBytes=1048576`, `sentry.dsn=${?SENTRY_DSN}`, `app.links.*`); `Plugins.kt` (strict request ID, path-only 404, `PayloadTooLargeException` → 413 `payload_too_large`).
- **Libraries:** cors, default-headers, body-limit and call-logging 3.6.1; logstash 9.0; sentry 8.64.0 + sentry-logback.
- **Tests first** (`SecurityTest`):
  - the security headers are present and `Server` is absent;
  - an allowed origin gets ACAO, a disallowed one doesn't;
  - a 2 MB POST returns 413 with the error shape and requestId;
  - `X-Request-Id: "a\nb"` is replaced by a generated id;
  - the 404 message contains no query string;
  - `X-Server-Version` is on every response;
  - `/healthz` includes `version`;
  - a log-line test (logback `ListAppender`) has requestId and no query string;
  - an empty DSN means Sentry is not initialised.
- **Done when:** server tests are green, and `curl -i localhost:8080/v1/config` shows the headers.

**Step 4: DB roles and local Docker** (depends on 2)
- **Files:**
  - `server/migrations/.../V002__roles.sql`: a `DO $$` block that creates the six roles `NOLOGIN` if missing; `GRANT USAGE ON SCHEMA identity`; grants on `identity.users` (api and worker: select/insert/update; privacy: delete; admin: select; readonly: nothing); `ALTER DEFAULT PRIVILEGES IN SCHEMA identity …` for the current migrator.
  - `infra/local/initdb/01-roles.sh`: creates the roles `LOGIN PASSWORD` from env vars `APP_API_PASSWORD` and so on.
  - `docker-compose.yml`: `POSTGRES_USER=app_owner`, initdb mount, `pg_stat_statements`, `firebase-auth` built from `infra/local/firebase/Dockerfile` (node:24-trixie-slim + openjdk-21-jre-headless + `firebase-tools@15.36.0` pinned, project `demo-yeahbuddy`, ports 9099 and 4000, healthcheck), `mailpit:v1.33.1`, an `adminer` profile on 8081.
  - `.env.example`: all passwords, `DB_USER=app_api`, `FLYWAY_USER=app_owner`, `FIREBASE_AUTH_EMULATOR_HOST=localhost:9099`.
  - `Database.connect(migrate: DbConfig, app: DbConfig)`: Flyway runs on its own short-lived owner datasource with optional `initSql` (`SET ROLE app_owner` for Cloud SQL later); the Hikari pool uses app credentials. Defaults stay the same, so a single-credential setup still works.
- **Tests first** (`DatabaseIT`): Testcontainers mounts the same `01-roles.sh` with env vars. Checks:
  - migrations apply;
  - `app_api` can insert and select users;
  - `app_api` `CREATE TABLE` fails;
  - `app_readonly` `SELECT identity.users` fails;
  - re-running V002 logic is idempotent (roles already exist).
- **Done when:** `DatabaseIT` is green; `docker compose up -d` has all services healthy; `curl localhost:9099` answers; the API runs as `app_api`.

**Step 5: Shared basics and test tooling** (depends on 1)
- **Files** in `shared/commonMain`:
  - `network/ApiResult.kt`, `AppError` (Api / Offline / Unexpected, the skill shape), `ApiErrorBody` (+ `details: JsonObject?`);
  - `ApiClient` returns `ApiResult` and parses the error body;
  - `core/IdGenerator` (`UuidV7IdGenerator` wrapping `Uuid.generateV7()`) and `core/Clock` injection (`kotlin.time.Clock`; UTC `Instant` everywhere, formatting only in the UI);
  - `settings/AppSettings` (multiplatform-settings, non-secret, with a KDoc warning) and `security/SecureStore` (interface only, M02 note);
  - `repository/ConfigRepository`;
  - Koin platform modules for `Settings` (SharedPreferences / NSUserDefaults / `MapSettings` on JVM).
- **Tooling:** Kover on `:shared` and the server modules, with an aggregated report at the root (excluding SQLDelight, serializers and DI). `koverVerify` requires ≥80% lines on shared non-UI code and the server. Turbine and koin-test in commonTest; MockK in server and Android tests.
- **Tests first:**
  - `ApiClientTest`: 200, then 4xx with the error body becoming `AppError.Api(code, requestId)`, an HTML 500 becoming `Unexpected`, and an IO exception becoming `Offline`;
  - `IdGeneratorTest`: version nibble 7 and monotonic order;
  - `AppSettingsTest` using `MapSettings`;
  - `KoinModulesCheckTest` (`verify()` on JVM);
  - `TodayStore` Turbine test: Loading → Online, Loading → Offline friendly text.
- **Done when:** `:shared:allTests` and `koverVerify` are green.

**Step 6: Environment, base URL, TestIds, crash reporter** (depends on 5)
- **Files:**
  - `config/AppEnvironment(name, fallbackApiBaseUrl, sentryDsn, appVersion)`;
  - `config/BaseUrlResolver`: order is Remote Config → cache (per-environment key, validated `https`, or `http` only when env=dev) → compiled fallback. `RemoteConfigSource` interface plus `NoRemoteConfig` for M01.
  - `ApiClient` takes a `BaseUrlProvider` and reads `X-Server-Version` into `ServerConfig(config, serverVersion)`.
  - `TodayStore` `Online(serverVersion, minAndroid, minIos)`.
  - `testing/TestIds` (`const val`, snake_case: `tab_today`, `tab_workouts`, `tab_companion`, `tab_profile`, `today_server_status`, `today_server_version`, `today_refresh`).
  - `crash/CrashReporter` with `SentryCrashReporter` (no-op when the DSN is blank) and `NoopCrashReporter`.
  - `sharedModules(env)`; iOS `setUpKoin(env:)`; `IosDependencies` stays small (Store getters only).
- **Tests first:** the resolver matrix (remote valid / invalid / null × cache valid / invalid / other-env); a missing header gives "unknown"; blank DSN means no init (a fake).
- **Done when:** `allTests` passes and the iOS sim framework links Sentry. The SPM package is added in step 10; until then only `iosSimulatorArm64Test` runs.

**Step 7: OpenAPI models** (depends on 5)
- **Files:** `shared/build.gradle.kts`: the `org.openapi.generator` 7.27.0 `openApiGenerate` task with:
  - `generatorName=kotlin`, `library=multiplatform`, `serializationLibrary=kotlinx_serialization`;
  - `globalProperties models=""`, `modelDocs/modelTests=false`, `enumUnknownDefaultCase=true`;
  - `typeMappings` `DateTime → kotlin.time.Instant`, `AnyType → kotlinx.serialization.json.JsonElement`;
  - `modelPackage=app.yeahbuddy.model.api`;
  - output `build/generated/openapi`, added to `commonMain` srcDir; `compileKotlin*` depends on it.
- **Note:** OpenAPI 3.1 support is partial. If `type: [string, "null"]` or `const` break generation, add a tiny pre-processing step in `tools/` that converts to 3.0 nullable form in the build dir. Never edit `6-openapi.yaml`.
- **Tests first:** a `ConfigContractTest` encodes a sample with the generated `Config`, decodes it with the hand-written `ConfigResponse`, then the reverse; plus `ErrorContractTest`.
- **Done when:** a clean build regenerates the models, `allTests` passes on all targets, and the server still uses `ConfigResponse`.

**Step 8: Token generator and fonts** (parallel with 2–7)
- **Files:** `tools/design-tokens/` (Kotlin JVM app with kotlinx-serialization `JsonElement`). It parses `tokens.json`, resolves `{ref}`s, converts `#RRGGBBAA` to ARGB, renames a leading digit (`2xl` → `xl2`), and fails on any unknown `$type`. It writes:
  - Android: `androidApp/src/main/kotlin/app/yeahbuddy/android/ui/theme/generated/YbTokens.kt` (Dark/Light colour objects, `SpaceTokens`, `SizeTokens`, `RadiusTokens`, `TypeTokens` with size/lineHeight/weight/width/tracking em/tnum, `MotionTokens`, split hues);
  - iOS: `iosApp/iosApp/DesignSystem/Tokens.generated.swift` (`Tokens.Space/Size/Radius/Type/Motion`) and `Colors.xcassets/YB*.colorset` (any + dark appearances);
  - web: `web/assets/tokens.css` (custom properties, dark default, light under `prefers-color-scheme: light`).
- **Gradle tasks:** `generate` and `check` (verify mode), wired into the root `check`.
- **Fonts:** three TTFs, each with `OFL.txt`, in `androidApp/src/main/res/font/archivo_{bold,semibold,condensed_bold}.ttf` and `iosApp/iosApp/Fonts/` (`UIAppFonts` in Info.plist). Source is upstream Omnibus-Type/Archivo at a pinned SHA, recorded in `third_party/fonts/README.md` with sha256.
- **Tests first:** reference resolution, `2xl` → `xl2`, alpha hex, em tracking, and a golden test where generated output must equal the checked-in files.
- **Done when:** `./gradlew :tools:design-tokens:check` is green.

**Step 9: Android shell, theme, environments, Sentry** (depends on 6 and 8; parallel with 10)
- **Files:**
  - `androidApp/build.gradle.kts`: flavor dimension `env`; `dev` (`applicationIdSuffix=".dev"`, name "YeahBuddy Dev", `API_BASE_URL=http://10.0.2.2:8080/`), `staging` (`.staging`, `https://api-staging.yeahbuddy.invalid/`, overridable through gradle property `yb.apiBaseUrl.staging`), `prod` (no suffix, `.invalid` placeholder). `SENTRY_DSN` comes from `local.properties`, empty by default.
  - `src/dev/res/xml/network_security_config.xml` (cleartext only for 10.0.2.2 and localhost); the manifest flag is removed.
  - `ui/theme/YeahBuddyTheme.kt` (hand-written M3 mapping, see the table below), `YbColors` + `LocalYbColors`, `LocalSpacing`, `Sizes`, `YbTypography` (Archivo families plus `FontFamily.Default` for the UI roles).
  - `ui/shell/AppShell.kt`: `NavigationSuiteScaffold` with 4 tabs, icons from Material Symbols vector drawables (today, fitness_center, forum, person), `rememberSaveable` tab, BackHandler to Today. `Modifier.semantics { testTagsAsResourceId = true }` on the root, and `testTag(TestIds.*)` on items.
  - `ui/today/TodayRoute`/`TodayScreen` (server card: status, version, min version, Refresh); `ui/placeholder/PlaceholderScreen` for Workouts, Companion and Profile.
  - `res/values/strings.xml` holds every string. Previews in dark, light, font 2.0 and `@PreviewScreenSizes`. `YeahBuddyApp` passes `AppEnvironment` from BuildConfig.
- **M3 colour mapping** (the same for both schemes, each scheme using its own token values):

  | M3 role | Token |
  |---|---|
  | background | background |
  | onBackground | text |
  | surface | background |
  | onSurface | text |
  | surfaceContainer | surface |
  | surfaceContainerLow | surface |
  | surfaceContainerHigh | surfaceRaised |
  | surfaceContainerHighest | surfaceRaised |
  | surfaceVariant | surfaceRaised |
  | onSurfaceVariant | textSecondary |
  | outline | outlineStrong |
  | outlineVariant | outline |
  | primary | accent |
  | onPrimary | onAccent |
  | primaryContainer | surfaceRaised |
  | onPrimaryContainer | text |
  | secondary | textSecondary |
  | onSecondary | background |
  | secondaryContainer | surfaceRaised (nav pill) |
  | onSecondaryContainer | text |
  | tertiary | accentInk |
  | error | error |
  | onError | dark: background · light: #FFFFFF (derived) |
  | scrim | scrim |
  | inverseSurface | text |
  | inverseOnSurface | background |
  | surfaceTint | Transparent |

  This assumes doubt 3 is answered with the recommended option.
- **Tests first:** `ThemeMappingTest` (dark primary = #FF8A2A, surfaceTint transparent, light accent never used as onSurface); `TodayViewModelTest` with MockK/Turbine; a Compose UI test that 4 tabs exist and selecting Profile shows its placeholder.
- **Done when:** `:androidApp:lintDevDebug assembleDevDebug assembleStagingDebug assembleProdRelease` all pass.

**Step 10: iOS shell, environments, @Observable, Sentry** (depends on 6 and 8; parallel with 9)
- **Files:**
  - `iosApp/Config/Base.xcconfig` (identity) plus `Dev.xcconfig`, `Staging.xcconfig`, `Prod.xcconfig`, each with `#include`, `APP_ID_SUFFIX`, `API_BASE_URL`, `SENTRY_DSN =` and `KOTLIN_FRAMEWORK_BUILD_TYPE` (debug / release / release). Without that last setting the Kotlin framework build fails on the custom `Staging` configuration.
  - `project.yml`: configs `Debug` (dev), `Staging` (release type), `Release` (prod); schemes `iosApp` (Debug, so the CLAUDE.md command keeps working), `iosApp-Staging`, `iosApp-Prod`; SPM `sentry-cocoa` exactVersion 9.30.2; Info.plist keys `ApiBaseUrl`, `SentryDsn`, `UIAppFonts`; `SWIFT_EMIT_LOC_STRINGS=YES`; deployment target per doubt 2.
  - `AppShell.swift`: `TabView(selection:)` with `Tab` and `.tabViewStyle(.sidebarAdaptable)`; SF Symbols (`calendar`, `dumbbell`, `bubble.left.and.bubble.right`, `person`) as an intentional difference from the design; `@SceneStorage` for the tab.
  - `TodayModel.swift`: `@MainActor @Observable`, `.task { await model.observe() }`, and `isolated deinit { store.close() }` (keep the existing pattern).
  - `TodayView.swift`, `PlaceholderView.swift`, `DesignSystem/Color+YB.swift` (`Color.yb.*`), `Typography.swift` (`Font.custom(…, relativeTo:)`), and `Localizable.xcstrings` with every string.
  - `.preferredColorScheme(nil)` (follow the system). Accent only on the Start/Complete component; tab tint stays neutral (`.tint(Color.yb.text)` on the TabView, accent reserved).
- **Tests first:** add an `iosAppTests` target (Swift Testing): `TodayModel` maps Online and Offline states and stops observing after deinit. Run with `xcodebuild test` on iPhone 17 Pro.
- **Done when:** builds pass for all three configurations, the tests pass, and `swiftlint --strict` is clean.

**Step 11: Web port** (parallel after 1)
- **Files:** `web/index.html` (landing from `web-landing.html`, form behaviour per doubt 4), `privacy.html`, `terms.html`, `delete-account.html`, `support.html` (`mailto:` only; the Turnstile form waits for M15), `404.html` (all from the `web-pages.html` templates), `assets/site.css`, `assets/site.js` (no inline handlers), `assets/fonts/*.woff2` (Archivo variable latin, Material Symbols subset, OFL), `tokens.css` (from step 8). Playwright `webServer` becomes `http-server ../../web -p 4173 -e html -c-1` so clean URLs work.
- **Tests first** (`e2e/web/tests/`):
  - landing: h1 "The coach that trains you around your injuries.", invalid email shows the error, valid email shows the honest state;
  - each page loads with its h1, `/privacy` works without `.html`, an unknown path gives 404;
  - **no request leaves localhost** (`page.on('request')`);
  - a `prefers-color-scheme: light` screenshot;
  - mobile and desktop projects.
- **Done when:** `npm test` in `e2e/web` is green.

**Step 12: Scripts and E2E** (depends on 9, 10, 11)
- **Files:**
  - `scripts/dev-up.sh`: compose up and wait for health; detect a stale volume (role `app_owner` missing) and print the `down -v` hint; export `.env`; run `:server:api:run` in the background with a log file; wait for `/healthz`.
  - `scripts/run-android.sh`: boot `Pixel8_API34` via `~/Library/Android/sdk/emulator/emulator` if no device is connected, then `installDevDebug` and `am start`.
  - `scripts/run-ios.sh`: boot "iPhone 17 Pro", `xcodegen`, xcodebuild to DerivedData, `simctl install` and `launch`.
  - `scripts/e2e.sh`: `dev-up`, then Maestro on iOS and Android **in parallel**, each in light and dark (`simctl ui appearance`, `adb shell cmd uimode night`), then Playwright, then `design-shot.mjs` for `s-today`, `s-light-today`, `s-android-today` and `s-ad-today` into `e2e/artifacts/<timestamp>/`, with a summary and a non-zero exit on failure.
  - Flows: `smoke_shell.yaml` replaces `smoke_today.yaml`. It uses `appId: ${APP_ID}`, with the default `app.yeahbuddy.dev` set in the flow's `env:`. It taps the 4 tabs (ids on Android, labels on iOS through a platform `runFlow when:`), and asserts `today_server_version` matches `\d+\.\d+\.\d+.*` with the server up.
- **Decision for brief item d:** flows target the **dev** variant (`app.yeahbuddy.dev`) on both platforms, because the dev build is the one pointed at the local server.
- **Done when:** `./scripts/e2e.sh` passes on both devices in both themes, and the artifacts are saved.

**Step 13: CI and Dependabot** (depends on 12)
- **Files:** `.github/workflows/ci.yml` (on PR and push to main; `concurrency` cancels in-progress runs; `permissions: contents: read`). Jobs:
  - `lint` (ubuntu): spotlessCheck, detekt, tokens check;
  - `shared-server` (ubuntu, Docker is available so Testcontainers runs): `:shared:jvmTest :shared:testAndroidHostTest` plus the three server test tasks, `koverXmlReport`, artifact upload;
  - `android` (ubuntu): `lintDevDebug assembleDevDebug`;
  - `web` (ubuntu): Playwright with Chromium only;
  - `ios` (`macos-26`, Xcode 26, falling back to `macos-15` with `xcode-select`): `iosSimulatorArm64Test`, xcodegen, xcodebuild, swiftlint. It runs only when `shared/**`, `iosApp/**` or the catalog changes (a paths-filter job), because **macOS minutes count 10× against the private repo's free 2,000 minutes**.
  - Caching: `gradle/actions/setup-gradle` for Gradle, `actions/cache` for `~/.konan` keyed on `libs.versions.toml`, and setup-node's npm cache.
- **Dependabot** (`.github/dependabot.yml`), weekly: gradle at root (ignore kotlin*, agp, skie and compose-compiler, which are upgraded by hand), github-actions, npm `/e2e/web`, docker `/infra/local/firebase` plus docker-compose, and a comment that sentry-cocoa is bumped by hand.
- **Done when:** `docker run --rm -v $PWD:/repo -w /repo rhysd/actionlint` is clean. The first real CI run is a the owner item (it needs a push).

**Step 14: Docs** (last)
- CLAUDE.md: Commands (dev-up, e2e, flavored tasks, lint, kover), identity lines, "Lint is set up".
- `e2e/README.md`, `pre-commit-check` and `e2e` skill task names, `infra/local` README section.
- The orchestrator does the status and journal updates per the Definition of Done.
- **Done when:** the docs match the real task names (`./gradlew tasks` grep).

## 10. Verification
- **Gates:** `./scripts/lint.sh`; `:shared:allTests`; `:server:{api,admin,worker}:test` with Docker on; `koverVerify`; `:tools:design-tokens:check`; `:androidApp:lintDevDebug assembleDevDebug`; `xcodegen` plus the xcodebuild Debug build, test and swiftlint; `npm test` in `e2e/web`; actionlint.
- **E2E matrix:**

  | Device | Light | Dark | Large font | Wide layout |
  |---|---|---|---|---|
  | iPhone 17 Pro | yes | yes | Dynamic Type XXL | — |
  | Pixel8_API34 | yes | yes | font scale 2.0 | landscape (rail) |
  | iPad Pro 11 | — | — | — | one sidebar shot |
  | Web desktop + mobile | yes | yes | — | — |

  QA uses a lead plus 2 device agents running iOS and Android in parallel.
- **Design check:** compare `s-today`, `s-light-today`, `s-android-today` and `s-ad-today` against app screenshots. Only the shell chrome is compared: tab bar, nav pill, neutral selected colour, Archivo title, side margin 20. Tab content is a placeholder by design. Web pages are compared with `web-landing.html` and the `web-pages.html` sections.
- **Local "Done when" demo:**
  1. Run `./scripts/dev-up.sh`.
  2. Both dev apps' Today card shows "Online · server 0.1.0+<sha>" read from local `/v1/config`.
  3. `http://localhost:4173/` serves the new landing page, and `/privacy`, `/terms` and `/delete-account` work.
  4. Evidence (screenshots, recordings, Playwright report) goes to `~/Desktop/QA-findings/M01/`.
- **Final status:** 🔴 Blocked. The owner items: domain + Cloudflare DNS, GCP staging (Cloud Run, Cloud SQL, Secret Manager, Artifact Registry), auto-deploy with Workload Identity Federation, Firebase projects (Remote Config `api_base_url`, Hosting, real Auth), Sentry DSNs, and a push so CI and Dependabot run.

## 11. Risks and the rules that apply
- **Risks:**
  - detekt 1.23.8 with Kotlin 2.4 (fallback: 2.0-alpha);
  - OpenAPI 3.1 gaps in the generator (fallback: pre-processing step);
  - Sentry KMP linking on iOS (fallback: native SDKs behind the interface);
  - XcodeGen custom configurations with the Kotlin build type (handled by `KOTLIN_FRAMEWORK_BUILD_TYPE`);
  - the `pgdata` reset (doubt 6);
  - Maestro env override of `appId` (verify with `-e`; fallback: a fixed `app.yeahbuddy.dev`);
  - the `macos-26` runner label might not exist.
- **Rules:** never edit an existing migration or `docs/` design files; never commit `.env`, `local.properties` or DSNs; no hard-coded colours, sizes or strings in screens; one Store per screen with thin wrappers; theme follows the system; orange only for Start/Complete; 48dp/pt touch targets; lint before every commit; local commits only, no push, no Claude attribution.

## 12. Out of scope
Firebase Auth sign-in (M02), Remote Config SDK, Appearance override (M04), real tab content, real waitlist and confirmed/unsubscribe pages (M15), delete-account backend (M17), Terraform/GCP/deploy workflow, store builds, convention plugins for the KMP and Android modules (only the server ones now), the full DB schema (V003 and later).

## 13. How it works: learn this

**Simple**

One design file feeds everything:

```
tokens.json ──generator──► Compose colours/sizes (Android)
                      ├──► Swift Tokens + colour assets (iOS)
                      └──► tokens.css (web)
```

It works like a `colors.xml` that writes itself for three platforms.

The app asks "which server?" in this order:

```
Remote Config (later) → last good URL saved on the phone → URL built into the app
```

Android flavors are like having three build variants of one app, each with its own `applicationId` and URL. iOS gets the same thing from `.xcconfig` files, which are like `gradle.properties` for Xcode. The server is split like an Android multi-module project: `core` is a shared library, `identity` is a feature module, and `api`, `admin` and `worker` are three "apps" that use them. Postgres roles work like Android permissions: the API user can read and write rows but can't change tables.

**Technical**
- Spotless runs ktlint, a formatter like Android Studio's "Reformat code", but enforced. Detekt is a static checker like Android lint, but for Kotlin code style and smells.
- `NavigationSuiteScaffold` picks a bottom bar or a navigation rail from `WindowAdaptiveInfo`. `TabView .sidebarAdaptable` switches between tabs and a sidebar.
- A Material 3 colour role is a named slot such as `primary` or `surfaceContainer`. Components read roles, so mapping tokens to roles themes every component at once.
- Ktor plugins (CORS, DefaultHeaders, RequestBodyLimit, CallLogging with an MDC requestId) work like OkHttp interceptors on the server side.
- Flyway runs as `app_owner` while HikariCP connects as `app_api`. Testcontainers starts a real Postgres for the tests.
- OpenAPI Generator turns the YAML contract into `@Serializable` data classes. SKIE turns Kotlin `StateFlow` into a Swift `AsyncSequence`.
- `Uuid.generateV7()`: IDs that sort by time.

**Takeaways**
1. One source of truth plus generators means Android, iOS and web can't drift apart.
2. Least privilege (DB roles, cleartext only in dev) is cheapest to add on day one.
3. Name the environment, not the device: one config per environment, picked at build time.

## 14. Efficiency
The most expensive reading was the long docs (Database Design roles and docker section, the design HTML) and checking versions one by one. A future brief could include a pre-made "M01 facts" excerpt (role table, compose spec, limits, Config schema) and a script that prints the latest versions for the catalog.

Sources: [Kotlin `Uuid.generateV7`](https://kotlinlang.org/api/core/kotlin-stdlib/kotlin.uuid/-uuid/-companion/generate-v7.html), [Kotlin UUIDs docs](https://kotlinlang.org/docs/uuids.html), [Sentry KMP releases](https://github.com/getsentry/sentry-kotlin-multiplatform/releases). Other versions were checked on Maven Central, Google Maven, the Gradle Plugin Portal, npm, Docker Hub and the GitHub releases API on 2026-11-16.

## Decisions (the owner, 2026-11-17) — these override section 8
1. **Server version:** `X-Server-Version: <version>+<git sha>` header on every response and `version` in `/healthz`; API JSON contract unchanged. Apps show it **only in dev and staging builds** (debug line on Today), never in prod.
2. **iOS minimum stays iOS 17 + fallback:** `if #available(iOS 18, *)` → `TabView` with `Tab` API + `.sidebarAdaptable`; iOS 17 → plain `TabView` tab bar. Deployment target stays 17.0.
3. **Orange in M3:** `primary = accent` with guards — `surfaceTint` transparent, neutral `secondary`/`tertiary`, text buttons use `onSurface`, accent-as-text uses `accentInk`.
4. **Landing forms honest:** keep the pass design; submit shows "The waitlist opens soon — we haven't saved your email yet." Delete-account page offers a `mailto:` support link (backend in M17); confirmed/unsubscribe pages deferred to M15.
5. **SwiftLint:** installed via Homebrew (done by the main session).
6. **Local DB owner → `app_owner`:** approved, including a one-time `docker compose down -v` of the local volume (local test data only).
