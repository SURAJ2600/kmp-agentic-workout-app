# Development guide

This is the developer setup guide for YeahBuddy. The project is a workout logger with an AI coach, built as one Kotlin Multiplatform
`shared` module used by an Android app, an iOS app and a Ktor server, plus local Postgres and a static site.

```
Android (Compose) ─┐
                   ├─► shared (KMP: models, rules, Ktor client, SQLDelight, Koin) ──HTTP──► server/api (Ktor) ──► Postgres
iOS (SwiftUI) ─────┘                         ▲                                                  │
                                             └──────── same @Serializable models (JVM target) ──┘
```

## Folders

| Folder | What it is |
|---|---|
| `shared/` | Kotlin Multiplatform library (Android, iOS arm64 + simulator, JVM). `model/` API models, `rules/` ProgressionRule, `network/` ApiClient, `sqldelight/` on-device DB, `di/` Koin, `today/` TodayStore (screen state as a StateFlow). |
| `androidApp/` | Jetpack Compose + Material 3 app, 4-tab adaptive shell. `TodayViewModel` wraps the shared `TodayStore`. Flavors: `dev` (`app.yeahbuddy.dev`, local server), `staging`, `prod`. |
| `iosApp/` | SwiftUI app, 4-tab shell. `project.yml` is the XcodeGen spec; the `.xcodeproj` is generated and not committed. Environments in `Config/*.xcconfig`; tests in `iosAppTests/`. |
| `server/api/` | Ktor (Netty) API: `GET /healthz` (liveness), `GET /readyz` (readiness, checks the DB), `GET /v1/config`, JSON errors, `X-Request-Id`, `X-Server-Version`. Exposed + HikariCP + Flyway. |
| `server/admin/`, `server/worker/` | Service skeletons (health checks only for now). |
| `server/core/`, `server/modules/` | Code every service shares (HTTP plugins, errors, health, build info) and feature modules (`identity`). |
| `server/migrations/` | Flyway SQL files only (`src/main/resources/db/migration/`), packaged as a jar the API loads. |
| `build-logic/` | Gradle convention plugins for the server modules (`yb.jvm-library`, `yb.ktor-service`). |
| `infra/local/` | `docker-compose.yml` for Postgres 16 + pgvector, the Firebase Auth emulator and Mailpit. |
| `web/` | Static landing page, privacy, terms and delete-account pages. |
| `scripts/` | `dev-up.sh`, `run-android.sh`, `run-ios.sh`, `e2e.sh`, `lint.sh` (see below). |
| `e2e/` | Maestro flows for both apps and Playwright tests for `web/` ([e2e/README.md](../e2e/README.md)). |
| `tools/design-tokens/` | Turns `docs/design/tokens.json` into Compose, Swift and CSS token files (checked in). |
| `gradle/libs.versions.toml` | Version catalog: every library/plugin version, in one place. |
| `.github/` | CI workflow (`ci.yml`) and Dependabot. |
| `docs/` | Design, planning, status and learning documents. |

## Prerequisites

- JDK 17+ to run Gradle (`java -version`). The server compiles with JDK 21; Gradle finds an installed one
  or downloads it (foojay toolchain resolver).
- Android SDK (Android Studio installs it). Create `local.properties` with `sdk.dir=/Users/<you>/Library/Android/sdk`
  if Android Studio hasn't already.
- Xcode 26+ and XcodeGen (`brew install xcodegen`).
- Docker Desktop (local services and the Testcontainers tests).
- For E2E: Maestro (`maestro --version`), an Android emulator `Pixel8_API34`, the "iPhone 17 Pro" simulator,
  `jq`, Node 24. For lint: SwiftLint and SwiftFormat (`brew install swiftlint swiftformat`).

Every command below is run from the repo root. `./gradlew` is the Gradle wrapper: it downloads the exact
Gradle version this project uses, so you don't need Gradle installed.

## Run it

**1. Local stack** (Postgres on 5432, Auth emulator UI http://localhost:4000, Mailpit http://localhost:8025, API on :8080)
```sh
./scripts/dev-up.sh            # Docker services + the API in the background (log: build/dev/server.log); waits on /readyz
./scripts/dev-up.sh --stop     # stop the API
docker compose -f infra/local/docker-compose.yml down   # stop the Docker services (data stays in the pgdata volume)
```
Or by hand: `docker compose -f infra/local/docker-compose.yml up -d`, then `./gradlew :server:api:run` (Ctrl+C to stop).
```sh
curl localhost:8080/healthz     # liveness, no DB: {"status":"ok","version":"0.1.0+<sha>"}
curl localhost:8080/readyz      # readiness: {"status":"ok","version":"0.1.0+<sha>","db":"up"} (503 when the DB is down)
curl -i localhost:8080/v1/config   # app config; every response has an X-Server-Version header
```
Config is in `server/api/src/main/resources/application.conf`; env vars `DB_URL`, `DB_USER`, `DB_PASSWORD`
(the API's own `app_api` login), `FLYWAY_USER`, `FLYWAY_PASSWORD` (the `app_owner` login migrations use) and `PORT`
override it (see `infra/local/.env.example`; `dev-up.sh` loads `infra/local/.env` if it exists).

Container image (Jib, no Dockerfile): `./gradlew :server:api:jibDockerBuild` → `docker run -p 8080:8080 -e DB_URL=jdbc:postgresql://host.docker.internal:5432/yeahbuddy yeahbuddy-api`

**2. Tests and lint**
```sh
./scripts/lint.sh                  # Spotless (ktlint), detekt, design-tokens check, SwiftFormat, SwiftLint — the same script CI runs
./gradlew :shared:allTests         # commonTest on JVM, iOS simulator and Android host + jvmTest (SQLDelight)
./gradlew :server:api:test :server:admin:test :server:worker:test   # Testcontainers Postgres (skipped if Docker is off)
./gradlew koverXmlReport koverVerify                                # coverage
./gradlew :tools:design-tokens:check                                # generated token files match tokens.json
```

**3. Android** (the dev flavor talks to the local server; the emulator reaches your Mac at `10.0.2.2`)
```sh
./scripts/run-android.sh                       # boot Pixel8_API34 if needed, install and open the dev app
./gradlew :androidApp:assembleDevDebug         # APK in androidApp/build/outputs/apk/dev/debug/
./gradlew :androidApp:lintDevDebug :androidApp:testDevDebugUnitTest
./gradlew :androidApp:assembleProdRelease      # release build
```
Or open the repo root in Android Studio and run `androidApp` (build variant `devDebug`).

**4. iOS** (scheme `iosApp` = dev build `app.yeahbuddy.dev` → `http://localhost:8080/`; `iosApp-Staging`, `iosApp-Prod`)
```sh
./scripts/run-ios.sh                           # boot iPhone 17 Pro, build, install and open the dev app
cd iosApp && xcodegen generate && open iosApp.xcodeproj    # or run it from Xcode
# command line:
xcodebuild -project iosApp/iosApp.xcodeproj -scheme iosApp -destination 'generic/platform=iOS Simulator' \
  -derivedDataPath iosApp/build.noindex CODE_SIGN_IDENTITY=- CODE_SIGNING_REQUIRED=NO build
xcodebuild test -project iosApp/iosApp.xcodeproj -scheme iosApp \
  -destination 'platform=iOS Simulator,name=iPhone 17 Pro' -derivedDataPath iosApp/build.noindex CODE_SIGN_IDENTITY=- CODE_SIGNING_REQUIRED=NO
```
Xcode runs `./gradlew :shared:embedAndSignAppleFrameworkForXcode` before compiling Swift, so Kotlin changes
are picked up automatically. Re-run `xcodegen generate` after editing `project.yml` or adding Swift files.

**5. E2E** (details in [e2e/README.md](../e2e/README.md))
```sh
./scripts/e2e.sh               # only the suites your change touches (vs main): ios / android / web / api
./scripts/e2e.sh --all         # everything: both apps in light + dark (in parallel), Playwright, API smoke
./scripts/e2e.sh --only web    # one or more suites, comma-separated
```
Results, screenshots and design frames go to `e2e/artifacts/<timestamp>/` (git-ignored).

**6. CI** — `.github/workflows/ci.yml` runs on pull requests and pushes to `main`: lint, shared + server tests
with coverage, Android, Playwright; the macOS iOS job only when `iosApp/`, `shared/` or the version catalog
change. Dependabot opens weekly update PRs (Kotlin, AGP, SKIE and sentry-cocoa are upgraded by hand).

## Rename the app

| Platform | Where | What |
|---|---|---|
| Android | `gradle.properties` | `app.id` (applicationId) and `app.name` (launcher label) |
| iOS | `iosApp/Config/Base.xcconfig` | `APP_BASE_ID` (bundle id) and `APP_BASE_NAME` (display + product name); `Dev`/`Staging` add `.dev`/`.staging` |

That's all that's needed for the store identity. Optional, cosmetic: the Kotlin packages (`app.yeahbuddy.*`)
and `rootProject.name` in `settings.gradle.kts`; rename packages with Android Studio's *Refactor → Rename*.

## Gotchas

- **AGP 9 changes**: the Android app has no `kotlin-android` plugin (AGP compiles Kotlin itself), and `shared`
  uses `com.android.kotlin.multiplatform.library` with `kotlin { android { } }` instead of `androidTarget()`.
  Many tutorials online still show the old way.
- **Base URLs**: Android emulator → `http://10.0.2.2:8080/` (dev flavor in `androidApp/build.gradle.kts`); iOS simulator →
  `http://localhost:8080/` (in `iosApp/Config/Dev.xcconfig`). A real phone needs your Mac's LAN IP. Plain `http` is only
  allowed for dev (`usesCleartextTraffic` / `NSAllowsLocalNetworking`).
- **`//` in .xcconfig is a comment**, which is why the URL is written `http:/$()/localhost:8080/`.
- **First builds are slow** (Kotlin/Native toolchain, Gradle, Docker images). Later builds are fast.
- **Swift sees Kotlin through SKIE**: `StateFlow` becomes an `AsyncSequence` (`for await`), sealed types work with
  `onEnum(of:)`. Kotlin top-level functions show up as `FileNameKt.function` (e.g. `IosKoinKt.setUpKoin`).
- **iOS simulator is Apple Silicon only** (no `iosX64` target), so Intel Macs can't run it.
- **Jib builds a linux/amd64 image** (what cloud hosts run). On an Apple Silicon Mac it runs under emulation: fine for a smoke test.
- **Never edit a migration that already ran.** Add `V002__something.sql` instead.
- **Port 8080 busy?** Run the server with `PORT=8090 ./gradlew :server:api:run` (the dev apps expect 8080).
- **dev-up.sh says the volume is from an older setup?** The DB owner is `app_owner` since M01 and roles are only
  created for a new volume: `docker compose -f infra/local/docker-compose.yml down -v` (deletes local data only).
- **`./gradlew tasks` fails** (AGP's Compose Preview task for `devRelease`). Check a task with `./gradlew --dry-run <task>`.
