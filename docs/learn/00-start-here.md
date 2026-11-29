# Start here — the YeahBuddy learning handbook

This is the front door to `docs/learn/`. It tells you what the app is, which guide to read in which
order, and gives you a **master path to rebuild the whole project by hand, with no AI help**.
Every file name, command and version below comes from this repo (checked on 2026-11-16).

## What YeahBuddy is

YeahBuddy (a code name; the real name isn't chosen yet, see `docs/NAMING.md`) is a **free workout
logger and exercise library plus a paid AI companion coach that remembers you**: your injuries,
your equipment, your goals and your last 7 days of training, and it suggests today's session.
It is used mid-workout in a gym, so logging a set must take under 3 seconds with one thumb, and
logging works offline and is never blocked by a paywall. It ships as a native Android app
(Jetpack Compose) and a native iOS app (SwiftUI) on top of one shared Kotlin Multiplatform core,
talking to a Ktor server backed by Postgres. (Source: `PRODUCT.md`.)

> **Read this to understand the whole system:** [how-it-all-works.md](how-it-all-works.md) explains how every part works today (apps, shared KMP code, server, admin, database), with end-to-end traces, system design, libraries and commands. Start there; the guides below go deeper.

## Reading order

| # | Guide | What you get from it |
|---|---|---|
| 1 | [BUILD-JOURNAL.md](BUILD-JOURNAL.md) | The diary of what was actually built, layer by layer, with commands and gotchas. Read the latest entries first. |
| 2 | [kmp-project-guide.md](kmp-project-guide.md) | How the Gradle modules, KMP source sets, Android, iOS and server connect. **Read this before anything else technical.** |
| 3 | [mac-setup.md](mac-setup.md) | Every tool on the Mac: what it is, how to install it, how to check it. |
| 4 | [server-and-database.md](server-and-database.md) | Ktor server, Postgres in Docker, Flyway, Exposed, tests, the container image, the planned cloud setup. |
| 5 | [android-compose.md](android-compose.md) | The Android app: Compose, ViewModel over a shared Store, Koin. |
| 6 | [ios-swiftui.md](ios-swiftui.md) | The iOS app: SwiftUI, XcodeGen, the Kotlin framework, SKIE. |
| 7 | [design-system.md](design-system.md) | `docs/design/tokens.json` → app themes; how screens are checked against the design. |
| 8 | [workflow-and-tools.md](workflow-and-tools.md) | Day-to-day workflow: milestones, git, skills, E2E, review. |
| 9 | [ai-gateway.md](ai-gateway.md) | The server's AI gateway (M09): one door for every AI call, spend guard, kill switches, fallback. |

## How the repo is organised

```
yeahbuddy/
├── settings.gradle.kts        # lists every Gradle module + the foojay JDK resolver
├── build.gradle.kts           # declares all plugins once (apply false)
├── gradle.properties          # Gradle/Kotlin flags + Android app id/name (app.id, app.name)
├── gradle/libs.versions.toml  # version catalog: every library/plugin version in one place
├── gradle/wrapper/            # Gradle wrapper (pins Gradle 9.9.1)
├── shared/                    # KMP library: model, rules, network (Ktor client), SQLDelight, Koin, TodayStore
├── androidApp/                # Jetpack Compose + Material 3 app over :shared
├── iosApp/                    # SwiftUI app; project.yml (XcodeGen) + Config.xcconfig are committed
├── server/api/                # Ktor (Netty) HTTP API: /healthz, /v1/config; Exposed + HikariCP + Flyway
├── server/migrations/         # only Flyway SQL files (V001__init.sql), packaged as a jar
├── infra/local/               # docker-compose.yml (Postgres 16 + pgvector, Mailpit) + .env.example
├── e2e/mobile/                # Maestro flows (Android + iOS)
├── e2e/web/                   # Playwright tests for web/ + design-shot.mjs screenshot script
├── web/                       # static landing, privacy, delete-account pages
├── docs/text/                 # design docs as plain text (PRD, System, Database, API, DevOps) — source of truth
├── docs/6-openapi.yaml        # the API contract
├── docs/MILESTONES.md         # feature milestones M01–M19
├── docs/status/               # one checklist per milestone + the board (README.md)
├── docs/design/               # tokens.json + design-system.html (all screens)
├── docs/learn/                # these guides
├── .claude/                   # Claude Code project skills and settings (not needed to build)
├── README.md                  # quick "run it" commands
└── CLAUDE.md                  # project rules and conventions
```

---

## Build it from zero, manually — the master path

Think of this like building an Android app with a `:core` library module, except the "core" also
compiles to iOS and to the server. Do the steps **in order**: each one only needs the ones before it,
and each ends with a check you can see with your own eyes.

### Step 0 — Prerequisites
- **Goal:** a Mac with every tool installed and verified.
- **Do:** follow [mac-setup.md](mac-setup.md) and run its "verify my machine" block at the end.
- **Verify:** `java -version` shows 17, `xcodebuild -version` shows Xcode 26, `docker ps` answers.

### Step 1 — Repo + git
- **Goal:** a private GitHub repo with the right author identity and a good `.gitignore`.
- **Files:** `.gitignore`, `.editorconfig`.
- **Commands:**
  ```sh
  mkdir yeahbuddy && cd yeahbuddy                     # make the project folder
  git init -b main                                    # start a repo with "main" as the default branch
  git config user.name "<your-name>"                        # author name for THIS repo only (no --global)
  git config user.email "<your-email>"         # personal email for THIS repo, not the work one
  gh repo create <your-github-user>/yeahbuddy --private --source=. --remote=origin   # create the private GitHub repo and link it
  ```
- **`.gitignore` essentials** (copy them from this repo's `.gitignore`):

  | Ignore | Why |
  |---|---|
  | `.gradle/`, `build/`, `.kotlin/` (but keep `gradle/wrapper/gradle-wrapper.jar`) | Build output and caches |
  | `.idea/`, `*.iml`, `.DS_Store` | IDE and macOS clutter |
  | `local.properties`, `*.apk`, `*.aab` | Your SDK path; build artifacts |
  | `iosApp/iosApp.xcodeproj/`, `DerivedData/`, `xcuserdata/` | The Xcode project is **generated** by XcodeGen |
  | `.env`, `.env.*` but `!.env.example` | Secrets never go to git; the example does |
  | `e2e/web/node_modules/`, `test-results/`, `playwright-report/`, `*.mp4` | Test output |

- **Verify:** `git config user.email` prints `<your-email>`; `git remote -v` shows
  `git@github.com:<your-github-user>/yeahbuddy.git`.

> **Gotcha:** `git config --global` would change the email for *every* repo on the Mac, including work
> ones. Always set it per repo here, and check with `git config user.email` before the first commit.

### Step 2 — Gradle skeleton + version catalog
- **Goal:** an empty multi-module Gradle build that runs.
- **Files:** `settings.gradle.kts`, `build.gradle.kts`, `gradle.properties`, `gradle/libs.versions.toml`, `gradle/wrapper/`.
- **Commands:**
  ```sh
  brew install gradle                       # a one-time global Gradle, only to generate the wrapper
  gradle wrapper --gradle-version 9.9.1     # creates ./gradlew + gradle/wrapper/* (pins the version)
  ./gradlew --version                       # from now on always use ./gradlew, never `gradle`
  ```
  Then write `settings.gradle.kts` (repositories, the `foojay-resolver-convention` plugin, `include(...)`),
  the catalog, and a root `build.gradle.kts` that lists every plugin with `apply false`.
- **Verify:** `./gradlew projects` lists `:shared`, `:androidApp`, `:server:api`, `:server:migrations`.
- **Detail:** [kmp-project-guide.md §2 and §6](kmp-project-guide.md).

### Step 3 — Shared KMP module
- **Goal:** `shared/` compiles for Android, iOS (arm64 + simulator arm64) and JVM.
- **Files:** `shared/build.gradle.kts`, `shared/src/{commonMain,commonTest,androidMain,iosMain,jvmMain,jvmTest}/`,
  `shared/src/commonMain/sqldelight/app/yeahbuddy/db/Workout.sq`.
- **Commands:** `./gradlew :shared:jvmTest` (fast), then `./gradlew :shared:allTests` (all targets).
- **Verify:** both tasks end in `BUILD SUCCESSFUL`.
- **Detail:** [kmp-project-guide.md §3](kmp-project-guide.md).

### Step 4 — Android app
- **Goal:** a Compose app that shows the Today screen from the shared `TodayStore`.
- **Files:** `androidApp/build.gradle.kts`, `AndroidManifest.xml`, `YeahBuddyApp.kt` (starts Koin), `MainActivity.kt`, `ui/`.
- **Commands:** `./gradlew :androidApp:assembleDebug` then `./gradlew :androidApp:installDebug` with an emulator running.
- **Verify:** the app opens on the emulator and shows "YeahBuddy" and a "Server" section.
- **Detail:** [android-compose.md](android-compose.md), [kmp-project-guide.md §4.1](kmp-project-guide.md).

### Step 5 — iOS app via XcodeGen
- **Goal:** a SwiftUI app that links `Shared.framework`.
- **Files:** `iosApp/project.yml`, `iosApp/Config.xcconfig`, `iosApp/iosApp/*.swift`, `Info.plist`.
- **Commands:**
  ```sh
  cd iosApp && xcodegen generate && cd ..     # project.yml -> iosApp.xcodeproj
  xcodebuild -project iosApp/iosApp.xcodeproj -scheme iosApp -destination 'generic/platform=iOS Simulator' \
    -derivedDataPath iosApp/build.noindex CODE_SIGN_IDENTITY=- CODE_SIGNING_REQUIRED=NO build   # build for the simulator from the terminal
  ```
- **Verify:** `** BUILD SUCCEEDED **`, then run it in the simulator from Xcode.
- **Detail:** [ios-swiftui.md](ios-swiftui.md), [kmp-project-guide.md §4.2](kmp-project-guide.md).

### Step 6 — Server + Postgres in Docker + Flyway
- **Goal:** `GET /healthz` answers `{"status":"ok","db":"up"}`.
- **Files:** `server/api/**`, `server/migrations/**`, `infra/local/docker-compose.yml`.
- **Commands:**
  ```sh
  docker compose -f infra/local/docker-compose.yml up -d postgres   # start Postgres in the background
  ./gradlew :server:api:run                                         # start the API on :8080 (runs migrations)
  curl localhost:8080/healthz                                       # in a second terminal
  ```
- **Verify:** the curl prints `{"status":"ok","db":"up"}`.
- **Detail:** [server-and-database.md](server-and-database.md).

### Step 7 — Tests
- **Goal:** fast unit tests for shared code and the server, plus one real-database test.
- **Commands:**
  ```sh
  ./gradlew :shared:allTests     # commonTest on JVM, iOS simulator, Android host + jvmTest (SQLDelight)
  ./gradlew :server:api:test     # ApiTest (fakes, in-memory) + DatabaseIT (Testcontainers, needs Docker)
  ```
- **Verify:** both green. If Docker is off, `DatabaseIT` is *skipped*, not failed.
- **Detail:** [server-and-database.md §9](server-and-database.md); test files: `shared/src/commonTest/…/ProgressionRuleTest.kt`,
  `ApiClientTest.kt`, `shared/src/jvmTest/…/WorkoutQueriesTest.kt`, `server/api/src/test/…/ApiTest.kt`, `DatabaseIT.kt`.

### Step 8 — E2E (Maestro + Playwright)
- **Goal:** a robot drives the real apps and the web page.
- **Files:** `e2e/mobile/flows/smoke_today.yaml`, `e2e/web/playwright.config.ts`, `e2e/web/tests/landing.spec.ts`.
- **Commands:**
  ```sh
  cd e2e/mobile && maestro test flows/smoke_today.yaml       # needs an emulator or simulator with the app installed
  cd e2e/web && npm install && npx playwright install chromium && npm test   # web tests (desktop + Pixel 7)
  ```
- **Verify:** Maestro prints every step with a green tick; Playwright shows `passed` for both projects.
- **Detail:** `e2e/README.md`, [workflow-and-tools.md](workflow-and-tools.md), [mac-setup.md](mac-setup.md) (Maestro, Playwright).

### Step 9 — Design tokens → theme
- **Goal:** colours, type and spacing come from `docs/design/tokens.json`, not hard-coded values.
- **State today:** `androidApp/…/ui/Theme.kt` still has a hand-written dark theme. Generating
  `YeahBuddyTheme` / `Tokens.swift` from tokens is an open M01 item — **planned (M01)**.
- **Verify:** compare an app screenshot with the design frame:
  `cd e2e/web && node scripts/design-shot.mjs s-today out.png`.
- **Detail:** [design-system.md](design-system.md).

### Step 10 — Milestones and status
- **Goal:** know what to build next and record progress.
- **Files:** `docs/MILESTONES.md` (what each milestone ships), `docs/status/Mxx-*.md` (checklists), `docs/status/README.md` (board).
- **Commands:**
  ```sh
  python3 .claude/skills/milestone-status/status.py show                 # board summary
  python3 .claude/skills/milestone-status/status.py next                 # which milestone is next
  python3 .claude/skills/milestone-status/status.py set M01 in-progress  # change a status
  python3 .claude/skills/milestone-status/status.py sync                 # recount ticked items
  ```
- **Verify:** `show` prints `M01 🟡 In progress 3/32 Foundation` (today's state).

### Step 11 — CI — planned (M01)
- **Goal:** GitHub Actions builds and tests every pull request.
- **State today:** no `.github/workflows/` folder exists yet. The plan (System Design, "Delivery
  pipelines"): on PR → build, unit tests, Testcontainers DB tests, lint; on merge to `main` → build
  images with Jib, push, run the migrate job on staging, deploy, smoke test. GitHub signs in to Google
  Cloud with **Workload Identity Federation** (no key files).
- **Detail:** `docs/text/2-System-Design.txt`, `docs/text/5-DevOps-and-Launch-Operations.txt`.

### Step 12 — Cloud — planned (M01 staging, M19 production)
- **Planned:** Google Cloud projects `<app>-staging` and `<app>-prod` in `europe-west1`; Cloud Run services
  `api`, `admin`, `worker` and a `migrate` job; Cloud SQL for PostgreSQL (private IP, IAM database auth);
  Secret Manager; Artifact Registry; Cloud Tasks + Cloud Scheduler; Firebase (Auth, App Check, Cloud
  Messaging, Remote Config, Hosting); infrastructure written in Terraform.
- **Detail:** [server-and-database.md §12](server-and-database.md), `docs/text/5-DevOps-and-Launch-Operations.txt`.

---

## First-day checklist

Use this the first time you clone the repo onto a Mac (after [mac-setup.md](mac-setup.md)).

- [ ] **Clone:** `git clone git@github.com:<your-github-user>/yeahbuddy.git yeahbuddy && cd yeahbuddy`
- [ ] **Set identity:** `git config user.email <your-email>` (repo-local)
- [ ] **Open in Android Studio:** *File → Open* → the repo root. Let Gradle sync. Android Studio writes
      `local.properties` (`sdk.dir=…`) for you.
- [ ] **Start the database:** `docker compose -f infra/local/docker-compose.yml up -d postgres`
- [ ] **Run the server:** `./gradlew :server:api:run`, then `curl localhost:8080/healthz` → `{"status":"ok","db":"up"}`
- [ ] **Run Android:** start the `Pixel8_API34` emulator, then `./gradlew :androidApp:installDebug`
      (or press Run on `androidApp`). The app reaches the server at `http://10.0.2.2:8080/`.
- [ ] **Run iOS:** `cd iosApp && xcodegen generate && open iosApp.xcodeproj`, pick an iPhone simulator, press Run.
- [ ] **Run tests:** `./gradlew :shared:allTests :server:api:test`
- [ ] **Run E2E:** `cd e2e/mobile && maestro test flows/smoke_today.yaml`, then `cd ../web && npm install && npm test`

> **Gotcha:** the first Gradle build downloads Gradle 9.9.1, a JDK 21 (for the server) and the Kotlin/Native
> toolchain. Expect several minutes. Later builds are fast thanks to `org.gradle.caching=true`.

## Check yourself

1. Why is `git config user.email` run without `--global` in this repo?
2. Which file do you edit to change a library version, and which to change the iOS bundle id?
3. Why is `iosApp/iosApp.xcodeproj/` in `.gitignore`, and what do you run to get it back?
4. In which order would you build a new feature: screen first or migration first? Why?
5. Which of these exist today, and which are planned: Flyway, GitHub Actions CI, Cloud Run, Testcontainers, Firebase Auth?
6. You ran `./gradlew :server:api:test` with Docker off and it passed. Did the database test run?
