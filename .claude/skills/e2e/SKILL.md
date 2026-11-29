---
name: e2e
description: Write and run end-to-end (E2E) tests for yeahbuddy - Maestro flows for the Android (Compose) and iOS (SwiftUI) apps, Playwright tests for the static web/ site and the future admin panel. Use when asked to "write an e2e test", "maestro flow", "run the smoke test", "playwright test", "test the landing page", "record a flow", "testTag", "accessibilityIdentifier", "test on foldable/tablet", or to verify a visible UI change in a real simulator/emulator/browser.
---

# E2E testing (Maestro + Playwright)

Complements the owner's personal skills `mobile-e2e` (record a Maestro run, attach to Linear/PR) and `web-e2e`
(record a Playwright run). Use those for the evidence workflow; this skill is the project-specific setup. Do not copy them here.

## Layout

```
e2e/
  mobile/flows/            Maestro flows (*.yaml), one per user journey
  mobile/flows/subflows/   reusable steps (launch, seed, login) pulled in with runFlow
  mobile/artifacts/        ad-hoc recordings + screenshots (git-ignored)
  artifacts/<timestamp>/   one scripts/e2e.sh run: summary, logs, screenshots, design frames (git-ignored)
  web/                     Playwright project (TypeScript): tests/, playwright.config.ts
```

## Maestro (mobile)

- Install: `brew tap mobile-dev-inc/tap && brew install maestro` (or `curl -fsSL "https://get.maestro.mobile.dev" | bash`). Needs Java 17+. Check: `maestro --version`.
- Flows target the **dev** app, `app.yeahbuddy.dev` on both platforms (the build pointed at the local server). Every flow starts with
  `appId: "${typeof APP_ID === 'undefined' ? 'app.yeahbuddy.dev' : APP_ID}"` then `---`, so `-e APP_ID=…` can pick another
  build (a flow-level `env:` default would win over `-e`, so don't use one for APP_ID).
- Run everything for your change: `./scripts/e2e.sh` (see "What to run" below).
- Run one flow: `maestro --device <udid or serial> test e2e/mobile/flows/smoke_shell.yaml` (`maestro list-devices`).
- Run all with a tag: `maestro test --include-tags smoke flows/`.
- Check syntax without a device: `maestro check-syntax e2e/mobile/flows/smoke_shell.yaml`.
- Inspect what Maestro sees: `maestro hierarchy`. Use this before writing selectors.

### iOS simulator
```sh
./scripts/run-ios.sh                # boots "iPhone 17 Pro", xcodegen, builds scheme iosApp (Debug = dev), installs, opens
./scripts/run-ios.sh --no-launch    # install only; prints the simulator UDID last
xcrun simctl ui <udid> appearance dark   # theme (light/dark)
```
By hand: `xcodebuild … -scheme iosApp -derivedDataPath iosApp/build.noindex`, then
`xcrun simctl install <udid> iosApp/build.noindex/Build/Products/Debug-iphonesimulator/YeahBuddy.app` (the app is always `YeahBuddy.app`).

### Android emulator
```sh
./scripts/run-android.sh               # boots Pixel8_API34 if no device, installDevDebug, opens app.yeahbuddy.dev
./scripts/run-android.sh --no-launch   # install only; prints the device serial last
adb shell cmd uimode night yes         # dark theme (no = light)
```
The `emulator` on PATH can be broken; the script uses `~/Library/Android/sdk/emulator/emulator`.

### Server URLs (the app reads them at build time)
- Android emulator reaches the Mac at `http://10.0.2.2:8080/`; iOS simulator uses `http://localhost:8080/`.
- Flows that need the server or data: `./scripts/dev-up.sh` first (Docker services + API, waits on `/readyz`). `e2e.sh` does this for you.
- `smoke_shell.yaml` asserts `today_server_version` matches `\d+\.\d+\.\d+.*`, which only shows once the local server answered.

### Selectors: one convention for both apps
Prefer stable ids over visible text once a screen has real content. Same string on both platforms:
- Ids live in one list for both apps: `shared/src/commonMain/kotlin/app/yeahbuddy/testing/TestIds.kt` (`TestIds.TODAY_REFRESH`; Swift `TestIds.shared.TODAY_REFRESH`).
- Compose: `Modifier.testTag(TestIds.TODAY_REFRESH)` and, in the root composable, `Modifier.semantics { testTagsAsResourceId = true }` so Maestro can see tags as `id:`.
- SwiftUI: `.accessibilityIdentifier(TestIds.shared.TODAY_REFRESH)`. iOS tab-bar buttons ignore identifiers: tap tabs by label on both platforms (`tapOn: Workouts`).
- Naming: `<screen>_<element>` in snake_case (`today_refresh`, `session_add_set`, `rest_timer_skip`).
- Maestro: `- tapOn: { id: "today_refresh" }`. Text is fine for static labels.

### Seeding the local DB
Put SQL in `e2e/mobile/seed/*.sql` (create the folder when needed) and apply with
`docker exec -i <postgres-container> psql -U <user> -d yeahbuddy < e2e/mobile/seed/<file>.sql` before the flow.
Never edit an existing migration for test data. The app is offline-first, so also use `launchApp: { clearState: true }` to reset the on-device DB.

### Subflows
`- runFlow: subflows/launch.yaml` (path is relative to the calling flow). Pass values with `env:`.

### Start state: the test-setup shortcut (dev builds only)
A flow that tests what comes **after** onboarding starts with `subflows/test_setup.yaml`, not with the welcome pages
and the six questions (that tap-through cost ≈ 30 s per flow):
```yaml
- runFlow:
    file: subflows/test_setup.yaml
    env: { ONLINE: "true", UNITS: lb, HEALTH: "yes", REST: "5" } # all optional
```
It clears the app and opens `yeahbuddy-e2e://setup?units=…&health=…&rest=…`, handled by `TestSetupActivity` in
`androidApp/src/dev/` (the dev flavor source set: never in staging/prod). It calls the real shared code (Get started,
the health-consent answer, onboarding's save with "onboarding done", the unit) and opens Today. `ONLINE: "true"` also
waits until the guest reached the local server; `REST` makes every rest that many seconds (default: the real
60–90 s; the manual lock-screen check keeps the real timer). A bad parameter fails the flow (Today never shows; the
reason is in `adb logcat -s YbTestSetup`). iOS has no shortcut yet: there the subflow taps through.
Only the onboarding and auth flows (`onboarding_*`, `auth_*`) keep tapping through `start_guest.yaml` (`workout_program_pr_resume` too for now: its rest-notification check failed once on the shortcut, not yet investigated).

### Recording and evidence
- `maestro record flows/<flow>.yaml e2e/mobile/artifacts/<name>.mp4` renders a video.
- Failure screenshots / logs: `maestro test --debug-output e2e/mobile/artifacts/debug flows/...`.
- Web evidence: `e2e/web/playwright-report/`, `e2e/web/test-results/` (traces, screenshots). All git-ignored.
- For PR/ticket evidence follow the personal `mobile-e2e` / `web-e2e` skills.

### Foldable and tablet
Layouts depend on window size class, not device. Run each journey on: phone (iPhone 17 Pro / Pixel 8), tablet (iPad Pro 11 / Pixel Tablet AVD), and Android foldable AVD (Pixel Fold). Same flow files; add `tags: [adaptive]` to ones that assert list-detail panes. Maestro cannot change fold posture; use the emulator's "Extended controls > Virtual sensors > Posture" by hand or `adb` and note it in the evidence. Rotate with `- setOrientation: LANDSCAPE_LEFT` (Maestro 2.x; verify with `maestro check-syntax`).

## Playwright (web/ and the admin panel later)

```sh
cd e2e/web
npm install && npx playwright install chromium     # once
npm test                       # starts a static server for ../../web on :4173 (webServer in config), runs desktop + mobile projects
npx playwright test --ui       # debug UI
npm run report                 # open HTML report
BASE_URL=http://localhost:3000 npm test   # point at a different app (admin panel, when it exists): skips the static server
```
- Tests live in `e2e/web/tests/*.spec.ts`. Prefer `getByRole` / `getByLabel`; fall back to `data-testid`.
- Admin panel: add a new `projects` entry or a second config with its own `baseURL`/`webServer`; keep the landing tests untouched.

## What to run: only what changed
```sh
./scripts/e2e.sh                   # runs what scope.sh picks (vs main); --base HEAD~1, --all, --only ios,web
.claude/skills/e2e/scope.sh        # just print the suites: ios / android / web / api, or none
```
**Which flows (the owner, 2026-11-24):** during fix/iterate loops `./scripts/e2e.sh` runs only the flows for what changed
(default `--changed`: flows changed vs `--base`, flows that use a changed subflow at any depth, plus `smoke_shell`;
`--flows a,b` names them). The full regression of old flows runs **once, right before merge**:
`./scripts/e2e.sh --regression` (`--all` implies it). Android animations are off during the run and restored after.
`summary.txt` ends with each flow's time (from Maestro's JUnit report, `android/<theme>/report.xml`).
**Speed rules (the owner, 2026-11-18):** by default `e2e.sh` runs Maestro on **Android only, dark only** (iOS is dropped from the scope; `--both-phones` keeps it, `--only ios` forces it; `--themes light,dark` adds light). The full both-phones × both-themes run is once, after all launch milestones. Write 2–3 flows per milestone, not one per variant of the same path.
With `--both-phones`, `e2e.sh` builds and installs both dev apps, runs Maestro on iOS and Android **in parallel**, in each theme,
plus Playwright and the api smoke, then captures the design frames for the platforms that ran. Results:
`e2e/artifacts/<timestamp>/summary.txt` (non-zero exit on any ❌), app screenshots in `screens/`, design frames in `design/`.
CI uses the same rule to decide whether the macOS iOS job runs (plus `gradle/libs.versions.toml`).
E2E runs **only for what the change touches** — `.claude/skills/e2e/scope.sh` (vs `main`) prints `ios` / `android` / `web` / `api` or `none`: iOS for `iosApp/`·`shared/`·`e2e/mobile/`, Android for `androidApp/`·`shared/`·`e2e/mobile/`, web for `web/`·`e2e/web/`, api smoke (`/healthz`, `/readyz`, `/v1/config`, no devices) for `server/`·`infra/local/`; docs/skills/CI only → no E2E (unit tests + lint still run).

## Design check: compare the app with the design

Every UI change ends with this check (CLAUDE.md › Definition of done, step 6).
1. Capture the app screen: Maestro `- takeScreenshot: e2e/mobile/artifacts/<milestone>/<screen>-ios` (and `-android`), or `xcrun simctl io booted screenshot` / `adb exec-out screencap -p`.
2. Capture the design frame at the same scale (3×, ≈ iPhone resolution):
   ```sh
   cd e2e/web && node scripts/design-shot.mjs s-today ../mobile/artifacts/<milestone>/s-today-design.png            # dark
   node scripts/design-shot.mjs s-today ../mobile/artifacts/<milestone>/s-today-design-light.png --theme light
   node scripts/design-shot.mjs s-android-today out.png        # Android frames have their own ids
   ```
   Screen ids are in the Screens index of `docs/design/design-system.html` (`s-…`).
3. Open both images and compare: layout order and hierarchy, colours (tokens, orange only on Start/Complete), type roles and sizes, spacing rhythm, radii, icons/pictograms, copy, and the state shown (empty/error/offline). Pixel-perfect is not the goal (fonts and OS chrome differ); the design's structure and tokens are.
4. Fix real mismatches; record intentional differences in the milestone file's Log with the reason. Save both images as evidence.

## Natural-language E2E (pending decision)

PLACEHOLDER. Not adopted yet. Top 2 candidates (details in the research report):
1. Maestro AI commands (`assertWithAI`, `assertNoDefectsWithAI`, experimental, need free Maestro Cloud login) plus Maestro MCP so Claude Code drives the device: same tool for Android + iOS.
2. Midscene.js (open source, vision model, Android + iOS, bring your own model key) or, Android-only, Google Journeys via the `android` CLI.
Do not rely on either until the owner decides.
