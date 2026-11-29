# M04 — Onboarding & profile

**Status:** 🟢 Done · **Launch?** Yes · **Started:** 2026-11-24 · **Done:** 2026-11-24

**Done when:** A new guest finishes onboarding in about a minute and the profile is stored on the server.

See `../MILESTONES.md` for scope. Design detail: `../text/*.txt`.

## Checklist

### Backend / DB
- [x] `PATCH /v1/me/profile`, `GET/PUT /v1/me/consents`
- [x] New migration: add `created_at timestamptz NOT NULL DEFAULT now()` to `identity.user_profiles` (only table without it; rule in CLAUDE.md › Conventions)
- [x] Consent records: `health_ai` (and later kinds) stored insert-only with policy version; health profile fields rejected by the API without a current `health_ai` consent

### Android
- [x] Onboarding: goal, experience, days/length, location, injuries (body map + text), body stats
- [x] Profile tab: account, units, settings
- [x] Appearance setting: System (default) / Dark / Light, saved locally
- [x] Health-data consent screen (GDPR, explicit, unticked) before injuries/body stats; decline skips them and stores nothing health-related

### iOS
- [x] Same screens in SwiftUI
- [x] Appearance setting: System (default) / Dark / Light
- [x] Health-data consent screen before injuries/body stats (same rules as Android)

### Tests
- [x] Profile validation tests
- [x] E2E (Android, dark): `onboarding_guest_full` (Done-when demo, recorded) + `onboarding_decline_profile`, DB checked by `e2e/mobile/scripts/assert-profile.sh`; existing auth/smoke/catalog flows go through onboarding via `subflows/finish_onboarding.yaml`

## Learn (try `/explain <topic>`)
- Shared view-state stores (StateFlow → Compose & SwiftUI)
- Consent records

## Log
- 2026-11-24 — 🟡 In progress: parallel with M05
- 2026-11-24 — Android UI (step 5): onboarding, s-consent, Profile list-detail, appearance; unit tests + design check (E2E in step 7)
- 2026-11-24 — iOS (step 6): onboarding, s-consent, Profile, appearance; Swift tests + build (E2E waits for the pre-launch run)
- 2026-11-24 — E2E (step 7): onboarding_guest_full passes, Get started → Today in 56 s (Maestro speed), DB full → wiped after Privacy withdraw; onboarding_decline_profile passes (DB declined); evidence in ~/Desktop/QA-findings/M04/. Injuries screen fixed on both apps: opaque top bar (body map no longer shows between the progress bars) and the caption over the figure names the side shown — intentional difference from s-injuries, whose "Back of body" over "Turn around" read as a label for the front view. Review pending.
- 2026-11-24 — 🟢 Done
