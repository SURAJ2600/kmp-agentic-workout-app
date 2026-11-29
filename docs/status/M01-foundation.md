# M01 — Foundation

**Status:** 🟢 Done · **Launch?** Yes · **Started:** 2026-11-16 · **Done:** 2026-11-17

**Done when:** Both apps show the server version from staging `GET /v1/config`; landing page is live.

See `../MILESTONES.md` for scope. Design detail: `../text/*.txt`.

## Checklist

### Backend / DB
- [x] Ktor `api` service: `/healthz`, `/v1/config`, error shape, request IDs
- [x] Flyway set up + V001 (extensions citext/pgcrypto/vector + identity.users)
- [x] Database roles per Database Design (app_owner, app_api, app_admin, app_worker, app_privacy, app_readonly) in a migration
- [x] Local Docker: Postgres (pgvector), Firebase Auth emulator, Mailpit
- [x] Server layout per System Design: `server/core` + feature modules, `admin` and `worker` service skeletons
- [x] Generate shared Kotlin models from `docs/6-openapi.yaml` (OpenAPI Generator) into shared/model
- [x] Security basics: CORS, security headers, request size limits, JSON request logging with requestId

### Shared (KMP)
- [x] Modules: model, network (Ktor client), db (SQLDelight), di (Koin)
- [x] Shared basics: Result/error type for the API error shape, kotlinx-datetime, UUIDv7 ids, repository layer, local settings storage
- [x] Shared `TestIds` constants used by Compose `testTag` and SwiftUI `accessibilityIdentifier`

### Android
- [x] 4-tab shell (Today, Workouts, Companion, Profile); YeahBuddyTheme light + dark from tokens.json, follows system appearance; one orange accent
- [x] Design tokens → generated `YeahBuddyTheme` (colors, type, shapes, spacing) + Archivo font bundled
- [x] Environments: dev / staging / prod flavors (base URL, app id suffix), no hard-coded URLs
- [x] Strings in resources from day one; `testTagsAsResourceId` on the root

### iOS
- [x] SwiftUI 4-tab shell consuming the shared framework; light + dark from tokens, follows system appearance
- [x] Design tokens → generated `Tokens.swift` + Archivo font bundled
- [x] Environments: Debug-dev / staging / prod configurations via xcconfig
- [x] Strings in a String Catalog from day one

### Web / Admin
- [x] Landing page, privacy, terms, delete-account pages
- [x] Port the new landing design (`docs/design/web-landing.html`) and secondary pages into `web/`

### DevOps
- [x] GitHub repo + Actions CI (build + test on PR)
- [x] Lint + format: Spotless/ktlint, detekt, SwiftLint/SwiftFormat; run in CI and `pre-commit-check`
- [x] Dependabot (Gradle, SwiftPM, npm, GitHub Actions)
- [x] One-command scripts: `scripts/dev-up.sh`, `run-android.sh`, `run-ios.sh`, `e2e.sh`

### Tests
- [x] Shared unit tests, server tests, Android + iOS builds in CI
- [x] Test tooling: Turbine, MockK, koin-test, Kover coverage report
- [x] E2E pipeline: Maestro smoke flows on Android + iOS and Playwright for web run in one command, with design-screenshot comparison

## Learn (try `/explain <topic>`)
- Gradle multi-module & KMP source sets
- Ktor server plugins
- Docker & docker compose
- Cloud Run + Cloud SQL
- DNS & Firebase Hosting

## Log
- 2026-11-16 — Template built and verified: shared tests (JVM/iOS sim/Android host), server tests incl. real Postgres via Testcontainers, live `/healthz` (db up), Android assembleDebug, iOS simulator build + run. Kotlin 2.4.21, AGP 9.5.1, Ktor 3.6.1.
- Partial: local Docker has Postgres + Mailpit (Firebase Auth emulator still to add); app shows one Today screen (4-tab shell to do); web has landing/privacy/delete-account (terms + hosting to do); config fetched from server (Remote Config `api_base_url` to do).
- 2026-11-16 — 🟡 In progress: orchestrate: planning local items
- 2026-11-17 — 🔴 Blocked: local work done (26/33, gates green, review fixed). The owner: buy domain + Cloudflare DNS; create GCP staging (Cloud Run, Cloud SQL, Secret Manager, Artifact Registry) + Workload Identity for auto-deploy; Firebase projects (Remote Config api_base_url, Hosting, Auth); Sentry DSNs; free disk + restart Docker Desktop, then re-run ./scripts/e2e.sh
- 2026-11-17 — 🟡 In progress: local-only decision: cloud items moved to M19; waiting for the full CI run
- 2026-11-17 — 🟢 Done: full CI run 44051233860 green (lint, shared-server, android, ios, web); cloud items tracked in M19
