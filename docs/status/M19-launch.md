# M19 — Production & store launch

**Status:** ⚪ Not started · **Launch?** Yes · **Started:** — · **Done:** —

**Done when:** The app is public on the stores and the pre-launch checklist (DevOps doc) passes.

See `../MILESTONES.md` for scope. Design detail: `../text/*.txt`.

## Checklist

### DevOps
- [ ] Production GCP + Firebase projects, migrate job, manual-approval deploys
- [ ] App Check enforced, alerts, budgets
- [ ] Backups + restore drill, k6 load test, runbooks
- [ ] Turn GitHub Actions back on: restore the `pull_request` / `push` triggers at the top of `.github/workflows/ci.yml` (paused 2026-11-27 when the free minutes ran out; `scripts/ci-local.sh` + the pre-push hook stood in)

### Release
- [ ] **Pre-launch E2E on both phones × both themes** (iOS Maestro was skipped during milestones — the owner 2026-11-18): `./scripts/e2e.sh --all --both-phones --themes light,dark`; fix what breaks
- [ ] (M06) Include the manual **Android → iOS sync recording** in that run: log offline on Android phone A, sign in on an iOS phone B, check "Last time 60 × 12" and the 62.5 kg suggestion (D5)
- [ ] Upgrade Xcode → 26.2+ and Firebase iOS SDK 12.19.3 → 13.x together
- [ ] Store listings, screenshots, Data safety / privacy labels
- [ ] **Do this FIRST in M19** (from M07, the owner 2026-11-25: finish features fast, then start release): Play internal → closed test with 12+ testers (personal account needs 14 days before production — start it before the other M19 setup so the clock runs in parallel), TestFlight internal
- [ ] Closed test done (14 days), TestFlight external, phased rollout
- [ ] 5-second test with 5+ beta testers on Today and paywall: do they find Start workout first?
- [ ] Lawyer review: privacy policy, Terms, health-data consent wording (GDPR special category + US state consumer health data laws), DPIA, records of processing, processor DPAs

### Cloud setup (deferred from M01 — the owner, 2026-11-17: local-only until launch prep)
- [ ] Firebase Remote Config `api_base_url` (local fallback + resolver done in M01)
- [ ] Sentry DSNs for Android, iOS and server (SDK already wired in M01, silent without a DSN)
- [ ] Firebase Hosting + domain + Cloudflare DNS
- [ ] Staging GCP: Cloud Run, Cloud SQL, Secret Manager, Artifact Registry
- [ ] Auto-deploy backend to staging on merge (migrate job first)
- [ ] (M02) Real Firebase projects (staging + prod): `google-services.json` / `GoogleService-Info.plist` per flavor/scheme; replace the dev-only in-code options and `UnavailableAuthGateway` in staging/prod
- [ ] (M02) Google OAuth client IDs (Android SHA-1, iOS reversed-client-ID URL scheme, web client ID) + Credential Manager (Android) / GoogleSignIn-iOS adapters in place of the fake "Emulator account" dialog
- [ ] (M02) Apple Developer team: "Sign in with Apple" capability + entitlement, Services ID + key in Firebase, `ASAuthorization` adapter (iOS) and `OAuthProvider("apple.com")` web flow (Android)
- [ ] (M02) Firebase Auth settings: one account per email, password policy ≥ 8, email-enumeration protection decision, authorized domains
- [ ] (M02) App Check registration (App Attest, Play Integrity, debug tokens for CI/dev), then `APP_CHECK_MODE=enforce` (server default is monitor)
- [ ] (M02) Server env per environment: `APP_ENV=staging|prod` and the real `FIREBASE_PROJECT_ID`, `FIREBASE_AUTH_EMULATOR_HOST` NOT set (the start-up guard refuses the emulator outside local/dev)
- [ ] (M02) Firebase Admin SDK credentials on Cloud Run via the service account (ADC), no key files
- [ ] (M03) GCS media bucket + `media.<domain>` CDN; `GcsMediaStore` + signed-URL uploads in place of `LocalDiskMediaStore`; `MEDIA_BASE_URL` per environment; API `/media/*` stays local/dev only
- [ ] (M03) Admin service on Cloud Run (`admin.<domain>`) with its own service account (DB as `app_admin`, no AI keys); real Google OAuth web client + authorised domain for admin sign-in; decide a separate Firebase project for admin
- [ ] (M03) Secrets in Secret Manager: `ADMIN_TOTP_KEY` (never the local default), `ADMIN_BOOTSTRAP_EMAIL`
- [ ] (M03) Behind Cloud Run's proxy: install forwarded-headers handling so the admin sign-in rate limit and audit `clientIp` use the real client IP (today they key on `remoteAddress`)
- [ ] (M03) Prod catalog: run `tools/catalog-import` (import → publish-initial) against prod, then `export-snapshot` **from prod** before store builds so the bundled snapshot's version matches the server
- [ ] (M02) Distributed rate-limit store (e.g. Redis/Memorystore) if more than one API instance runs — today's 60/min limit is per instance, in memory
- [ ] (M02) Real Terms / Privacy URLs in `/v1/config` links (`APP_LINK_TERMS`, `APP_LINK_PRIVACY`; `.invalid` until the domain exists)
- [ ] (M05) iOS **Time Sensitive** notifications for the rest-timer alert: Apple Developer capability + `com.apple.developer.usernotifications.time-sensitive` entitlement, `interruptionLevel = .timeSensitive` on the rest alert, so Focus modes don't hide it
- [ ] (M05) Google Play **foreground-service declaration** check: `RestTimerService` is `shortService` (no Play Console declaration needed, ~3 min limit, the AlarmManager backup alerts after that); if it ever becomes a typed FGS (e.g. `specialUse`), declare it in Play Console with a video
- [ ] (M05) **Bundle the owner's programs**: once he has written and published them in the admin panel, run `tools/catalog-import export-snapshot` (from the server the store build ships against) so `shared/catalog/catalog-snapshot.json` carries them and a fresh offline install shows them; delete the git-ignored E2E seed `e2e/mobile/scripts/seed-test-program.sh` and point `workout_program_pr_resume.yaml` at a bundled program
- [ ] (M09) **AI provider decision before launch:** stay on OpenRouter (one key, ~5.5% fee, `zdr:true`) or add a direct provider via `AiProvider` + a prefix `RoutingProvider` — required if EU data residency is promised (Vertex AI EU region) or AI spend passes ~$500–1,000/month. Plus: OpenRouter key per environment in Secret Manager (API only, never admin), OpenRouter account privacy settings (no prompt logging, no training), prod spend limits, log-based alert on `ai_spend_guard_engaged`
- [ ] (M06) Schedule `sync.purge()` (Cloud Scheduler → worker, role `app_worker`) and make it take the per-user advisory lock first: its cascade / SET NULL side-effects get `server_version`s outside the lock (M06 reviewer finding 5)

## Learn (try `/explain <topic>`)
- Staging vs production
- Monitoring & alerting
- Store release process

## Log
