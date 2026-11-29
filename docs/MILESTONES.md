# Yeahbuddy — Feature Milestones

Each milestone ships **one complete feature** end to end: database + API (backend), shared KMP code, Android, iOS, and web/admin where the feature needs it. No dates — we finish one, mark it done, move to the next. 

- **What to build** comes from the design docs: `docs/1-PRD.pdf` … `docs/6-openapi.yaml` (plain text in `docs/text/`), **plus `docs/PRD-addendum-ai-routing.md`** (on-device AI, AI routing, assistant integration — wins where it differs).
- **Progress** lives in `docs/status/` — one file per milestone with a checklist. The board is `docs/status/README.md`.
- **Launch?** = needed for the first public release (`Yes`) or can follow after it (`After`).
- Order follows dependencies: each milestone only needs the ones before it.
- **Build order (the owner, 2026-11-25): real functionality first, money last.** After M07: **M09 AI gateway → M10 chat → M11 memory → M15 / M17 / M18 → M08 paywall + credits (last before launch) → M19** (closed test is M19's first task). Until M08, AI access goes through a dev-only `AccessPolicy` stand-in ("everyone has access") that can never ship in a prod build; M08 swaps in the real subscription + credits check.

| # | Feature | Launch? | Depends on |
|---|---|---|---|
| M01 | Foundation — template, local dev, CI, staging, landing page | Yes | — |
| M02 | Accounts & sign-in | Yes | M01 |
| M03 | Exercise library + admin panel core | Yes | M02 |
| M04 | Onboarding & profile | Yes | M02 |
| M05 | Workout logging (offline) | Yes | M03 |
| M06 | Sync across devices | Yes | M05 |
| M07 | Today dashboard & history | Yes | M06 |
| M08 | Subscriptions, credits & paywall — **built last before M19** | Yes | M02, M11 |
| M09 | AI gateway (credits moved to M08) | Yes | M02 |
| M10 | AI companion chat | Yes | M09, M07 |
| M11 | Companion memory | Yes | M10 |
| M12 | Log by chat & voice | After | M11 |
| M13 | Gym photo → equipment | After | M11 |
| M14 | Notifications & proactive coach | After | M10 |
| M15 | Email (service + waitlist + campaigns) | Yes (service emails) | M02 |
| M16 | Import & PDF reports | After | M06 |
| M17 | Privacy & data rights | Yes | M06, M11 |
| M18 | Analytics, help & support | Yes | M04 |
| M19 | Production & store launch | Yes | all "Yes" |
| M20 | Assistant & shortcuts (iOS App Intents, Android AppFunctions) | After | M12 |

> **Play Store note:** a new *personal* Google Play account must run a closed test with 12+ testers for 14 days before it can publish. Start that closed test as soon as the free logger (M07) works, so it runs in the background while we build M08–M11.

---

## M01 — Foundation
**Ships:** the skeleton of every system, running locally and on staging.
- Template project (shared KMP, Android, iOS, Ktor server, web) builds and tests pass.
- Local dev with Docker: Postgres (pgvector), Firebase Auth emulator, Mailpit.
- GitHub repo + Actions CI; backend auto-deploys to a staging Cloud Run + Cloud SQL.
- Apps: 4-tab shell (Today, Workouts, Companion, Profile), light + dark theme from tokens following the system appearance, read `api_base_url`.
- Web: landing page, privacy, terms and delete-account pages on Firebase Hosting.

**Done when:** both apps show the server version from staging `GET /v1/config`, and the landing page is live.

## M02 — Accounts & sign-in
**Ships:** guest start, then save your progress with Google, Apple or email.
- Backend: Firebase ID-token + App Check (monitor mode) verification, `/v1/me` (POST/GET/PATCH/DELETE), devices, identity tables, idempotency keys, rate limits.
- Apps: 3 welcome screens, guest (anonymous) sign-in, "save your progress" sheet, link Google / Apple / email+password, age 16+ and Terms, sign out.

**Done when:** a guest links Google, keeps the same Firebase UID, and the user row exists in Postgres.

## M03 — Exercise library + admin panel core
**Ships:** browse 873 exercises (≈150 featured), managed from the admin panel.
- Backend: catalog schema, `tools/catalog-import` (free-exercise-db), images in Cloud Storage, `GET /v1/catalog?since=` with ETag/304.
- Shared: SQLDelight catalog, bundled snapshot, version-based updates.
- Apps: exercise list, search and filters (body part, equipment), detail with images and instructions.
- Admin (Ktor + HTMX): Google sign-in + 2FA, roles, audit log, exercises + programs editor.

**Done when:** editing an exercise in admin shows up in the app after refresh, and the library works offline.

## M04 — Onboarding & profile
**Ships:** the ~60-second onboarding and the Profile tab (incl. Appearance: System / Dark / Light).
- Goal, experience, days and session length, location, injuries (body map + text), optional body stats.
- **Health-data consent (GDPR special category) — before the injury and body-stats questions:** explicit, separate, unticked, plain-language (what, why, where stored, withdraw anytime) using the `s-consent` design; decline → those questions are skipped and nothing health-related is stored. Recorded as consent kind `health_ai` with policy version.
- `PATCH /v1/me/profile`, consents. Profile: account, units, settings.

**Done when:** a new guest finishes onboarding in about a minute and the profile is stored on the server.

## M05 — Workout logging (offline)
**Ships:** the core free logger.
- Shared: SQLDelight workouts, sets, PRs; rules for progression, PR detection and calories (unit-tested).
- Apps: Start-workout button, full-screen session with mini bar, log a set in under 3s, rest timer (90s / 60s) with lock-screen alert, start from a program, PR celebration, finish summary.

**Done when:** a full workout is logged in airplane mode, and next session suggests the right weight.

## M06 — Sync across devices
**Ships:** your data is safe and follows you.
- Backend: sync triggers + `server_version`, `POST /v1/sync/push`, `GET /v1/sync/pull`, idempotent change IDs, tombstones.
- Shared: outbox, last-write-wins, sync on open / after change / after workout; WorkManager and BGTaskScheduler.

**Done when:** a workout logged offline on phone A appears on phone B after signing in.

## M07 — Today dashboard & history
**Ships:** the Today tab.
- Today card, week stats, muscle-balance body map, estimated calories, history list and detail, repeat a workout.

**Done when:** the dashboard numbers match the logged workouts. → **Start the Play closed test here.**

## M08 — Subscriptions, credits & paywall (built last, right before M19)
**Ships:** the paywall, paid access and AI credits.
- Credits (moved from M09): a daily allowance (amount kept private), reserve → settle/release, local-midnight reset, `credit_ledger`; apps "N credits left today" + warning at 10; admin credit adjustments; `402 credits_exhausted`.
- Replace the dev-only `AccessPolicy` stand-in with the real check (subscription → credits); paywall preview at companion entry (moved from M10).
- Stores: subscription products and trials (plan structure and prices kept private).
- Backend: billing schema, `subscription_events` ledger, `GET /v1/access`, `POST /v1/billing/sync`, `POST /webhooks/revenuecat`, daily reconcile (worker service).
- Apps: RevenueCat SDK, paywall, restore purchases, subscription screen.
- Admin: plans, user subscription view, grants, cohorts.

**Done when:** a sandbox purchase unlocks access on both platforms, a cancellation arrives through the webhook, and an AI call charges the right credits (running out returns `402 credits_exhausted`).

## M09 — AI gateway
**Ships:** safe AI calls (credits come later with the paywall in M08).
- Real OpenRouter key from here on (the owner, 2026-11-25), low provider-side spend cap; key only in local env, never committed.
- Access: dev-only `AccessPolicy` stand-in = everyone allowed (absent from prod builds; a test proves it).
- AI gateway: OpenRouter client, `model_routes`, fallback model, kill switches, `ai_calls` log (no prompt text), global daily spend guard.
- Admin: AI models, kill switches, AI usage.

**Done when:** a real AI call goes through the gateway (route + fallback), is logged in `ai_calls` without prompt text, and the global daily spend guard and kill switch block calls.

## M10 — AI companion chat
**Ships:** the paid coach.
- **Agent framework: Koog** on the server (PRD addendum §6a) — day-1 spike first: Koog agent with 2 tools through our gateway, SSE streaming to the app, 3 eval cases; if it fails, our own small tool loop.
- Backend: companion schema, personas, streaming `POST /v1/companion/messages` (SSE), context builder with token budgets, tools (`search_exercises`, `get_history`, `propose_workout`), moderation, prompt-injection hardening, report-a-reply, eval set in CI.
- Apps: health-data consent re-check at companion entry (asked if not already given in onboarding; notice that health details are sent to the AI provider, zero-data-retention), create companion (paywall preview moved to M08) (name, emoji, persona, tone), streaming chat, workout plan card → start workout.
- Admin: persona/companion config, reported-replies queue.
- On-device AI groundwork (addendum §4/§6): shared `OnDeviceModel` + `AiRouter`, Android ML Kit GenAI + iOS Foundation Models implementations, availability; first use = optional one-line workout summary. Chat stays cloud.

**Done when:** a user (dev access stand-in until M08) asks for today's session, gets a plan card, and starts the workout from it.

## M11 — Companion memory
**Ships:** "the coach that remembers you".
- Backend: memory schema, `save/update/forget_memory` tools (Koog tools), injury **and equipment** checks in code, `/v1/memories` + undo, nightly consolidation job (add / update / deactivate / merge; never re-adds a memory the user deleted).
- Retrieval (PRD addendum §6b): always send INJURY, GOAL, EQUIPMENT, PREFERENCE + entity matches (normalized through the catalog), token budget; memory eval cases; pgvector / Graphiti only if the evals show misses.
- Apps: memory-saved chip with Undo, memory viewer (edit, delete, clear all).

**Done when:** you tell the coach about a knee injury, it's saved, and the next plan avoids unsafe exercises.

## M12 — Log by chat & voice
- `propose_log` tool + confirm card, cards confirm/dismiss endpoints, mic button (on-device speech), voice parser in shared rules, "Ask coach" on any exercise.
- Routing (addendum §3): set parser **on-device first** → rules parser → cloud `propose_log`; on-device intent check before cloud chat calls ("log 3×12 bench" handled locally); parser eval set on both platforms.

**Done when:** saying "bench 3 by 8 at 60" → confirm → it appears in history.

## M13 — Gym photo → equipment
- Signed photo upload (JPEG ≤ 3 MB), vision model, 1-day storage lifecycle, location data stripped, equipment confirmation saved as memory.

**Done when:** a gym photo becomes a confirmed equipment list, and plans only use that equipment.

## M14 — Notifications & proactive coach
- Push tokens, FCM via Cloud Tasks, notification settings, quiet hours 22–07, max 2/day, permission asked after first workout.
- Proactive: Monday check-in, planned-day nudge, comeback after 5 days, post-workout line.

**Done when:** a comeback message arrives on a real phone.

## M15 — Email
- Resend behind an interface, email outbox + Cloud Task, verification + password reset, preferences, unsubscribe, delivery webhook + suppressions, SPF/DKIM/DMARC on `notify.` and `news.`.
- Web: waitlist with Turnstile + double opt-in. Admin: templates, send to one user, campaigns, log.

**Done when:** a password-reset email lands in a Gmail inbox, and unsubscribe works. (Launch needs the service-email part; campaigns can follow.)

## M16 — Import & PDF reports
- Hevy / Strong / CSV import with signed upload and review of unmatched names. On-device PDF progress report with share.

**Done when:** a real Hevy export imports correctly.

## M17 — Privacy & data rights
- Consent toggles in Profile → Privacy (health data, analytics, ad tracking, marketing email); withdrawing health consent deletes stored injuries/conditions/body stats and health memories.
- JSON export, account deletion (in app + web page), `data_requests`, 30-day hard delete job, anonymising append-only rows, retention cleanup, consent toggles.

**Done when:** after deleting an account and running the job, no personal data remains; the export file downloads.

## M18 — Analytics, help & support
- Privacy choices prompt before any analytics/ad SDK starts (analytics, ad tracking; iOS App Tracking Transparency); PostHog events and funnels (only after consent), Meta app events, Sentry everywhere, help articles (admin + `GET /v1/help`), in-app FAQ, support email.

**Done when:** the onboarding → trial funnel shows in PostHog.

## M19 — Production & store launch
- Production GCP + Firebase projects, migrate job, App Check enforced, alerts and budgets, backups + restore drill, k6 load test, runbooks.
- Store listings, screenshots, Data safety / privacy labels, closed test + TestFlight, phased rollout.

**Done when:** the app is public on the stores and the pre-launch checklist (DevOps doc) passes.

## M20 — Assistant & shortcuts
**Ships:** use YeahBuddy from Siri / Shortcuts / Spotlight (iOS) and Gemini (Android, when Google opens third-party AppFunctions). Details: `PRD-addendum-ai-routing.md` §5.
- iOS App Intents + App Shortcuts + Spotlight; Android `androidx.appfunctions`. Platform glue calls shared stores.
- Order: read-only ("workouts this week", "last time on squat") → "start my pull workout" → "log 3 sets of bench at 60 kg" (M12 parser + confirm).
- Apply to Google's Connected Apps preview early; don't promise Gemini access to users until it's open. Siri AI is not in the EU yet — Shortcuts/Spotlight are the dependable path.

**Done when:** "How many workouts this week?" answers from Shortcuts on iOS, and the same AppFunction is callable via `adb shell cmd app_function` on Android.
