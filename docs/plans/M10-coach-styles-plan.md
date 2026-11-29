# Plan: M10 follow-up, Coach styles (replace the tone slider)

**Profile read:** `.claude/orchestrate.local.md`. There is no tracker; the "ticket" is `docs/plans/M10-followup-coach-styles.md`, which holds the owner's decisions from 2026-11-26. Migration **V015** is reserved for this change; M17 uses V016 and up.
**Branch state:** `m10/coach-styles` was made from `m11/memory`, and **M11 is not on `main` yet** (`main` = `68a45d1`). Rebase onto `main` after M11 merges, as the decision doc says. Both branches touch `CoachPrompt.kt`.

## 1. Goal
When users create or edit their coach, they pick one of five coach styles (each with a description and a sample line) instead of using a Gentle–Tough slider. They can change the style, name and face later from Profile → Coach.

## 2. What exists today
| Piece | Where | What it does now |
|---|---|---|
| Presets table | `server/migrations/.../V012__companion.sql:10-23` | `sample_lines` must hold **exactly 3** lines (`:17`). `version` goes up on every prompt edit (`:19`). |
| Seed rows | `V012__companion.sql:26-43` | Four presets with fixed ids `…0001` coach, `…0002` hype_friend, `…0003` calm_mentor, `…0004` drill_sergeant. |
| Companion row | `V012__companion.sql:50` | `tone smallint NOT NULL CHECK 0..100` |
| Prompt version per message | `V012__companion.sql:68` (`chat_messages.persona_version`) | Written at `turn/TurnRunner.kt:103` and `turn/ChatRepository.kt:68`, from `context/DbContextSource.kt:53` |
| Server tables | `modules/companion/.../CompanionTables.kt:20` (sampleLines), `:33` (tone) | Exposed mappings |
| Server repository | `CompanionRepository.kt:22-27` (personas ordered by **id**), `:45` (writes tone), `:49,64` (returns tone) | |
| Validation | `CompanionValidation.kt:21-24` | Range-checks tone; `ValidCompanion.tone` at `:38` |
| Routes | `CompanionRoutes.kt:25-39` | GET personas (account only); GET/PUT `/v1/companion` (consent required) |
| `/v1/me` | `identity/IdentityService.kt:44,206` (`companionOf`) | Returns the same `CompanionDto` |
| Prompt | `context/CoachPrompt.kt:14` (`VERSION = 2`), `:39-43` (`TONES`), `:51` (tone sentence), `:58` (`CoachIdentity.tone`) | |
| Admin | `admin/CompanionService.kt:120-148` (`savePersona` bumps version only if the prompt changed, `:127`), `CompanionForms.kt:33` (3 sample fields), `CompanionPages.kt:162-163` | |
| Shared DTOs | `model/companion/CompanionDtos.kt:17-18` (`sampleLines`), `:33-48` (`TONE_MIN/MAX`, `toneBucket`); `model/account/MeResponse.kt:17-23` (`CompanionDto.tone`, **required, no default**) | |
| Setup store | `companion/CompanionSetupStore.kt:28,43` (`DEFAULT_TONE`), `:76` (`onTone`), `:85` (sends tone), `:99`, `:123` (preview uses `toneBucket`), `:131` (`DEFAULT_PERSONA = "coach"`) | |
| Copy | `companion/CompanionText.kt:27-30` (`PERSONA_LABEL`, `TONE_*`), `:23,42` (Edit companion) | |
| Profile | `profile/ProfileStore.kt:43-55,94` (`memoryRow`, `coachName` from cached companion, `di/SharedModule.kt:403`) | |
| Test ids | `testing/TestIds.kt:236` (`COMPANION_TONE`), `:294` (`SEEDED_PERSONA_KEYS`) | |
| Android setup | `ui/companion/CompanionSetupScreen.kt:120-121` (persona picker + tone slider), `:175-230`, previews `:249-253` | Edit mode opens from the chat menu (`CompanionTab.kt:64-77`, `ChatChrome.kt:88`) |
| Android Profile | `ui/profile/ProfileScreen.kt:86,111` (`ProfileDestination`, no COACH), `ProfilePane.kt:93-107` | |
| iOS | `Companion/CompanionSetupView.swift:2,124-155`, `CompanionModels.swift:126,166`, `CompanionPreviewData.swift:11-22`, `CompanionTab.swift:129-137` (edit sheet); `Profile/ProfileView.swift:11-12,121-126` | |
| Tests that use tone or old keys | `CompanionRoutesIT.kt:26,95-96`, `CompanionApiIT.kt:69,120`, `CompanionRepositoryIT.kt:28`, `ContextBuilderTest.kt:97-98`, `CompanionDb.kt:103-112`, `CompanionAdminTest.kt:50`, `CompanionDtosTest.kt:19`, `CompanionSetupStoreTest.kt:62`, `AccountContractTest.kt:99,141`, `FakeCompanionServer.kt:143-144`, `CompanionScreensTest.kt:313-340`, iOS `CompanionModelsTests.swift:80-84`, `FakeCompanionSources.swift:97` | |
| Evals | `evals/EvalRunner.kt:168-169` sends `"tone":50` | The `resources/evals/*.json` cases set no tone or persona |
| E2E | `e2e/mobile/flows/companion_plan_start.yaml:65-69` and `subflows/companion_bolt.yaml:35` tap `companion_persona_coach` | They never touch the slider. `e2e/web/tests/admin-companion.spec.ts:44` inserts a 3-line `sample_lines`. |

**Compatibility trap I found:** the server uses Ktor's `json()` with default settings (`core/http/Plugins.kt:36`), so `encodeDefaults = false`. If we give `CompanionDto.tone` a default value, the server **leaves the field out** of its replies. M10 app builds require `tone`, so they would fail to read `/v1/me` and `/v1/companion`. `PersonaPresetDto.sampleLines` has the same problem. Both fields must keep being sent.

## 3. Approach
| | A. Expand now, clean up later (**recommended**) | B. Change everything in V015 |
|---|---|---|
| How | V015 adds `sample_line` and `position`, renames and reseeds the presets, adds motivator, and gives `tone` a `DEFAULT 50`. The server stops reading `tone` and `sample_lines` but still **sends** them to old apps. A later migration drops both columns. | V015 drops `tone` and `sample_lines` at once |
| Risk | Low. An old server still running during a deploy keeps working. | An old server instance crashes between the migration and the new code. More test helpers to rewrite now. |
| User sees | Same | Same |

Engineering defaults (my calls):
- **Keep the ids and rename the keys:** `…0002` hype_friend → `friend`, `…0003` calm_mentor → `teacher`. Existing companions keep their row and get the new style automatically. Add `motivator` with fixed id `…0005`.
- **List order:** a new `position` column (1 friend, 2 motivator, 3 coach, 4 drill_sergeant, 5 teacher). Personas are listed by `position`, not by id.
- **Sample line:** one per style (`sample_line text`, 1–160 characters). The API adds `sampleLine` and still sends `sampleLines = List(3) { sampleLine }` for old apps.
- **Old apps' `tone`:** accepted on PUT and ignored; no range check, never stored. Replies always include `tone: 50`, using `@EncodeDefault(ALWAYS)` and a contract test.
- **Prompts:** the style prompt now sets how hard the coach pushes, and the tone sentence is removed. V015 replaces a seed prompt **only if it still equals the V012 seed text**, so an admin's edited prompt survives the rename, and bumps `version` when it does. Drill sergeant's prompt stays the same, so no bump. `CoachPrompt.VERSION` goes from 2 to 3.

Draft prompts (internal text, not user copy):
- **friend:** "(persona prompt kept private)"
- **motivator:** "(persona prompt kept private)"
- **coach:** "(persona prompt kept private)"
- **teacher:** "(persona prompt kept private)"

## 4. Edge cases (★ = not in the owner's prompt)
- **M10 app on the new server:** it still reads `tone` and a 3-item `sampleLines` and shows the new names; its PUT with `tone` is accepted. Covered by S1 tests `given_oldAppBodyWithTone_when_put_then_200AndToneIgnored` and `given_companion_when_encoded_then_toneAndThreeSampleLinesPresent`.
- **★ New app on an old server** (before deploy): `sampleLine` is empty, so fall back to `sampleLines.getOrNull(1)`. Covered by an S2 store test.
- **Existing companions:** hype_friend and calm_mentor users become Friend and Teacher. Their old tone is ignored; we do not switch their style based on it. Covered by the S1 migration IT, which checks the ids and keys after V015.
- **★ Admin-edited prompt:** kept, and the name, description and sample line still update. Covered by an S1 migration IT that edits a prompt before running V015.
- **persona_version:** a reseeded prompt gets version+1, so new replies record the new version and old messages keep theirs. ★ Gap: the version alone does not say *which* style answered (see §6).
- **Style changed mid-chat:** old messages are untouched; the next reply uses the new style, because the identity is read at turn start (`DbContextSource.kt:42-53`). See Q5.
- **★ Profile → Coach with no coach yet, or as a guest:** the row is hidden. **Consent withdrawn:** tapping opens s-consent first, the way Memory does. Covered by S2 `ProfileStore` tests and S3/S4.
- **★ Saving from Profile:** the Profile row value and the chat header must both refresh (review checklist #5). **Double tap Save:** already ignored (`CompanionSetupStore.kt:78-82`). **Closing the screen mid-save:** reopening shows the saved values (checklist #8).
- **★ Inactive style** (admin turned it off) for an existing user: the setup screen falls back to the default (`CompanionSetupStore.kt:102-103`), and the chat keeps working. Covered by an existing test; keep it.
- **★ Small screens and screen readers:** five cards fit in a scroll; each card reads "Name, description, selected"; tap targets are at least 48 dp / 44 pt.

## 5. Security
None expected. I checked each of these:
- PUT stays scoped to the token's own user and still needs consent (`CompanionRoutes.kt:33-38`).
- The persona must still be active (`CompanionRepository.kt:35-38`).
- `tone` is ignored, so there is no new input.
- Persona prompts are written only by admins (super admin, audited) and are still cleaned by `PromptText.clean` (`CoachPrompt.kt:50`).
- The name and face rules are unchanged.

Review checklist items that apply: **#5** (a save shows up on every read path), **#6** (every new field — `sampleLine`, `position` — has a reader), **#8** (reopen mid-save), **#9** (shared lane: build and launch iOS once). Items #1–4 and #7 are not touched.

## 6. Gaps and improvements
- **Messages record only `persona_version`, not which preset.** Once styles can be switched, the admin's view of a reported reply cannot tell which style wrote it. Follow-up: add `chat_messages.persona_preset_id` (this changes `companion.reported_reply`'s return type, so it needs a drop and re-create). Out of scope here; noted.
- **A cleanup migration is needed later** to drop `companions.tone` and `persona_presets.sample_lines` once no M10 builds remain.
- **`docs/6-openapi.yaml` will be out of date** (we must not edit design docs). Record the new `sampleLine` field and the deprecated `tone` in the status file instead.
- The Profile header comment (`ProfileScreen.kt:1-3`) lists "Companion" as a row for later. Update it.

## 7. Decisions the owner must make first

**ANSWERED (the owner, 2026-11-27): all recommended (a).**
1. **Final copy for the five styles.** Recommended: the decision-doc table as written, with the name "Real coach". Alternative: plain "Coach".
2. **Default style for a new user.** Recommended: **Real coach** (`coach`, today's default). Alternative: Friend (first in the list).
3. **Label of the setup section.** Recommended: **"Coach style"**. Alternative: keep "Persona".
4. **Profile → Coach row.** Recommended: shown only once a coach exists, with the value "🦖 Rex · Friend". Tapping opens the same edit screen (name, face, style). Alternative: also show it before setup, opening setup.
5. **Changing style mid-conversation.** Recommended: old messages stay as they are, and new replies use the new style with no notice in the chat. Alternative: a small divider such as "Coach style changed to Drill sergeant".

## 8. Plan
**Executor rules (paste into every brief):**
1. Read `config/detekt/detekt.yml` limits first. Run `./gradlew spotlessApply` and `./scripts/lint.sh` **before** the first build.
2. For each step, run only the affected tests. The full gate runs once before merge, plus CI's own command.
3. **NO mutation checks.** This is not money, security or data-loss code.
4. All user-visible text and show/hide rules live in shared code (`CompanionText`, `ProfileStore`). Apps never build copy.
5. The API shapes are given below; do not invent others.
6. Write the E2E flows while building the screens.
7. Before E2E, check `adb shell uptime` and the Mac's load; cold-boot the emulator if it has been up for hours.
8. Use Sonnet for /simplify and docs.
9. Never use `cmd | tail && git commit`. Use `set -o pipefail` or check `$?`.
10. After merging lanes that edit one class, re-run detekt.
11. Do the /simplify pass yourself; do not spawn reviewer agents.

Also apply review checklist items #5, #6, #8 and #9 (§5).

**API shapes:**
- `PersonaPresetDto(id, key, name, description, sampleLine: String = "", sampleLines: List<String> = emptyList() /* deprecated, M10 apps */)`
- `CompanionDto(name, emoji, personaPresetId, @EncodeDefault(ALWAYS) tone: Int = CompanionRules.LEGACY_TONE /* 50, ignored */)`

Step order: **S1 and S2 can run in parallel** (the shapes are fixed above). **S3 and S4 run in parallel after S2.** S5 runs last.

**S1 — Server: V015, API, prompt, admin, evals**
- **Files:**
  - `server/migrations/.../V015__coach_styles.sql` (new)
  - `modules/companion/.../{CompanionTables, CompanionRepository, CompanionValidation}.kt`
  - `context/{CoachPrompt, DbContextSource}.kt`
  - `admin/{CompanionService, CompanionForms, CompanionPages}.kt`
  - Tests: `CompanionDb.kt`, `CompanionRoutesIT`, `CompanionRepositoryIT`, `ContextBuilderTest`, `CompanionApiIT`, `CompanionAdminTest`, `EvalRunner.kt:168`
  - `e2e/web/tests/admin-companion.spec.ts:44`
- **Tests first:**
  - `CompanionRepositoryIT`: personas come back as `[friend, motivator, coach, drill_sergeant, teacher]` with `sampleLine` set and 3 identical `sampleLines`; an existing companion on `…0002` now reads as `friend`; a preset whose prompt was admin-edited before V015 keeps its prompt and version.
  - `CompanionRoutesIT`: a PUT with `tone: 999` gives 200 and tone is ignored; a PUT without `tone` gives 200; the response JSON contains `"tone":50`.
  - `ContextBuilderTest`: the system prompt contains no "Tone:" line and does contain the persona prompt (replaces `:97-98`).
  - `CompanionAdminTest`: one sample field; a prompt edit still bumps the version.
- **Change:**
  - V015: add `sample_line` (CHECK 1–160) and `position smallint UNIQUE`; drop the 3-line CHECK on `sample_lines` and its NOT NULL (look up the constraint name in `pg_constraint` first, probably `persona_presets_sample_lines_check`); update the four rows **by id**; replace the prompt and bump `version` only where the prompt equals the V012 text; insert motivator; set `sample_line` and `position` to NOT NULL; `companions.tone SET DEFAULT 50`; add `COMMENT ON` both old columns saying they are kept for M10 builds and dropped later.
  - Repository: stop writing tone; list by `position`.
  - Validation: drop the tone check.
  - Prompt: remove `TONES`, `CoachIdentity.tone` and the tone sentence; `VERSION = 3`.
  - Admin form: one "Sample line" field.
- **Done when:** the companion module tests, `:server:api:test` and `:server:admin:test` are green, and the admin Playwright spec passes locally.

**S2 — Shared: DTOs, rules, copy, stores, test ids**
- **Files:** `CompanionDtos.kt`, `MeResponse.kt`, `CompanionText.kt`, `CompanionSetupStore.kt`, `ProfileStore.kt`, `SharedModule.kt:403`, `TestIds.kt:236,294`, `FakeCompanionServer.kt`, plus tests (`CompanionDtosTest`, `CompanionSetupStoreTest`, `AccountContractTest`, a ProfileStore test).
- **Tests first:**
  - The preview uses the selected style's `sampleLine`, falling back to `sampleLines[1]`.
  - The save body has no reliance on tone.
  - `CompanionDto` decodes JSON without `tone`, and encodes with `"tone":50`.
  - `coachRow` is hidden with no coach or as a guest, and shows "🦖 Rex · Friend" otherwise.
  - The default style follows Q2.
- **Change:** remove `toneBucket`, `TONE_*`, `GENTLE/BALANCED/TOUGH`, `DEFAULT_TONE`, `onTone` and `COMPANION_TONE`. Add `LEGACY_TONE`, `CompanionText.STYLE_LABEL` (Q3), `PROFILE_COACH_ROW = "Coach"`, `coachRowValue(...)`, `ProfileCoachRow`, `TestIds.PROFILE_COACH_ROW`, and the new seeded keys.
- **Done when:** `./gradlew :shared:allTests` is green, and iOS builds and launches once (checklist #9).

**S3 — Android (parallel with S4)**
- **Files:** `CompanionSetupScreen.kt` (remove `ToneSlider` and the section; style cards show name, description and selection; update previews), `ProfileScreen.kt` (Coach row and `ProfileDestination.COACH`), `ProfilePane.kt` (open `CompanionSetupRoute` in edit mode, with a consent check first; on save, refresh the profile row), `CompanionScreensTest.kt`. New `e2e/mobile/flows/companion_coach_style.yaml`; check that `companion_plan_start.yaml` and `subflows/companion_bolt.yaml` still pass.
- **Tests first:** in `CompanionScreensTest`, there is no tone node, five style cards show, picking `teacher` changes the preview, and the Profile Coach row opens the edit screen.
- **E2E flow:** Profile → Coach → pick Drill sergeant → Save → the row reads "· Drill sergeant" → the chat header is updated. **Android dark only.**
- **Done when:** `./gradlew :androidApp:assembleDebug` and the unit tests pass, and the E2E recording passes.

**S4 — iOS (parallel with S3)**
- **Files:** `CompanionSetupView.swift` (remove the slider at `:140-155`), `CompanionModels.swift:126,166`, `CompanionPreviewData.swift`, `ProfileView.swift` (`case coach`, the row, the edit sheet with a consent check first), `ProfileRows.swift`, `ProfileModel.swift`, `iosAppTests/{CompanionModelsTests, FakeCompanionSources}.swift`.
- **Tests first:** the `CompanionModelsTests` call list no longer has `tone:`; the Profile model shows and hides the Coach row.
- **Done when:** `xcodegen generate` and the `xcodebuild` from CLAUDE.md succeed, and the app launches once.

**S5 — Wrap-up:** run the eval suite locally (`EvalRunner`, now without tone); update the Profile header comment and the M10 status file; run the full gate once, then CI's command.

## 9. Verification
- **Gates:** `./gradlew :shared:allTests`; `:server:api:test` and `:server:admin:test` with Docker running; the companion module tests; `:androidApp:assembleDebug`; the iOS xcodegen + xcodebuild; then CI's command from `.github/workflows/ci.yml` (`koverVerify`, `tools:*:test`, Firebase emulator).
- **Mutation checks:** none.
- **E2E:** yes, this is user-visible. Run the Android dark flows (`companion_plan_start`, the new `companion_coach_style`) and the admin Playwright spec.

## 10. Risks
- **Merge conflicts with M17** (running in parallel) in `ProfileScreen`, `ProfileStore`, `CompanionText` and the Profile views. Merge with care and re-run detekt (rule 10).
- **Rebase after M11 lands**, because of `CoachPrompt.kt`.
- **Never edit V012.**
- **Don't edit `docs/6-openapi.yaml`.**
- The constraint name in V015 must be checked, not guessed.
- If `@EncodeDefault` is lost later, every M10 build breaks. The S1 contract test guards against this.

## 11. Out of scope
- Dropping the `tone` and `sample_lines` columns (later cleanup migration).
- `chat_messages.persona_preset_id` (follow-up).
- Reset or delete chat (M17).
- Style-specific evals.
- iOS and light-mode E2E (M19).
- Paywall rules for styles.

## 12. How it works — learn this
**Simple:** a coach style is a row in a server table: a name, a description, one sample line and a hidden instruction for the AI ("You are a patient teacher…"). The app asks the server for the list, shows it as cards, and saves the user's choice. When the user chats, the server looks up the chosen style and puts its instruction into the AI prompt.

```
Setup / Profile → Coach screen → CompanionSetupStore → PUT /v1/companion → companions.persona_preset_id
Chat message → TurnRunner → DbContextSource (join preset) → CoachPrompt (rules + style prompt) → AI
```

Android analogy: the preset table is like a server-driven `RecyclerView` list. The store is your ViewModel, and `CompanionRepository` is a Retrofit-backed Repository. The prompt is built like a `String.format` template on the server.

**Technical:**
- A **migration** is a numbered SQL file that Flyway (the server's migration runner) applies once and never again. That's why we add V015 instead of editing V012, a bit like a Room `Migration(12, 15)`.
- **Expand/contract** means you first add the new things, then remove the old ones in a later release, so old apps and old servers keep working in between.
- `@EncodeDefault(ALWAYS)` forces kotlinx.serialization to write a field even when it equals its default. Without it, the server would silently leave out `tone`, and the old app's parser (which requires the field) would fail.
- `persona_version` is a counter on each preset; every reply stores it, so you can tell later which prompt wrote a reply.

**Takeaways:**
1. Renaming a row's key while keeping its id moves every user over for free.
2. Removing a field from an API means "stop reading it", not "stop sending it", until the old apps are gone.
3. Shared copy and rules in KMP keep Android and iOS identical.

## 13. Efficiency
Most of the reading went into tracing the `tone` field through the server, shared code, both apps and the JSON settings. That trace is how the `encodeDefaults` trap turned up. A future brief could cut it by naming `MeResponse.kt` and `Plugins.kt` up front and saying "check old-app compatibility".

**Tool calls: 20.**
