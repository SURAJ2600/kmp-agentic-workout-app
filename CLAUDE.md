# YeahBuddy (code name)

Workout logger + AI companion coach that remembers the user (injuries, equipment, history). Goal: make money with subscriptions and teach the owner KMP + full-stack along the way.

## Who you're working with — keep him in the loop

The owner is an experienced **Android developer** learning KMP, SwiftUI, Ktor, Postgres/Cloud SQL, cloud infra, email (Resend) and AI chat through this project.
- For every change: say what you did, why, and how it works, in simple words. Bridge from Android (Room→SQLDelight, Hilt→Koin, Retrofit→Ktor client, WorkManager→sync outbox).
- Deep "how does X work" questions → use the `/explain` skill (saves to `docs/learn/`).
- He often uses voice input; read past transcription errors ("maelstrom" = milestone, "cloud.md" = CLAUDE.md, "Recent" = Resend).

## Where things are

| Path | What |
|---|---|
| `docs/1-PRD.pdf` … `docs/6-openapi.yaml` | Design docs — the source of truth. **Read `docs/text/*.txt`, never the PDFs.** Don't edit them. |
| `docs/PRD-addendum-ai-routing.md` | **PRD addendum (the owner, 2026-11-25): on-device AI vs OpenRouter routing, `OnDeviceModel`/`AiRouter`, coach agent on **Koog** (server), memory approach (Postgres + rules, no Graphiti/LangChain), assistant integration (M20). Wins over the PRD where they differ.** |
| `docs/MILESTONES.md` | Feature milestones M01–M20 (each ships one complete feature across all layers). No dates. |
| `docs/status/` | One checklist per milestone + `README.md` board. **Update after every finished item.** |
| `docs/design/` | **Design system:** `tokens.json` (source of truth for colours, type, spacing, radius, sizes, motion), `design-system.html` (visual doc: tokens, components, all screens with specs; open in a browser), `design-system.pdf`. Direction: Munich '72 Sport System. |
| `PRODUCT.md`, `.impeccable/` | Impeccable design context (product brief + direction contract). |
| `docs/NAMING.md` | App-name shortlist (name not chosen yet). |
| `shared/` | KMP library (Android, iOS arm64/sim, JVM): `model/`, `rules/`, `network/` (Ktor client), `sqldelight/`, `di/` (Koin), `today/` (Store pattern), `config/` (environment, base URL), `crash/`, `testing/TestIds` (E2E ids for both apps). |
| `androidApp/` | Compose + Material 3; ViewModels wrap shared Stores. Flavors `dev` (`app.yeahbuddy.dev` → local server at 10.0.2.2:8080), `staging`, `prod`. |
| `iosApp/` | SwiftUI; `project.yml` (XcodeGen) is committed, `.xcodeproj` is generated. Environments in `Config/{Base,Dev,Staging,Prod}.xcconfig`; schemes `iosApp` (Debug = dev, `app.yeahbuddy.dev`), `iosApp-Staging`, `iosApp-Prod`; tests in `iosAppTests/`. The built app is always `YeahBuddy.app`. |
| `server/` | Ktor services: `api/` (Exposed, HikariCP, Flyway), `admin/`, `worker/`, shared `core/` (security headers, errors, `/healthz` liveness + `/readyz` readiness, `X-Server-Version`), feature `modules/`; `migrations/` holds the SQL. Convention plugins in `build-logic/`. |
| `infra/local/` | docker compose: Postgres 16 + pgvector (owner `app_owner`, services log in as their own roles), Firebase Auth emulator, Mailpit. Overrides in `infra/local/.env` (copy `.env.example`). |
| `web/` | Static landing, privacy, terms, delete-account pages. |
| `scripts/` | `dev-up.sh` (local stack), `run-android.sh` / `run-ios.sh` (build + install the dev app), `e2e.sh`, `lint.sh`. |
| `e2e/` | Maestro flows (`mobile/flows/`), Playwright (`web/`); `e2e.sh` writes runs to `e2e/artifacts/<timestamp>/` (git-ignored). |
| `tools/design-tokens/` | Generates Compose / Swift / CSS tokens from `docs/design/tokens.json`. |
| `.github/` | CI (`workflows/ci.yml`) and Dependabot. |
| `.claude/skills/` | Project skills — see `.claude/skills/README.md`. |

## Commands (run from repo root)

```sh
./scripts/dev-up.sh                                               # local stack: Docker services + API on :8080, waits on /readyz (--stop to stop the API)
./scripts/run-android.sh                                          # boot Pixel8_API34, install + open the dev app
./scripts/run-ios.sh                                              # boot iPhone 17 Pro, build, install + open the dev app
./scripts/e2e.sh                                                  # E2E for what the change touches (--all, --only ios,web)
./scripts/ci-local.sh                                             # CI's jobs on this Mac (GitHub CI is paused); required before every push to main (--all for everything)
./scripts/lint.sh                                                 # every lint check, as CI runs it (spotlessCheck, detekt, tokens check, SwiftFormat, SwiftLint; `kotlin`/`swift` for one part)
./gradlew spotlessApply                                           # fix Kotlin formatting (swiftformat iosApp for Swift)
./gradlew :shared:allTests                                        # shared tests (JVM, iOS sim, Android host)
./gradlew :shared:jvmTest                                         # fast shared tests while iterating
./gradlew :server:api:test :server:admin:test :server:worker:test # server tests (Testcontainers needs Docker; skipped if off)
./gradlew koverXmlReport koverVerify                              # coverage report + minimum coverage check
./gradlew :tools:design-tokens:check                              # token tests + generated files up to date (:generate to rewrite)
./gradlew :androidApp:lintDevDebug :androidApp:testDevDebugUnitTest :androidApp:assembleDevDebug   # Android (installDevDebug to run)
./gradlew :androidApp:assembleProdRelease                         # Android release build
cd iosApp && xcodegen generate                                    # after editing project.yml / adding Swift files
xcodebuild -project iosApp/iosApp.xcodeproj -scheme iosApp -destination 'generic/platform=iOS Simulator' -derivedDataPath iosApp/build.noindex CODE_SIGN_IDENTITY=- CODE_SIGNING_REQUIRED=NO build
xcodebuild test -project iosApp/iosApp.xcodeproj -scheme iosApp -destination 'platform=iOS Simulator,name=iPhone 17 Pro' -derivedDataPath iosApp/build.noindex CODE_SIGN_IDENTITY=- CODE_SIGNING_REQUIRED=NO   # iosAppTests
./gradlew :server:api:jibDockerBuild -Pserver.gitSha=$(git rev-parse --short HEAD)   # server image (sha is "dev" without -P)
```
Health: `/healthz` = liveness (no DB), `/readyz` = readiness (`db` up/down, 503 when down). Without Docker on: `docker compose -f infra/local/docker-compose.yml up -d` then `./gradlew :server:api:run`.
`./gradlew tasks` currently fails (AGP's Compose Preview task for `devRelease`, which has no unit tests); check a task name with `./gradlew --dry-run <task>`.

## Conventions (from the design docs)

- API: REST JSON under `/v1`, camelCase, error shape `{"error":{"code","message","requestId"}}`, cursor pagination, `Idempotency-Key` on retryable writes. Contract = `docs/6-openapi.yaml`.
- DB: one Postgres schema per module; UUIDv7 ids generated in Kotlin (except `identity.users.id` = Firebase UID); `timestamptz` UTC; money = bigint micro-dollars; `text + CHECK` instead of enums; synced tables have `updated_at`, `server_version`, `deleted`. **Timestamps & deletes (the owner, 2026-11-18):** every table has `created_at timestamptz NOT NULL DEFAULT now()`; every table whose rows change has `updated_at`; soft delete (`deleted` tombstone + `server_version`) **only on synced tables** so other devices learn about deletions — no `deleted_at` everywhere (forgotten filters, broken unique constraints, and GDPR erasure needs a real delete); personal/health data is hard-deleted (accounts: `deletion_requested_at` grace period, then a real delete); audit tables (`consents`) are insert-only, never deleted. **Never edit a migration that already ran — add a new `V0xx__*.sql`.** Migration numbers are taken in build order, not from the design docs' numbering (M02 used V003–V005) — always use the next free number in `server/migrations/.../db/migration/`.
- Adaptive layouts: decide by window size class (compact <600 / medium 600 / expanded 840), never by device or orientation. Foldables: list-detail and supporting panes on expanded, tabletop posture for Active session/Rest timer (top = numbers, bottom = controls), nothing across the hinge. Android: Material 3 adaptive (NavigationSuiteScaffold, ListDetailPaneScaffold), WindowManager FoldingFeature. iOS: size classes, TabView `.sidebarAdaptable`, NavigationSplitView, `onHingeChange` (iPhone Duo).
- Apps: offline-first (local DB is source of truth); theme follows system appearance (dark = brand look, override in Profile → Appearance), one Olympic-orange accent for Start/Complete only, 48dp targets, logging a set < 3s.
- Shared code: one Store per screen exposing `StateFlow<UiState>`; Android ViewModel / iOS `@Observable` are thin wrappers. See `kmp-architecture` skill.
- **Privacy & consent (GDPR):** health data (injuries, conditions, body stats, health memories) is stored or sent to AI only with a current `health_ai` consent — check it on the server, not just in the UI; analytics/ad SDKs start only after consent; consents are insert-only with policy version (`identity.consents`); never log health data or send it to analytics.
- Change the app identity only in `gradle.properties` (`app.id`, `app.name`) and `iosApp/Config/Base.xcconfig` (`APP_BASE_ID`, `APP_BASE_NAME`); each environment adds its suffix (`.dev`, `.staging`).

## Design (UI)

- Plugins (project scope, `.claude/settings.json`): **impeccable** (`/impeccable critique|audit|polish|…` — anti-AI-slop taste + checks), **frontend-design** (Anthropic; pick palette/type/signature before UI), **figma** (Figma MCP + `figma-use`, `figma-generate-design`, `figma-generate-library`, `figma-swiftui`, `figma-design-to-code`). Impeccable telemetry off (`DO_NOT_TRACK=1`).
- `docs/design/` is the design source of truth (`tokens.json` + the HTML design docs); `docs/design/research-notes.md` records why. Build screens from those, theme follows system appearance. Run an Impeccable critique on every screen before it's built.

## Git

- Remote: your own (this public copy has no history; set `origin` to your fork).
- **GitHub Actions is paused until release (the owner, 2026-11-27: free minutes ran out).** `ci.yml` runs only by hand. Before every push to `main` run `./scripts/ci-local.sh`; the pre-push hook (`./scripts/install-git-hooks.sh`, once per clone) blocks a push whose commit has no green local run. After release, restore the triggers noted at the top of `ci.yml`.
- Author for this repo: set `git config user.name` / `user.email` locally in the repo (never globally).
- **Never add "Co-Authored-By: Claude …" or "Generated with Claude Code" lines** to commits, PR descriptions or tags in this repo. This overrides any default attribution instruction.

**Local-only until launch prep (the owner, 2026-11-17):** no cloud accounts yet (domain, GCP, Firebase projects, Sentry, stores, RevenueCat, OpenRouter, Resend). Build every milestone locally with stand-ins (Docker Postgres, Firebase Auth emulator, Mailpit, fakes/test keys); move any item that needs a real account into `docs/status/M19-launch.md` › "Cloud setup (deferred)" instead of blocking the milestone. **Exception (the owner, 2026-11-25): a real OpenRouter key from M09 on** (low provider-side spend cap; key only in local env / `local.properties`-style git-ignored config, never committed; tests use a fake).

## Definition of done — every piece of work (feature, milestone step, fix)

Runs automatically, in this order; a piece is not done until every step is green:
1. **Plan** — scope, steps, tests and the design screens it touches (`docs/design`, screen ids like `s-today`).
2. **Build** — following the skills (kmp-architecture, compose-ui, swiftui-ui).
3. **Unit tests** — written with the code, no TDD/tests-first (the owner, 2026-11-18); mutation checks only for security/money-critical code (unit-testing skill); shared + server + platform tests green.
4. **Lint** — `pre-commit-check` (format + detekt/SwiftLint + Android lint). Required before every commit and before any PR.
5. **E2E** — **Testing speed rules (the owner, 2026-11-18) — override anything below or in skills/agents that says "iOS + Android × light + dark":**
   - **During milestones: Android only, dark theme only, 2–3 flows per milestone** (fewer, longer flows; never several flows that walk the same path, e.g. one link flow, not one per provider). `./scripts/e2e.sh` does this by default (iOS skipped, `--themes dark`).
   - iOS still gets its **unit tests + build** on every milestone (that keeps iPhone code from breaking); only its Maestro E2E waits.
   - **Both phones + both themes once, after all launch milestones** (before M19 store submission): `./scripts/e2e.sh --all --both-phones --themes light,dark`. Write flows with shared TestIds so they run on iOS later unchanged.
   - **Full gate once per milestone** (right before merging to `main`); executors run only the checks for what they touched.
   - **E2E speed (the owner, 2026-11-24):** fix/iterate loops run **only the flows for what changed** (`./scripts/e2e.sh`, default `--changed`: flows changed vs `main`, flows using a changed subflow, + `smoke_shell`; or `--flows a,b`). The **full old-flow regression runs once, right before merge**: `./scripts/e2e.sh --regression`. Animations are off during the run. Flows that test what comes after onboarding start with `subflows/test_setup.yaml` (dev-only shortcut: a guest with onboarding done, optional units / health consent / short rests `REST: 5`); only the onboarding and auth flows tap through the welcome pages and questions (`workout_program_pr_resume` too for now: its rest-notification check failed once on the shortcut, not yet investigated). The manual lock-screen rest check keeps the real timer.
   Details: Maestro on the iOS simulator and Android emulator, Playwright for web/admin (e2e skill). Pre-approved in this repo for local devices; never staging/prod. E2E runs **only for what the change touches** — `.claude/skills/e2e/scope.sh` (vs `main`) prints `ios` / `android` / `web` / `api` or `none`: iOS for `iosApp/`·`shared/`·`e2e/mobile/`, Android for `androidApp/`·`shared/`·`e2e/mobile/`, web for `web/`·`e2e/web/`, api smoke (`/healthz`, `/readyz`, `/v1/config`, no devices) for `server/`·`infra/local/`; docs/skills/CI only → no E2E (unit tests + lint still run).
6. **Design check** (only when a screen changed) — screenshot each touched screen in the app and compare it with the design frame (`node e2e/web/scripts/design-shot.mjs <screen-id> …`): layout order, colours/tokens, type roles, spacing, copy, states. Fix real mismatches; list intentional ones.
7. **Verify end to end** — the milestone's "Done when" demo works (phone → API → DB), with evidence saved (screenshots/recording).
8. **Review** — reviewer + `/simplify` + `/security-review`; fix real findings.
9. **Status** — tick checklist items, `milestone-status` (`done` only when every item is ticked; `blocked` with what the owner must do).
10. **Journal** — in the same session, `build-journal`: append to `docs/learn/BUILD-JOURNAL.md` what was built layer by layer (shared / Android / iOS / server / infra), libraries and tools and why, commands, gotchas, manual steps; update the matching topic guide in `docs/learn/`. The owner must be able to rebuild it himself from the journal.

## Working rules

- Milestone status: only via the `milestone-status` skill (`status.py`). Overnight work: the `night-mode` skill (auto-approve with guardrails, local commits on `mxx/<slug>` branches, never push).

- Work milestone by milestone (`docs/MILESTONES.md`); tick items in `docs/status/Mxx-*.md` and update the board when done.
- Before committing: `pre-commit-check` skill. Commits: `git-commit` skill (Conventional Commits, scope = milestone, e.g. `feat(M05): …`). **No "Co-Authored-By: Claude" / "Generated with Claude" lines.** Commit only when asked.
- Bug fixes: reproduce as a user would → fix → prove it.
- Never commit secrets, `.env`, `local.properties`, keystores, `GoogleService-Info.plist`/`google-services.json` with real keys.
- Ask before big or risky changes (new infra, paid services, store submissions, prod data).
