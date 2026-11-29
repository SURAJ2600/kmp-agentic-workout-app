# M01 /simplify findings (Batch A: steps 1–4) — apply after Batch B, before Batch C

Behaviour-neutral clean-ups from the simplify reviewers (2026-11-17). Re-run the full gate after applying; commit as `refactor(M01): simplify server services and local config`.

1. **One service bootstrap** — add `Application.installServiceBasics(isDbUp: (suspend () -> Boolean)? = null)` in `:server:core` (installObservability → installPlugins(HttpConfig.from(config)) → routing { healthRoutes }); api/admin/worker call it.
2. **Convention plugin owns service deps** — `KtorServiceConventionPlugin` adds `:server:core`, `ktor-server-netty`, `ktor-server-test-host` (via the catalog accessor like `JvmLibraryConventionPlugin`); service build files keep only the plugin + their own port.
3. **Shared config defaults** — move the `sentry { … }` block (and other common defaults) into `server/core/src/main/resources/reference.conf`; service `application.conf` files keep only overrides; drop the duplicate `"local"` fallback in `Observability.kt`.
4. **Sentry appender in `logback.xml`** (`io.sentry.logback.SentryAppender`, minimumEventLevel ERROR) instead of building it in Kotlin with a LoggerContext cast.
5. **Health tests** — test `installServiceBasics` once in core; admin/worker keep a one-line `/healthz` 200 smoke test; drop the duplicated 404 tests.
6. **One DB-login fallback** — remove the `migrate: DbConfig = app` default on `Database.connect` (config-level fallback in `DbConfig` stays, it's tested).
7. **HttpConfig defaults in one place** — default only on `installPlugins`; remove `maxBodyBytes = 1048576` from api conf (keep the env override line); tests call `installPlugins()`.
8. **Local role passwords** — one `APP_ROLE_PASSWORD` for the local-only roles (keep `app_api`/`app_owner` separate if needed); DatabaseIT uses constants consistently.
9. **detekt sources** — list only folders that exist (the `tools` entry becomes real in step 8 — re-check then); drop the `.filter { it.exists() }`.
10. *(optional)* `Database.isUp()` → `dataSource.connection.use { it.isValid(2) }` instead of a full transaction.

## From the efficiency + altitude reviewers
11. **Build-info busts the cache every commit** — `build-info.properties` (git sha) is a `:server:core` resource, so every commit invalidates core's jar and re-runs all server tests incl. Testcontainers. Default `gitSha=dev` for local/test builds; inject the real sha only for Jib/CI (`-Pserver.gitSha=$GITHUB_SHA`) or via Jib `extraDirectories`.
12. **Pre-commit hook formats the whole repo** — format only staged files (Spotless `ratchetFrom("origin/main")` or per-file), not `spotlessApply` on `**/*.kt`.
13. **`lint.sh` starts Gradle twice** — one call: `./gradlew --quiet spotlessCheck detekt`.
14. **`BuildInfo.full` rebuilt per request** — make it a stored `val` (header value computed once).
15. **DatabaseIT re-migrates before each test** — migrate once per class (`@BeforeAll` on the shared container), or call Flyway without building a Hikari pool.
16. **`/healthz` hits the DB on every probe** — split liveness (`/healthz`, no DB) from readiness (`/readyz`, `SELECT 1`, short cache). Keep the M01 "db up" visible via `/readyz`.
17. **Error handling belongs in ApiClient** — `TodayStore` catches `Exception` with a detekt suppression; Batch B step 5 (`ApiResult`/`AppError`) must remove that catch and the suppression. *(Check after Batch B.)*
18. **Roles listed in 5 places** — make V002 the single list; `01-roles.sh` loops over the `APP_*_PASSWORD` vars it finds; DatabaseIT passes one map (merge with item 8).
19. **DatabaseIT lives in `:server:api`** — move it to `:server:core` tests (with `:server:migrations` as a test dependency) or core test fixtures, so api's build drops the Testcontainers/initdb plumbing.

# Round 2 — steps 5–14 (simplify reviewers, 2026-11-17)
20. **CI setup repeated in 4 jobs** — composite action `.github/actions/setup-gradle/action.yml` (setup-java + setup-gradle), one `uses:` per job.
21. **iOS env names hard-coded** — `AppEnvironment+Bundle.swift`: `EnvName.entries.first { $0.key == key } ?? .prod` (like Android's `BuildEnvironment.kt`).
22. **Typography switch duplicates tokens** — `Typography.swift`: map case → `Tokens.Typography` via a table or take the token directly; one place per style.
23. **Nav item colours built twice** — `AppShell.kt neutralItemColors()`: compute the 5 colours once, pass to bar + rail (or set theme roles and use M3 defaults if equal).
24. **Screen frame repeated** — extract `YbScreenColumn(modifier, scrollable, content)` in `ui/components` (insets + xl/xl2 padding), used by Today and Placeholder.
25. **iOS neutral tint twice** — apply `.tint(Color.yb.text)` once in `AppShell.body`.
26. **Duplicate iOS schemes** — XcodeGen `schemeTemplates` (or YAML anchor) for Staging/Prod.
27. **Scripts/tests** — `first_device()` in `run-android.sh`; dev app id defined once (shared env file sourced by run-*.sh and e2e.sh); fold the `/privacy` clean-URL assertion into the per-page Playwright loop.
28. **Env-name lookup belongs in shared** (supersedes 21) — add `EnvName.fromKey(key): EnvName?` in `shared/.../config/AppEnvironment.kt`; Android and iOS both call it (unknown → Android fails loudly, iOS → prod, as today; or one shared rule).
29. **Tab colours: theme already has them** (supersedes 23) — delete `neutralItemColors` and rely on `ybColorScheme` (`secondaryContainer`=surfaceRaised, `onSecondaryContainer`=text); override only a property that truly differs.
30. **iOS neutral tint once at the root** (extends 25) — `.tint(Color.yb.text)` on the root (AppShell/WindowGroup) incl. the Refresh button; Start/Complete opt in via a `YBPrimaryButtonStyle`.
31. **One tab selector for both platforms** — Maestro `open_tab.yaml`: tap tabs by label on both (Android exposes text), or a shared `TestIds.tabLabel` convention; drop the TAB_ID/TAB_LABEL pair.
32. **Generated sources wired by AGP, not by task name** — register `build/generated/openapi` via `androidComponents { onVariants { sources.kotlin?.addGeneratedSourceDirectory(...) } }` (or the KMP equivalent) so every AGP task depends on `openApiGenerate`; remove the `prepareAndroidMainArtProfile` name match. Verify `assembleProdRelease`.
33. *(optional)* design-shot frame selector: one shared marker for device frames instead of the `.phone`→`.dev` fallback (needs a tiny design-doc class addition).
34. **Web type scale hand-copied (real gap)** — `site.css` has ~100 hard-coded `font-size`s and `.t-*` classes; use the generated `--yb-type-*` variables from `tokens.css` (add aliases like the colour/space ones) so tokens.json changes reach the web.
35. **iOS `YBColors` hand-listed and drifted (real gap)** — split hues (`YBSplitPush/Pull/Legs/Core/Cardio`) missing; generate `YBColors` (Color.yb.*) into `Tokens.generated.swift` from the token tool, like Android's generated scheme; golden test updated.
36. **Web tests hard-code token colours** — compare against the CSS variable value (`getComputedStyle(...).getPropertyValue('--yb-color-background')`) or read tokens.json.
37. **CI re-lists lint commands** — add `:tools:design-tokens:check` to `scripts/lint.sh` and make CI call `./scripts/lint.sh` (Swift part only on the macOS job if needed).
38. **CI: Swift lint before the Kotlin/Native test** on the macOS job (or in a cheap ubuntu job); fail fast on formatting.
39. **CI: `HOMEBREW_NO_AUTO_UPDATE=1` + `HOMEBREW_NO_INSTALL_CLEANUP=1`** on the brew install step (or pinned cached binaries).
40. **CI: gate web and android jobs by scope too** — `changes` job outputs `web`/`android` (same rules as scope.sh); jobs `needs: changes` + `if:`.
41. **CI: cache Playwright browsers** (`~/.cache/ms-playwright`, key on the @playwright/test version); on hit only `install-deps`.
42. **e2e.sh: start web Playwright immediately in parallel** (doesn't need devices/stack); run `api_smoke` right after `dev-up`, not after builds.
43. **design-shot.mjs: batch mode** — accept several `<id> <out>` pairs; one Chromium + one page load per theme; e2e.sh calls it once. (Minor: CI `changes` job shallow fetch of base+head; `xcodegen generate --use-cache` in run-ios.sh.)
