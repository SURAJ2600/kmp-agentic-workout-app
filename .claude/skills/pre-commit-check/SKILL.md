---
name: pre-commit-check
description: Verify yeahbuddy code is ready to commit — formatting (Spotless/ktlint, SwiftFormat), static analysis (detekt, SwiftLint, Android lint), shared + server tests, Android debug build and iOS simulator build — scoped to what the diff touches, fixing what is safe. Use before every commit, when the user says "check my changes", "is this ready", "run the checks", "run lint", "run tests", "pre-commit", "verify", or when the git-commit skill asks for it.
---

# Pre-commit check (yeahbuddy)

Run the same gate CI runs, but only the parts the diff touches while iterating,
and **everything the diff touches** before a commit. Fix what is safe to fix;
report the rest.

> **Exact commands live in the project `CLAUDE.md` → "Commands".** Read that
> section first and prefer it. The task names below are typical examples for this
> Gradle layout (`:shared`, `:androidApp`, `:server:api`, `:server:migrations`)
> and may differ — if a task doesn't exist, check it with `./gradlew --dry-run <task>`
> rather than guessing (`./gradlew tasks` currently fails on AGP's Compose Preview task for `devRelease`).

> Lint is a **required gate** before every commit and before raising a PR. `./scripts/lint.sh` runs every lint check the way CI does (Spotless, detekt, design-tokens check, SwiftFormat, SwiftLint); Android lint is `:androidApp:lintDevDebug`. Never skip a lint step silently.

## Step 0 — scope: what changed?

```bash
git fetch -q origin main 2>/dev/null
git diff --name-only origin/main...HEAD   # committed on this branch
git diff --name-only HEAD                 # uncommitted (staged + unstaged)
git ls-files --others --exclude-standard  # new untracked files
```

Map each path to the blocks it needs:

| Path changed | Blocks to run |
|---|---|
| `shared/**` | A Format, B Static, C Shared tests, E Android build, F iOS build |
| `androidApp/**` | A, B, E |
| `iosApp/**` | F (and SwiftLint/SwiftFormat) |
| `server/**` (api, admin, worker, core, modules) | A, B, D Server tests |
| `server/migrations/**` | D (migration + DB tests use Testcontainers) |
| `gradle/libs.versions.toml`, `*.gradle.kts`, `gradle.properties`, `build-logic/**` | everything (A–F) |
| `docs/design/tokens.json`, `tools/design-tokens/**` | `./gradlew :tools:design-tokens:check`, then E and F |
| `scripts/**`, `.github/**` | shellcheck / actionlint (see Block G) |
| `docs/**`, `*.md`, `.claude/**` only | nothing — report "no code changed" and stop |

Why `shared/**` triggers both app builds: a change in common code can break
`androidMain`, `iosMain` or the Swift API that SKIE generates.

## Step 0.5 — secrets and junk

Before any build, scan the change list for files that must never be committed:
`.env*`, `local.properties`, `*.jks`, `*.keystore`, `*.p8`, `*.p12`,
service-account JSON, real `google-services.json` / `GoogleService-Info.plist`,
anything under `build/`, `.gradle/`, `.kotlin/`, `DerivedData/`, `xcuserdata/`.
Also `git diff | grep -nEi '(api[_-]?key|secret|password|bearer [a-z0-9])'`.
Any hit → stop and report it; don't continue to tests.

## Block A — format (auto-fix)

```bash
./gradlew spotlessApply      # ktlint for *.kt / *.kts via Spotless
./gradlew spotlessCheck      # confirm clean
```

Formatting is always safe to apply. If it modified files, say which ones so they
get re-staged.

## Block B — static analysis

```bash
./gradlew detekt
```

- Fix real findings (unused code, long methods you just wrote, swallowed exceptions,
  `GlobalScope`, magic numbers in rules code).
- Don't add a `@Suppress` or a baseline entry to make it pass unless the user agrees;
  if you must, explain why in a comment next to it.

## Block C — shared tests

```bash
./gradlew :shared:jvmTest            # fast loop while iterating (commonTest on JVM)
./gradlew :shared:allTests           # before commit: JVM + iOS simulator + Android host tests
```

- `commonTest` runs on every target; a test that passes on JVM can fail on iOS
  (e.g. `Dispatchers.IO`, Java-only APIs, string formatting). `allTests` catches that.
- While iterating, scope with `--tests "app.yeahbuddy.rules.*"`.

## Block D — server tests

```bash
./gradlew :server:api:test :server:admin:test :server:worker:test
./gradlew koverVerify          # minimum coverage (koverXmlReport for the report)
```

- Database/integration tests (`*IT.kt`) use Testcontainers → Docker must be running.
  They are marked `disabledWithoutDocker = true`, so with Docker off they are
  **skipped, not failed** — a green run can hide them. Check `docker info` first; if
  Docker is down, say "DB tests skipped: Docker not running" in the report.

## Block E — Android

```bash
./gradlew :androidApp:lintDevDebug
./gradlew :androidApp:testDevDebugUnitTest
./gradlew :androidApp:assembleDevDebug
./gradlew :androidApp:assembleProdRelease   # when build files, R8/proguard or release-only code changed
```

Lint errors must be fixed; warnings you introduced should be fixed.

## Block F — iOS (only if `iosApp/**` or `shared/**` changed, macOS only)

```bash
swiftformat iosApp --lint     # or `swiftformat iosApp` to apply
swiftlint --strict
cd iosApp && xcodegen generate && cd ..            # only if project.yml or Swift files were added
xcodebuild -project iosApp/iosApp.xcodeproj -scheme iosApp \
  -destination 'generic/platform=iOS Simulator' -derivedDataPath iosApp/build.noindex CODE_SIGN_IDENTITY=- CODE_SIGNING_REQUIRED=NO build
xcodebuild test -project iosApp/iosApp.xcodeproj -scheme iosApp \
  -destination 'platform=iOS Simulator,name=iPhone 17 Pro' -derivedDataPath iosApp/build.noindex CODE_SIGN_IDENTITY=- CODE_SIGNING_REQUIRED=NO   # iosAppTests
```

- The Xcode build runs the Gradle task that compiles the shared framework, so
  it also proves the SKIE-generated Swift API still matches the Swift code.
- Scheme `iosApp` = dev (Debug); `iosApp-Staging` / `iosApp-Prod` for the other environments.
- If Xcode / simulators aren't available, report "iOS build skipped: <reason>".

## Block G — scripts and CI (only if `scripts/**` or `.github/**` changed)

```bash
docker run --rm -v "$PWD:/mnt" -w /mnt koalaman/shellcheck:stable scripts/*.sh .claude/skills/e2e/scope.sh
docker run --rm -v "$PWD:/repo" -w /repo rhysd/actionlint
```

## Iterating vs. before commit

| Moment | Run |
|---|---|
| While coding | Only the one module's fastest check (e.g. `:shared:jvmTest --tests ...`) |
| Before commit | Every block the full diff maps to, from a clean `git status` view |
| Before PR / after rebase | Everything (A–G) once |

Don't pass `--rerun-tasks`, `--no-build-cache` or `--no-configuration-cache` unless
diagnosing a cache bug — they turn a seconds-long incremental run into minutes.

## On failure

1. Read the first real error (scroll past "BUILD FAILED" noise; look for `e:` or `FAILED`).
2. Fix safe things directly: formatting, imports, obvious compile errors you caused,
   a test you just wrote with a wrong expectation that the intended behaviour disproves.
3. **Don't** "fix" a failing test by changing its assertion to match current output
   unless you've confirmed the behaviour is intended. Report it instead.
4. Stop after **two** failed attempts on the same error and report it.

## Report

```
Pre-commit check (touched: shared, androidApp)
  Format (spotless)   ✅  2 files reformatted: TodayStore.kt, TodayScreen.kt
  detekt              ✅
  Shared tests        ✅  48 tests (jvm + iosSimulatorArm64)
  Server tests        —   not touched
  Android lint/build  ✅
  iOS build/lint      ✅

Ready to commit. Re-stage the reformatted files.
```

or

```
Pre-commit check (touched: server)
  Format              ✅
  detekt              ❌ 1 issue
  Server tests        ❌ 2 failures

Needs attention:
- server/api/.../SyncRoutes.kt:88 — TooGenericExceptionCaught (catching Exception hides CancellationException)
- SyncPushTest.given_duplicateChangeId_when_push_then_appliedOnce — expected 1 row, got 2
```

Keep the report short; one line per issue with `file:line`.
