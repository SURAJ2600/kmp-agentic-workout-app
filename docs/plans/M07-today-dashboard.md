# M07 — Today dashboard & history (approved plan)

**Approved:** 2026-11-25 by the owner ("Execute all"). Branch `m07/today-dashboard`, worktree `.claude/worktrees/m07`.
**Design ids:** `s-today`, `s-android-today`, `s-ad-today` (expanded), `s-light-today`, `s-history-detail`, `s-muscle-map`, `s-states` in `docs/design/design-system.html`.

## Goal
The Today tab shows the last 7 days of training — sessions vs target, volume, estimated calories, streak, a muscle-balance body map — and a history you can open, repeat and delete. Every number is **derived** from the workouts on the phone (nothing new stored), so it matches what was logged.

**No server work** (history is already synced by M06; no V010). **No release work** (moved to M19).

## Decisions (the owner, 2026-11-25)
- **D1** Week = **rolling last 7 local calendar days** (today + 6 before).
- **D2** One stats line under the strip: `3 of 4 sessions · 12,480 kg · ~920 kcal estimated ⓘ · 3-week streak`. Streak week = a calendar week (locale first day) with ≥ target sessions (≥1 when no target). The current week never breaks the streak until it ends.
- **D3** Muscle balance = **primary muscles only, whole sets** (a set counts 1 per display group that holds one of its primary muscles).
- **D4** History detail `⋯` = **Delete only** (confirm dialog; children tombstoned + outbox; PRs recomputed via existing `replayRecords`).
- **D5** Today card Start: a visible program of the suggested split (prefer profile location/level) → else **repeat the latest workout of that split** → else an empty workout titled "<Split> day". Rex's line hidden until M10.
- **D6** Repeat = same exercises + set counts; **weights/reps from the progression rule** (normal suggested ghosts).
- **D7** Keep `app.yeahbuddy`.
- **D8/R1** Release (Play closed test, TestFlight, signing) → **M19**, after GCP + domain. The owner accepts the ≥14-day closed-test delay.

## Definitions (shared, deterministic, unit-tested)
- **Counts:** workout `ended_at IS NOT NULL AND deleted = 0`; exercises `deleted = 0`; sets `deleted = 0 AND completed_at IS NOT NULL`. The active workout never counts.
- **Day of a workout:** local date of `started_at` in the device's current zone (re-read per compute). Crossing midnight → start day.
- **Window:** `LocalDate.atStartOfDayIn(tz)` boundaries (kotlinx-datetime), never `now − 168 h`. Muscle-map screen also offers 30 days. Rolls at local midnight (ticker) and on resume.
- **Sessions** = count in window; **target** = profile `daysPerWeek` (null → no "of N").
- **Volume** = `Volume.totalKg` (working sets; warm-ups excluded; null weight = 0; time-based = 0), formatted with `WeightFormat.volumeNumber(kg, unit)`, live unit changes.
- **Calories** = Σ stored `calories_est` (nulls skipped; line hidden if all null); generic "estimated" tip. **Body weight never read.**
- **Workout split** = program `split` if the program is on the phone, else the `ppl_tag` with the most completed sets (null tags ignored; tie/none → null).
- **Muscle groups** (muscle → group → Today row):
  | Group | Muscles | Row |
  |---|---|---|
  | Chest | chest | Chest, shoulders (push) |
  | Shoulders, triceps | shoulders, triceps | Chest, shoulders (push) |
  | Back, biceps | lats, middle back, traps, biceps, forearms, neck | Back, biceps (pull) |
  | Lower back | lower back | Core |
  | Abs | abdominals | Core |
  | Quads | quadriceps, adductors | Legs |
  | Glutes, hamstrings | glutes, hamstrings, abductors | Legs |
  | Calves | calves | Legs |
  Unknown muscle / missing catalog row → "Other" (not shown). Shade buckets: 0, 1–3, 4–6, 7–9, 10+.
- **Today suggestion:** among push/pull/legs the split with the oldest "last trained" (never wins); ties → fewer sets this week → order push, pull, legs.

## Steps
Lanes: S1 + S3 in parallel → S2 → S4 → A1→A2 ∥ I1→I2 → E1 → D1. Max 3 heavy builds at once.

| Step | Files | Tests | Done when |
|---|---|---|---|
| **S1** shared rules (pure) | `libs.versions.toml`, `shared/build.gradle.kts` (+kotlinx-datetime, version using `kotlin.time.Instant`, must build on iOS); new `rules/TrainingStats.kt`, `rules/MuscleBalance.kt`, `rules/TodaySuggestion.kt`, `platform/WeekStart.kt` (interface + Android `WeekFields.of(Locale)` / iOS `Calendar.current.firstWeekday` / JVM bindings in `PlatformModule.*`). Inputs: plain data classes (`FinishedWorkout(id, startedAtMs, endedAtMs, title, programSplit, caloriesEst, sets: List<StatSet>)`); outputs `WeekStats`, `MuscleBalance`, `Suggestion`; injected `TimeZone`, `nowMs`, `firstDayOfWeek` | `TrainingStatsTest` (window, DST Europe/Berlin 29 Mar + 25 Oct, LA/Auckland, midnight crossing, future-dated excluded, null calories, null target, streak: current week / broken / Sun vs Mon start), `MuscleBalanceTest` (all 17 muscles mapped, unknown → Other, once per group, warm-ups, buckets), `TodaySuggestionTest` | `:shared:jvmTest` green |
| **S2** shared reads | `Workout.sq` new queries (`finishedSetsSince(:fromMs)` flat rows + `LEFT JOIN catalog_exercise` for `ppl_tag`/`primary_muscles` + program split; `finishedStartTimes`; `historyPage(:limit)`); new `history/HistoryRepository.kt` (`observeWindow`, `observeStartTimes`, `observeHistory(limit)`, `detail(id)`) mapping to S1 inputs | `HistoryRepositoryTest` (JVM SQLite): tombstones at each level excluded, unfinished excluded, missing catalog → null tag, Flow re-emits on finish and on `SyncLocalStore.applyPage` insert + tombstone, `EXPLAIN QUERY PLAN` on 3-year seed (~1k workouts/24k sets) has no `SCAN workout_set`. Only add `4.sqm` index `ix_workout_finished ON workout(started_at) WHERE deleted = 0 AND ended_at IS NOT NULL` if the plan test needs it | `:shared:jvmTest` green |
| **S3** shared writes | `WorkoutRepository.kt`: `WorkoutSource.TODAY_CARD("today_card")`; `start/discardAndStart(…, fromWorkoutId)`; REPEAT plan (`exercisesOf` stub at `:542`) = live exercises of a finished non-deleted workout in position order, `plannedSets` = its completed-set count, rep range/rest from its row else setting else defaults, title copied, `program_id` only if program still on phone and visible; hidden/missing → unavailable (reuse `unavailableExercises`), all gone → NotFound; `deleteWorkout(id)` tombstones workout + children + outbox `delete` ops + PR replay (`replayRecords`). `ActiveWorkoutStore.kt`: `startRepeat(workoutId)`, `startToday(suggestion)` (D5 chain), `PendingStart.fromWorkoutId` | `WorkoutRepositoryRepeatTest` (copies; hidden skipped + counted; all hidden / source deleted → NotFound; active → AlreadyActive with nothing written; discard-and-start keeps source; progression weights; outbox rows; source `repeat`/`today_card`; same exercise twice kept); delete tests (children tombstoned, outbox, PR recomputed, `historyOf` excludes); `ActiveWorkoutStoreTest` additions | `:shared:jvmTest` green |
| **S4** shared stores | Rewrite `today/TodayStore.kt` (`TodayState`: date, 7-day strip, stats, suggestion, balance rows, recent history (3), empty flag, dev `server` kept); new `history/HistoryStore.kt` (growing limit +30), `history/HistoryDetailStore.kt` (reuse summary mapping; generic calorie tip — also fix `WorkoutSummaryStore.kt:83` reading current weight for old workouts; Repeat/Delete intents), `history/MuscleMapStore.kt` (7/30 days, 8 groups, region shades); new `profile/MuscleMap.kt` (region rects from the design SVG, 120×240 viewBox, front/back, region → group; twin of `BodyMap`); `testing/TestIds.kt` (`TODAY_SCREEN`, `TODAY_WEEK_SESSIONS/VOLUME/CALORIES/STREAK`, `TODAY_CARD_START`, `TODAY_MUSCLE_ROW`, `TODAY_HISTORY_ROW`, `TODAY_SEE_ALL`, `HISTORY_LIST`, `HISTORY_DETAIL_*`, `MUSCLE_MAP_PERIOD`); `di/SharedModule.kt`. `combine(window, startTimes, units, target, midnightTicker).conflate()` | Turbine + fake clock: finish → new state; sync apply → new state; units switch; wipe → empty; day rollover; `MuscleMapTest` (in viewBox, each group ≥1 region, no overlap); `KoinModulesCheckTest` | `:shared:allTests` green |
| **A1** Android Today | `ui/today/TodayScreen.kt`, `TodayViewModel.kt`, new `WeekStrip.kt`, `MuscleBalanceCard.kt`, `ui/history/MuscleFigureCanvas.kt`, `strings.xml`; server card dev/staging only at bottom; `e2e/mobile/flows/subflows/test_setup.yaml` waits for `today_screen` (keep `today_server_version` for ONLINE flows) | Robolectric/Compose: empty state (`s-states` copy), stats line text, a11y descriptions (strip cell "Tuesday 10, pull workout"; map summary), Start → `startToday` | `:androidApp:lintDevDebug :androidApp:testDevDebugUnitTest :androidApp:assembleDevDebug` |
| **A2** Android history + muscle map | new `ui/history/HistoryListScreen.kt` (grouped by month), `HistoryDetailScreen.kt` (Share + Rex hidden), `MuscleMapScreen.kt` + ViewModels; navigation from Today; list-detail on expanded (like `WorkoutsTab.kt:137`) | Compose: detail rows "60 kg × 12", PR label, Repeat → session; AlreadyActive dialog; delete confirm | same gate |
| **I1** iOS Today ∥ A1 | `iosApp/iosApp/Today/TodayModel.swift`, `TodayView.swift`, new `WeekStripView.swift`, `MuscleBalanceView.swift`, `History/MuscleFigureView.swift`; `xcodegen generate` | `iosAppTests/TodayModelTests.swift` | iOS build + `xcodebuild test` |
| **I2** iOS history + muscle map ∥ A2 | new `iosApp/iosApp/History/*`; `NavigationSplitView` on regular width; same ids/copy as Android | model tests (repeat, delete confirm, empty) | same |
| **E1** E2E (Android, dark) | `e2e/mobile/flows/today_dashboard_numbers.yaml`, `history_repeat_delete.yaml`, asserts added to `sync_two_devices.yaml` | (1) empty → bench 60×12×3 → `1 session`, `2,160 kg`, chest row 3, history row, `~N kcal estimated` → +60×12×2 → `2`, `3,600 kg`, row 5 → units lb → `7,937 lb`. (2) history detail "3 sets", "60 kg × 12" → Repeat suggests 62.5 → finish → `2 sessions` → delete → `1`. (3) phone B after pull shows `1 session` + history row | `./scripts/e2e.sh --flows …` green; `--regression` once before merge (test_setup changed) |
| **D1** docs + status | `docs/learn/derived-data-from-local-db.md` (new), `BUILD-JOURNAL.md`, `handbook.html` (`build-handbook.py`), `HANDOVER.md`, status via `status.py` | — | docs render |

## Edge cases (all must be handled)
Rolling window · midnight crossing · device zone + travel · DST 23/25 h days · app open across midnight · tombstones/unfinished/active excluded · sync pull inserts/deletes re-emit · sign-out wipe → empty · kg↔lb live · null weight = 0 volume but still a set · warm-ups/time-based/bodyweight · exercise missing/hidden in catalog → Other, name from `exercise_name` · future-dated workout excluded from window, first in list · repeat with hidden/missing exercises · repeat while active → "Discard and start new" · repeat double-tap / source deleted meanwhile → NotFound · same exercise twice · pulled workout without local rep range/rest → fallbacks · no programs on phone → D5 chain · no `daysPerWeek` · empty history (`s-states`) · untitled/long title → "<Split> day"/"Workout", ellipsis · null calories · old workout calorie tip generic · years of history (indexes, paging) · accessibility (text twin of map, 48 dp) · expanded layout · light theme + large text · delete → PRs recomputed.

## Security
No body-weight read in M07 code (reviewer greps `bodyWeightKg`) · one owner per DB (wipe test) · no server/endpoint change · SQLDelight bound params · no workout contents in logs · test hooks only in `androidApp/src/dev`.

## Verification
`:shared:allTests`; Android lint/test/assemble; iOS build + test; lint `./scripts/lint.sh`; E2E above; design check `node e2e/web/scripts/design-shot.mjs s-today s-history-detail s-muscle-map s-states` (`npm ci` in `e2e/web` first); before merge **CI's own command** (`:shared:jvmTest :shared:testAndroidHostTest :server:api:test :server:admin:test :server:worker:test koverXmlReport koverVerify :tools:catalog-import:test`, Firebase emulator up). Evidence → `~/Desktop/QA-findings/M07/`.

## Out of scope
Server changes · Rex line (M10) · Share/PDF (M16) · injury "protected" marks · editing past sets · iOS E2E (M19) · all release/store work (M19).

## Defaults taken during build (record; the owner may change)
- S1: a strip day with 2 workouts shows the latest workout's split + the session count · a Today row counts a set once (chest+triceps set = 1 in the push row; 1 in each of the two groups) · suggestion compares "last trained" by local day (same day = tie); "fewer sets this week" counts working sets by the exercise's own tag · target ≤ 0 treated as 1 · output type is `SplitSuggestion` (`rules.Suggestion` already exists) · `TrainingStats.week(workouts, startTimesMs, target, LocalNow(nowMs, tz, firstDayOfWeek))` · kotlinx-datetime resolves to Ktor's `0.8.0-0.6.x-compat` (code uses only `kotlin.time.Instant`).
- S2: new queries live in a new `History.sq` (not `Workout.sq`) to avoid clashing with the S3 lane.
- S3: empty Today-card workout titled "Push day" / "Pull day" / **"Leg day"** (the owner) via `splitDayTitle` · on Repeat the source workout's rep range/rest win over the current setting (plan) · `StartPlanner.kt` split out of `WorkoutRepository` (detekt size); `LargeClass` suppressed on the repository · delete requests a non-immediate sync · `startToday(split, location, level)` — caller (TodayStore) passes profile location/level.
- S2: a hidden program still gives its workout the program split · `HistoryRepository.detail(id)` (internal) reuses `WorkoutRepository.summary()` and emits null after delete · history rows are full `FinishedWorkout`s (S4 computes volume/split with S1).
