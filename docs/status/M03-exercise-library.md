# M03 — Exercise library + admin panel core

**Status:** 🟢 Done · **Launch?** Yes · **Started:** 2026-11-18 · **Done:** 2026-11-24

**Done when:** Editing an exercise in admin shows up in the app after refresh; the library works offline.

See `../MILESTONES.md` for scope. Design detail: `../text/*.txt`.

## Checklist

### Backend / DB
- [x] Next free migration (V006+) catalog: exercises, exercise_media, programs, program_items, catalog_versions (V006 catalog, V007 admin)
- [x] `tools/catalog-import` for free-exercise-db + images (local `MediaStore` now; Cloud Storage → M19)
- [x] `GET /v1/catalog?since=` with ETag / 304

### Shared (KMP)
- [x] SQLDelight catalog tables, bundled snapshot, version-based update

### Android
- [x] Exercise list, search, filters (body part, equipment), featured
- [x] Exercise detail (images, instructions, muscles)

### iOS
- [x] Same screens in SwiftUI

### Web / Admin
- [x] `admin` service (Ktor + HTMX), Google sign-in (emulator) + server-side TOTP 2FA, roles
- [x] Audit log via `AdminAction`
- [x] Exercises editor (publish bumps catalog version), programs editor

### Tests
- [x] Import tool test, catalog ETag test, admin auth test

## Learn (try `/explain <topic>`)
- Postgres schemas & indexes (trigram search)
- ETag caching
- HTMX server-rendered web apps
- Cloud Storage

## Log
- 2026-11-18 — 🟡 In progress: orchestrate: planning
- 2026-11-18 Planned (`docs/plans/M03-exercise-library.md`); decisions recorded in HANDOVER.
- 2026-11-18 Steps 1–9 built in three parallel lanes (server, mobile, admin); merged.
- 2026-11-22 Review: 5 findings fixed (bad alternatives blocked Publish, /session rate limit, pending-hidden in programs, empty-delta wipe, TOTP setup race).
- 2026-11-24 E2E (Android, dark): API start-up crash fixed (+ real `module()` boot test); keyboard auto-open, muscle-name rewrite, hidden active filter fixed. "Done when" demo passes; offline browse passes; admin security 9/9.
- Known/deferred: admin editor layout differs from `s-ex-ed` (buttons, muscle chips) — polish later; foldable list-detail not E2E-checked (speed rules); `catalog_browse_offline.yaml` still uses `hideKeyboard` after typing.
- 2026-11-24 — 🟢 Done
