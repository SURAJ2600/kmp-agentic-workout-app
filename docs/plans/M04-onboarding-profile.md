# M04 — Onboarding & profile: plan

Branch `m04/onboarding-profile`, worktree `.claude/worktrees/m04`. Planner run 2026-11-24 (read-only). Built in parallel with M05.

**Done when:** a new guest finishes onboarding in about a minute and the profile is stored on the server.

## 1. Goal
A new user taps "Get started", answers 6 short questions in about 60 seconds, and gets a separate health-data consent screen before any injury or body question. The answers reach `identity.user_profiles` (and injuries reach `memory.memories`) even if the user started offline. A Profile tab then lets them change account, units, appearance, body stats, training setup and their health consent.

## 2. What exists today (facts checked in the code)
| Area | Fact | Where |
|---|---|---|
| Guests and the API | **Firebase-anonymous guests already call the API.** "Get started" signs in anonymously, then calls `POST /v1/me`; `authenticatedUser` accepts anonymous tokens. Only a *local* guest (`Ready(uid = null)`, offline before Firebase answered) can't. So the "Done when" can be met. "Guests never call the API" is only true for `GET /v1/catalog` and local guests. | `shared/.../session/SessionStore.kt:191-197`, `:40`; `server/core/.../auth/AuthPlugin.kt:63`; `shared/.../catalog/CatalogRepository.kt:38` |
| Profile row | `POST /v1/me` already creates an empty `user_profiles` row (`ensureProfile`); `GET /v1/me` returns it. No PATCH route yet. | `server/modules/identity/.../IdentityRepository.kt:142-156`, `IdentityRoutes.kt:30-63` |
| `user_profiles` | Has goal, experience, days, minutes, location, height, weight, birth_year, sex, `onboarding_completed_at`, `updated_at`. **No `created_at`, no training days, no CHECKs on height, weight or birth year.** | `server/migrations/.../V003__identity_accounts.sql:25-38` |
| Injuries | No table. The design says onboarding injuries become `memory.memories` rows with `source='onboarding'`; the `memory` schema doesn't exist yet (M11). | `docs/text/3-Database-Design.txt:48-53, 878-909`; `docs/6-openapi.yaml:1316-1329` (`injuries` is writeOnly) |
| Consents API | `GET/PUT /v1/me/consents` **already exist** (M02). Insert-only; `UPDATE/DELETE` revoked for services. | `IdentityRoutes.kt:55-63`; `V003:88` |
| Health guard | `HealthAiConsent` exists, but **`isGranted` ignores the policy version** (only checks latest `granted`), so re-consent after a version change is never needed. `access.consentRequired` uses the same check. The guard runs outside the write transaction (check/write race). | `server/modules/identity/.../HealthAiConsent.kt:18`; `IdentityService.kt:155` |
| Withdrawal | `PUT` with `health_ai=false` records a row but **deletes nothing**. OpenAPI says withdrawing "deletes health memories". | `IdentityService.kt:130-139`; `6-openapi.yaml:195` |
| Shared DTOs | `ProfileDto` (with `injuries`), `InjuryDto`, `ConsentKinds.HEALTH_AI` exist. `PolicyVersions` has no health version. | `shared/.../model/account/ProfileDto.kt`, `ConsentDto.kt:23-34`; `account/AccountRepository.kt:25-32` |
| Consent queue | `SessionStore.recordConsents` **does nothing for a local guest** (`uid == null`): an offline onboarding consent would be lost. | `SessionStore.kt:135-140` |
| Local storage | `AppSettings`: "never personal data here" (plain prefs, backed up). `SecureStore` is encrypted, excluded from Android backup, `user.`-keys cleared on sign-out. | `settings/AppSettings.kt:10-15`; `security/SecureStore.kt`; `androidApp/src/main/res/xml/backup_rules.xml` |
| Theme | Android `YeahBuddyTheme(darkTheme = isSystemInDarkTheme())`, `MainActivity` calls `enableEdgeToEdge()` once. iOS `.preferredColorScheme(nil)`. | `ui/theme/YeahBuddyTheme.kt:39`; `MainActivity.kt:14`; `iosApp/iosApp/App/YeahBuddyApp.swift:56` |
| Profile UI | Only the M02 Account section on both platforms. No navigation library on Android (RootViewModel hosts screen ViewModelStores). | `ui/profile/ProfileScreen.kt`, `ui/root/RootRoute.kt:175-186`, `iosApp/.../Profile/ProfileView.swift` |
| Contract tests | Response bodies decoded **strictly** into generated OpenAPI models; known additive fields stripped first (M03 pattern). | `server/api/src/test/.../IdentityApiIT.kt:3-4`, `CatalogApiIT.kt:260-263` |
| Design screens | `s-goal`, `s-experience`, `s-schedule`, `s-location`, `s-consent`, `s-injuries` (front/back map, 120×240 viewBox, chips, free text, disclaimer), `s-body-stats`, `s-profile`, `s-account` (units, Appearance), `s-privacy`, `s-ad-profile`. | `docs/design/design-system.html` |
| E2E | `subflows/start_guest.yaml` taps Get started and expects Today — **breaks once onboarding sits in between**; M05's flows use it too. | `e2e/mobile/flows/subflows/` |

**Contradiction:** the `s-consent` note says "at companion entry" (PRD `1-PRD.txt:266-268` agrees); MILESTONES M04 + HANDOVER say **before the onboarding injury/body questions**. Handover wins; the same screen is reused at companion entry (M10).

## 3. Approach

### 3a. Server home for onboarding injuries
| Option | How | Cost | Risk |
|---|---|---|---|
| **A. `memory.memories` now (chosen)** | V008 creates `memory` schema + `memories` as designed, minus `embedding` and the `source_message_id` FK (M10/M11 add them) | Small | M11 extends, not recreates |
| B. `identity.user_injuries` | New table, moved in M11 | Small now | Moves health data twice; two sources of truth |
| C. Phone only until M11 | — | None | Fails "stored on server" |

### 3b. Phone storage
| Option | How | Phone migration? |
|---|---|---|
| **A. Encrypted `SecureStore` JSON blob for profile cache + pending upload; `AppSettings` for non-personal prefs (chosen)** | `ProfileRepository` keeps `StateFlow<ProfileSnapshot>`, saved to `SecureKeys.user("profile")` / `user("profile_pending")`. Appearance, height unit, onboarding flag in `AppSettings`. | **No** |
| B. SQLDelight table (`2.sqm`) | One row in the phone DB, backed up | Yes; clashes with M05 |
| C. DataStore | New dependency | No |

**M04 needs no SQLDelight migration → M05 takes `2.sqm`.**

### 3c. Onboarding gate
A new `SessionState.Onboarding` would touch every `when` over `SessionState` (security-sensitive). Instead a shared `OnboardingGate` exposes `needsOnboarding: StateFlow<Boolean>`; root shows onboarding instead of `AppShell` while `Ready` and gate true. `SessionStore` gets two tiny additive edits: a flag in `getStarted()` and an optional list of after-sync hooks.

## 4. Scope
**In:** Server — V008, `PATCH /v1/me/profile`, version-aware transactional `health_ai` enforcement, withdrawal wipes health data, version-aware `access.consentRequired`. Shared — DTOs, `ProfileRules`, `BodyMap`, `ProfileRepository` (cache + offline queue), `OnboardingStore`, `HealthConsentStore`, `ProfileStore`, `AppearanceStore`, `OnboardingGate`. Android + iOS — 6 onboarding screens + `s-consent`; Profile tab: Account (units, appearance, body stats, sign-in, sign out), Training, minimal Privacy & data (health-consent switch); re-consent prompt. E2E — 2 Android-dark flows, DB check script, fixed `start_guest` subflow.

**Out:** see §15.

## 5. Data model and migrations
**Server `V008__onboarding_profile.sql`** (M04 range V008/V010…; never V009/V011):
```sql
ALTER TABLE identity.user_profiles
    ADD COLUMN created_at timestamptz NOT NULL DEFAULT now(),
    ADD COLUMN training_days smallint[]   -- ISO weekdays 1=Mon..7=Sun, optional
        CHECK (training_days <@ ARRAY[1,2,3,4,5,6,7]::smallint[] AND cardinality(training_days) <= 7),
    ADD CONSTRAINT user_profiles_height_check CHECK (height_cm BETWEEN 50 AND 260),
    ADD CONSTRAINT user_profiles_weight_check CHECK (weight_kg BETWEEN 20 AND 400),
    ADD CONSTRAINT user_profiles_birth_year_check CHECK (birth_year >= 1900);
UPDATE identity.user_profiles p SET created_at = u.created_at FROM identity.users u WHERE u.id = p.user_id;

CREATE SCHEMA memory;
CREATE TABLE memory.memories ( ... as 3-Database-Design.txt:878-906, WITHOUT embedding and WITHOUT the
    source_message_id FK (plain uuid; FK added in M10/M11) );
CREATE INDEX ix_memories_user_active ON memory.memories (user_id, category) WHERE status = 'active';
CREATE INDEX ix_memories_entities ON memory.memories USING gin (entities);
GRANT USAGE ON SCHEMA memory TO app_api, app_worker, app_privacy;
GRANT SELECT, INSERT, UPDATE, DELETE ON memory.memories TO app_api;
GRANT SELECT, DELETE ON memory.memories TO app_privacy;
-- app_admin: no access (health data). Default privileges like V002:34-36.
```
- `memory_events` not created now — M11 owns it and must solve "append-only vs GDPR erasure".
- **Phone:** no SQLDelight migration.

**Injury → memory mapping:** `category='injury'`, `source='onboarding'`, `entities = [bodyArea] + side?`, `text` = note or a label like "Left knee", `severity` null. A PATCH carrying `injuries` **replaces** all active onboarding injury rows in the same transaction (`[]` clears, absent leaves alone) → retries never duplicate.

## 6. API contract
### `PATCH /v1/me/profile` (inside `authenticatedUser`, uid from the token only)
- Body `UpdateProfileRequest`: all optional; absent/null = unchanged. Fields: `goal`, `experience`, `daysPerWeek`, `sessionMinutes`, `locationType`, `trainingDays: List<Int>?` (**contract delta**), `heightCm`, `weightKg`, `birthYear`, `sex`, `injuries: List<InjuryDto>?`, `onboardingCompletedAt: Instant?`.
- Validation (shared `ProfileRules`): enums as V003; days 1–7; minutes 10–240; `trainingDays` distinct 1–7 and `size == daysPerWeek` if both sent; height 50–260; weight 20–400; birthYear 1900..(year − 16); sex female/male/other/undisclosed; injuries ≤ 10, `bodyArea` enum, `side` left/right/both, no duplicate (area, side), note ≤ 300 chars, trimmed, control chars removed.
- **Health fields** = height, weight, birthYear, sex, injuries. If any present, one transaction: lock profile row (`FOR UPDATE`) → latest `health_ai` row → require `granted && policyVersion == HealthAiPolicy.VERSION`, else **403 `consent_required` and nothing written** → update + replace injuries.
- `onboardingCompletedAt`: any non-null marks done with **server time**, first time only.
- Responses: 200 `ProfileDto` (+`trainingDays`, no injuries); 400 `validation_failed`; 401; **403 `consent_required` (contract delta)**; 404 no account; blocked/deleting as `IdentityService.requireActive`.

### `PUT /v1/me/consents` (extended)
- `health_ai` `granted=false` → same transaction (row lock) nulls `height_cm, weight_kg, birth_year, sex` and deletes the user's `memory.memories` with `category='injury'` (M11 widens to all health categories).
- Old-version grants are **recorded**, not rejected (a 400 would jam the phone's consent queue); they just aren't current.

### `GET/POST /v1/me`
`access.consentRequired = !current(health_ai)`; profile includes `trainingDays`.

### Shared constant
`model/account/ConsentDto.kt`: `object HealthAiPolicy { const val VERSION = "health-ai-2026-11" }`; `PolicyVersions.HEALTH_AI = HealthAiPolicy.VERSION`.

**Contract deltas** (HANDOVER open items; `6-openapi.yaml` stays unedited): `Profile.trainingDays`, 403 on PATCH profile, `age_confirmed` from guests (if Q1 yes).

## 7. Shared / Android / iOS work
**Shared** (`app.yeahbuddy.profile`, `onboarding`, `settings`):
- `ProfileRules`: ranges/enums; kg↔lb (0.45359237); cm↔ft/in; age↔birthYear (local calendar year); length chips 30/45/60/75+ → 30/45/60/75; L+R → `both`; ≤10 injuries. Pure; used by apps **and** server.
- `BodyMap`: front/back regions keyed to the API enum (neck, shoulder L/R, elbow L/R, wrist L/R, upper_back, lower_back, hip L/R, knee L/R, ankle L/R) in the 120×240 viewBox; `hit(view, x, y)` with ≥ 48 dp targets; front view mirrored (user's left = screen right).
- `ProfileRepository`: cached `ProfileSnapshot` + pending upload `{owner uid?, healthConsent?, units?, profile patch}` in SecureStore. `flush(uid)`: adopt owner if null and install guest → drop if `owner != uid` → send consent via `AccountRepository` → `PATCH /v1/me` (units) → `PATCH /v1/me/profile`. 403 → drop health fields, resend rest. 400 → drop + `CrashReporter` with field names only. Injuries not kept after upload. Implements `SessionSyncHook`; refreshes cache from `MeResponse.profile`; clears health cache when consent not current.
- `HealthConsentState`: `NotAsked | Granted | Declined | NeedsReconsent`.
- `OnboardingStore`: `Goal → Experience → Schedule → Location → (Consent unless Granted) → Injuries → BodyStats → Done`; decline skips Injuries/BodyStats; answers in memory; Finish queues all at once; busy guard.
- `HealthConsentStore` (+ optional "I'm 16 or older" tick, Q1), `ProfileStore`, `AppearanceStore` (`System | Dark | Light`, install-level, kept on sign-out), `OnboardingGate`. Koin + iOS accessors.

**Android:** `ui/onboarding/*` (scaffold, option cards, stepper, day toggles, segmented length, body map Canvas with one `Role.Checkbox` semantics node per region, chips, body stats), `ui/consent/HealthConsentScreen.kt`, `ui/profile/*` (`ListDetailPaneScaffold`), theme/appearance in `MainActivity`/`YeahBuddyTheme` (re-apply `enableEdgeToEdge(SystemBarStyle.auto…)`), `RootRoute` gate.

**iOS:** same screens in `Onboarding/`, `Profile/`; appearance via `UIWindowScene.windows.overrideUserInterfaceStyle` (not `preferredColorScheme(nil)`, which doesn't revert until relaunch); `RootView` gate; `NavigationSplitView` for Profile on regular width.

## 8. Steps
Order: **1 ∥ 2** → **3a → 3b** (lane S) **∥ 4** (lane M) → **5 ∥ 6** → **7**.

1. **Migration V008 (lane S).** Files: `server/migrations/.../V008__onboarding_profile.sql`; `server/core/src/test/.../db/MigrationsIT.kt`. Tests: `created_at` filled + backfilled; CHECKs reject height 49, weight 401, birth_year 1899, `training_days {8}`; `app_api` CRUD on memories, `app_admin` can't read `memory`, `app_privacy` can delete; user delete cascades.
2. **Shared contract + rules (lane M).** Files: `model/account/{ProfileDto,ConsentDto}.kt`, new `UpdateProfileRequest.kt`; `account/AccountRepository.kt`; new `profile/ProfileRules.kt`, `profile/BodyMap.kt`; tests `ProfileRulesTest`, `BodyMapTest`, `AccountContractTest`. Tests: every range edge; unit round trips without drift (180 cm → 5′11″ shows 180 when untouched); age across New Year; 75+; L+R → both; 11th injury refused; mirrored hit test; every region ≥ 48 dp at smallest size.
3a. **Server PATCH + enforcement (lane S, security, mutation-checked).** Files: `server/modules/identity/.../{UserProfiles,IdentityRepository,IdentityService,IdentityRoutes,IdentityValidation,HealthAiConsent}.kt`, new `Memories.kt`; tests `IdentityValidationTest`, `ProfileApiIT.kt`, `IdentityApiIT.kt` (strip `trainingDays`). Change: version compare; `repository.updateProfile` lock → check → update → replace injuries in one transaction; server-time `onboardingCompletedAt`; logs carry uid + `health=true|false` only. Tests: 401; anonymous guest PATCH non-health → 200; health without consent → 403 and nothing changed; old-version grant → 403; current grant → 200 + memories `source=onboarding`; replace/clear; withdrawal → 403; validation edges → 400; `onboardingCompletedAt` from 2001 → server now, set once; other users untouched; strict decode; withdraw ∥ PATCH never leaves health data. Mutations: remove version compare; remove consent check; check outside transaction; `injuries` not counted as health; drop `FOR UPDATE`.
3b. **Withdrawal wipes + `consentRequired` (lane S, mutation-checked).** Files: `IdentityRepository.kt`, `IdentityService.kt:155`; tests. Tests: `PUT health_ai=false` → body stats null, injury memories gone, consent row kept, goal/days kept; `consentRequired` true for none/declined/old, false for current; old-version grant → 200 recorded. Mutations: skip memories delete; skip profile wipe; ignore version. Done when `:server:api:test :server:modules:identity:test` green + boot check.
4. **Shared stores + repository (lane M, after 2, ∥ 3).** Files: `network/ApiClient.kt` (`updateProfile`); new `profile/{ProfileRepository,ProfileStore,HealthConsentStore,HealthConsentState}.kt`, `onboarding/{OnboardingStore,OnboardingGate}.kt`, `settings/{AppSettings,AppearanceStore}.kt`; `session/SessionStore.kt` (additive `afterSync: List<SessionSyncHook> = emptyList()` at end of `sync()` Ok branch; `getStarted()` sets `onboardingPending`); `di/SharedModule.kt`, `iosMain/.../di/IosKoin.kt`; `testing/TestIds.kt`; tests for each store, `ApiClientProfileTest`, `SessionStoreTest`, `KoinModulesCheckTest`. Tests: decline → no health fields, only `health_ai=false`; offline local guest → owner null → consent sent **before** PATCH (MockEngine order); account switch drops old item; 403/400 handling; sign-out clears cache, appearance survives; gate cases (new guest true; returning with completed false; null + server answered true; unknown offline false); withdraw clears local health cache; `NeedsReconsent`; double Finish sends once; health values never in `AppSettings`.
5. **Android UI (after 4, ∥ 6).** Files: `ui/onboarding/{OnboardingRoute,OnboardingViewModel,QuestionScaffold,GoalStep,ExperienceStep,ScheduleStep,LocationStep,InjuriesStep,BodyMapCanvas,BodyStatsStep}.kt`, `ui/consent/HealthConsentScreen.kt`, `ui/profile/{ProfileScreen,ProfilePane,AccountDetail,TrainingDetail,PrivacyDetail,ProfileViewModel}.kt`, `ui/root/RootRoute.kt`, `ui/theme/YeahBuddyTheme.kt`, `MainActivity.kt`, `ui/shell/AppShell.kt` (additive only), `strings.xml`. Forms max 560; 48 dp targets; 56 dp stepper; accessible body-map toggles; disclaimer; consent with two equal buttons, nothing pre-ticked; withdraw dialog says what's deleted. Robolectric tests + design check (`s-goal`, `s-experience`, `s-schedule`, `s-location`, `s-consent`, `s-injuries`, `s-body-stats`, `s-profile`, `s-account`, `s-privacy`). Done when `:androidApp:lintDevDebug :androidApp:testDevDebugUnitTest :androidApp:assembleDevDebug` green.
6. **iOS UI (after 4, ∥ 5).** Files: `iosApp/iosApp/Onboarding/*.swift`, `Consent/HealthConsentView.swift`, `Profile/{ProfileView,AccountDetailView,TrainingDetailView,PrivacyDetailView,ProfileModel}.swift`, `Root/{RootView,RootModel}.swift`, `App/{YeahBuddyApp,AppearanceController}.swift`, `Localizable.xcstrings`, `iosAppTests/*`. Closures, not method references (Swift 6.2.1 crash). Done when iOS tests + build green (no iOS E2E).
7. **E2E, scripts, docs.** Files: `e2e/mobile/flows/{onboarding_guest_full,onboarding_decline_profile}.yaml`, `subflows/{start_guest,finish_onboarding}.yaml` (start_guest skips onboarding + consent "Not now" — keeps M05/existing flows working), new `e2e/mobile/scripts/assert-profile.sh <uid> <expect>`, status, HANDOVER (2.sqm to M05, contract deltas, M05 reads units/weight from `ProfileRepository`), M19 checklist, journal.

## 9. E2E flows (Android, dark)
1. **`onboarding_guest_full`** ("Done when" demo): fresh install → Get started → Build muscle → 1–3 years → 4 days M/W/F/S, 60 → Full gym → consent "I agree" (+16+ tick) → left knee + "sore on deep squats" → 78 kg, 180 cm, age 29 → Finish → Today. `assert-profile.sh <uid> full`. Log duration (target ≤ 60–75 s). Then Profile → Privacy & data → AI use off → confirm → `assert-profile.sh <uid> wiped`.
2. **`onboarding_decline_profile`**: answer Q1–Q4 → "Not now" → Today with no injuries/body screens; `assert-profile.sh <uid> declined`. Profile → Appearance Light (screenshot) → System → Units lb → Body stats → consent screen appears → back.
Re-run `auth_welcome`, `auth_guest_link_google`, `smoke_shell` through the new `start_guest`.

## 10. Edge cases
Decline consent · local guest finishes offline (owner null, consent-first flush) · consent-then-PATCH order · guest switches to an existing account before flush (old item dropped) · returning user on new device (no onboarding if completed; unknown offline → none) · M02-era empty profiles (onboard once) · policy version bump (403 on health writes, `s-consent` again, dismissible) · withdraw on device A while B has cache (B clears on next sync) · withdraw offline · withdraw ∥ PATCH race (row lock) · old app vs new server (recorded, not current → 403 → drop health, no loop) · 400 rule drift (drop, report without values) · body-map left/right mirroring · L+R merge · 11th region / long note · day toggles vs count · units drift · age near New Year · wrong phone clock · double tap · process death (restart at Q1; rotation keeps answers) · iOS Dark→System revert · Android status-bar icons after manual theme · TalkBack/VoiceOver on body map · big screens · both themes from tokens · existing/M05 E2E flows via `start_guest`.

## 11. Security / privacy
| Issue | Severity | Fix / proof |
|---|---|---|
| Health data written without a **current** consent (version ignored, `HealthAiConsent.kt:18`) | High (GDPR Art. 9) | Version compare inside the write transaction; mutation-checked |
| Check-then-write race | High | `FOR UPDATE` in both paths; concurrency test |
| Withdrawal deletes nothing | High | Wipe in the same transaction; mutation-checked |
| IDOR | — | uid only from token; test other user untouched |
| Input → SQL / future AI prompts | Medium | Exposed params, enum allow-lists, note ≤ 300, control chars stripped; M10 must treat memory text as untrusted |
| Health values in logs/crash reports | High | uid + `health=true/false` only; field names only to `CrashReporter`; log test |
| Health values on the phone | Medium | SecureStore only (no backup, cleared on sign-out); injuries not kept after upload; AppSettings key test |
| Trusting client clock/flags | Low | server time; consent decided server-side |
| Anonymous abuse | Low | 60/min rate limit; small rows; App Check enforce at M19 |
| Admin access to health memories | Medium | no `app_admin` grant; MigrationsIT |
| Under-16 guest giving health consent | Legal | Q1 |
| Consent copy claims (EU, no training) | Legal | Q3 + M19 checklist |

## 12. Gaps
- `memory_events` + GDPR erasure → M11.
- Calories without body stats → M05/M07 default body weight labelled "estimated".
- M05 must read units/weight from `ProfileRepository`.
- "GET/PUT /v1/me/consents" already exist — M04 extends them.
- Clearing one body stat not possible in M04 (withdraw clears all) → M17.
- Re-editing injuries after onboarding → M11 Memory screen.
- Design deltas: Q1 back arrow hidden; gym-photo banner on `s-location` dropped (M13); Profile "Training days" row opens a Training editor; later-milestone rows hidden; body map uses the API's 10 areas.

## 13. Risks
- Merge conflicts with M05: keep `AppShell.kt/.swift`, `SharedModule.kt`, `strings.xml`, `Localizable.xcstrings`, `TestIds.kt`, `SessionStore.kt` edits small, additive, grouped under `// M04`.
- `start_guest` subflow change affects M05 flows → re-run M05 E2E after rebasing.
- `SessionStore` sensitive: only the hook list + one line in `getStarted()`.
- Strict contract tests: strip `trainingDays`; test 403 against generated `Error`.
- Rules: never edit V003/V005; `created_at` everywhere; consents insert-only; personal data hard-deleted; tokens only; orange only for Start/Complete (onboarding Continue is neutral unless the design shows accent); 48 dp; no Compose Multiplatform; author `<your-email>`, no Claude lines.

## 14. Defaults chosen
1. Phone storage: SecureStore blob + AppSettings; **no SQLDelight migration → M05 takes `2.sqm`.**
2. Injuries → `memory.memories` (created in V008).
3. Top-right "Skip" skips that question; every path sends `onboardingCompletedAt`.
4. Health-gated fields = height, weight, birth year, sex, injuries.
5. "75+" stored as 75, shown "75+".
6. Height unit = local display pref (ft-in default when weight is lb); server stores cm/kg.
7. Sex buttons Female/Male per design; unanswered = null.
8. Appearance install-level, default System.
9. Policy bump shows `s-consent` once per app open until answered; doesn't block the logger.
10. Onboarding restarts at Q1 after process death.
11. Policy version `health-ai-2026-11`.
12. "Rex" copy stays as designed.

## 15. Out of scope
Companion-entry consent (M10) · Memory screen, `memory_events` (M11) · export, delete account, analytics toggle (M17/M18) · Subscription/Notifications/Email/Reports/Import/Help rows · foldable two-pane onboarding · gym-photo banner (M13) · single-field body-stat delete · Remote Config · iOS E2E · editing `6-openapi.yaml`.

## 16. Verification
- Server `./gradlew :server:api:test :server:modules:identity:test` + boot check; shared `:shared:allTests`; Android `:androidApp:lintDevDebug :androidApp:testDevDebugUnitTest :androidApp:assembleDevDebug`; iOS tests + build; `./scripts/lint.sh`; `koverVerify`; full gate once before merge.
- Mutation checks: 5 in 3a + 3 in 3b; record "broke X → test Y failed".
- E2E: 2 Android-dark flows + existing auth/smoke; save recording + `assert-profile.sh` output.
- Design check, review, `/simplify`, `/security-review`.

## 17. Lesson
```
Get started → onboarding screens → OnboardingStore (answers in memory)
   → "Finish": ProfileRepository saves a pending upload (encrypted on the phone)
   → once the guest has a Firebase id: PUT /v1/me/consents → PATCH /v1/me/profile
   → Ktor route → IdentityService (checks consent) → Postgres (user_profiles + memory.memories)
```
- **Android analogy:** `OnboardingStore` = a ViewModel wizard over a sealed `Step`; `ProfileRepository` = a Repository with a tiny "run when connected" queue (like WorkManager); `SecureStore` = EncryptedSharedPreferences.
- **Why consent first:** the server is the bouncer — even a buggy/hacked app can't store a weight unless the latest health answer is "yes" to *today's* policy text.
- **Terms:** *policy version* (label of the exact consent text), *row lock `FOR UPDATE`* ("I'm editing this row, others wait"), *mutation check* (break the rule on purpose, a test must go red), *write-only field* (sent, never returned).
- **Takeaways:** enforce privacy on the server in the same transaction as the write; offline-first = save locally, send later in the right order; health data encrypted on the phone and never in logs.

## Questions for the owner (answers recorded below once given)
1. Age check for guests before health consent (GDPR Art. 8) — recommended: unticked "I'm 16 or older" on `s-consent`, recorded as `age_confirmed`.
2. "Not now" on an updated health policy — recommended: delete stored body stats + onboarding injuries (same as withdrawal) and say so.
3. Consent copy claims (EU hosting, AI provider no retention/training) — recommended: keep copy, add M19 checklist item.
4. Age and sex as health data — recommended: gate all body stats; decliners get "estimated" calories from a default weight.

## The owner's answers (2026-11-24)
1. **Age check: add the 16+ tick** (as recommended) — unticked "I'm 16 or older" on `s-consent` for anyone without a current `age_confirmed`; "I agree" disabled until ticked; recorded as `age_confirmed` (contract delta for guests).
2. **"Not now" on an updated health policy: KEEP the data, unused** (not the recommendation). Changes to the plan:
   - Declining a *re-consent* (old grant, new version) is handled like this: "Not now" on re-consent records nothing new and wipes nothing; the old-version grant simply isn't current.
   - While consent isn't current: server rejects health writes (403), `GET /v1/me` does **not** return health fields (height, weight, birthYear, sex), and nothing may read them for AI (note for M09/M10: always check `isCurrent(health_ai)` before using health data).
   - An explicit **withdrawal** (Privacy switch off → `health_ai=false`) still wipes everything as in 3b.
   - Phone: clear the cached health values while consent isn't current; they come back from the server after the user agrees again.
   - Tests: re-consent "Not now" leaves the DB rows untouched; `GET /v1/me` hides them; agreeing again makes them visible again.
3. **Consent copy claims: keep the copy + add the M19 checklist item** (EU GCP region; AI provider with no retention/training).
4. **Age and sex are health data: gate all body stats** (as recommended); decliners get calories from a default weight labelled "estimated" (M05 uses 70 kg).
