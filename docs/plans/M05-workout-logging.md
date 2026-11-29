# M05 — Workout logging (offline): plan

Branch `m05/workout-logging`, worktree `.claude/worktrees/m05`. Planner run 2026-11-24 (read-only). Built in parallel with M04.

**Done when:** a full workout is logged in airplane mode, and the next session suggests the right weight.

> **Coordination with M04 (main session, 2026-11-24):** M04 needs **no** SQLDelight migration (profile lives in SecureStore/AppSettings), so M05 takes **`2.sqm`** (schema v2 → v3), not `3.sqm`. Server: M04 uses V008; M05 adds no server migration, so V009 stays free for M06. M04 adds a real units setting and body weight — M05 only defines the `UnitsSource` / `BodyWeightSource` seams; rebind them at merge.

## 1. Goal
With no connection, a user can start a workout (empty, from a program, or from an exercise), log each set with one tap, get a rest timer that alerts on the lock screen, see a PR celebration and a finish summary, and next time see the right suggested weight. Everything is stored on the phone in a form M06 can sync.

## 2. What exists today
**Phone DB:** `shared/.../sqldelight/app/yeahbuddy/db/Workout.sq:4-9` is a placeholder `workout` table (v1: `id, name, started_at, finished_at`), used only by `jvmTest/.../db/WorkoutQueriesTest.kt`. `1.sqm` takes v1 → v2 (catalog). `shared/build.gradle.kts:141-151`: `verifyMigrations = true`, baseline `databases/1.db`.

**The catalog can delete exercises a workout uses:** `CatalogRepository.apply` (`catalog/CatalogRepository.kt:174-186`) runs `deleteAllExercises()` on a full replace (`since == 0`); `seedLocked` (`:143-153`) does the same whenever a newer bundled snapshot ships. `upsertExercise` is `INSERT OR REPLACE`. So "hidden exercises stay on the phone" is only true for deltas today.

**Bundled snapshot facts (checked):** 876 exercises, **0 programs**, `met` null for all, `defaultRestSeconds` 90 for all, `mechanic` compound 491 / isolation 298 / null 87. → "start from a program" has no content, calories need a fallback MET, 90/60 rest must come from `mechanic`.

**Programs:** only exist if an admin creates them (`V006__catalog.sql:65-95`); nothing seeds them. M03 put the app's Programs screens out of scope. `Catalog.sq` has no program queries.

**Rules:** `rules/ProgressionRule.kt` already has +2.5 kg upper / +5 kg lower, repeat on miss, 10% deload after 3 misses (rounded down to 2.5), with `ProgressionRuleTest.kt`. Missing: `previousMisses` from history, rep range, lb, bodyweight, target reps.

**Stores/DI:** `ExerciseDetailStore.kt` is catalog-only; both detail screens say "No history … or Add to workout yet (M05)" (`ExerciseDetailScreen.kt:2`, `ExerciseDetailView.swift:2`). `di/SharedModule.kt:81-82` provides `Clock` and `UuidV7IdGenerator`. No `kotlinx-datetime` (platforms format dates).

**Apps:** `AppShell.kt:70-79` Workouts shows `ExercisesPane` ("programs arrive in M05"); no navigation library. iOS `Shell/AppShell.swift` has `makeExercises`. Android manifest only has `INTERNET`; minSdk 26, compileSdk 37.

**Sign-out:** `SessionStore.signOut/forgetUser` (`session/SessionStore.kt:159-272`) clears settings + secure store, not the DB; outbox-on-sign-out is an M06 checklist item.

**Design screens:** `s-active-session`, `s-android-session`, `s-rest-timer` (+ mini bar), `s-swap`, `s-finish`, `s-summary`, `s-programs`, `s-program-detail`, `s-exercise-detail` (Last time/Best, Add to workout), `s-ad-session`, `s-ad-tabletop`, `s-ad-rest`, `s-states`, `s-notif-prompt`.

**Design contradiction:** `s-notif-prompt` asks permission "after the first completed workout, never at first launch" (M14 owns it), but the PRD wants lock-screen rest alerts → Question 3.

## 3. Approach
**Server: no changes in M05.** Sync, `training.*` tables and `/v1/sync/*` are M06.

**Android lock-screen rest alert:**
| Option | How | Risk | User gets |
|---|---|---|---|
| A. Exact alarm | AlarmManager | `SCHEDULE_EXACT_ALARM` not granted by default on 33+; `USE_EXACT_ALARM` Play-restricted | Settings detour |
| **B. Short foreground service + wake lock (chosen)** | `RestTimerService` (`shortService` on 34+, plain FGS below), `PARTIAL_WAKE_LOCK` for rest + 10 s, ongoing countdown notification, high-priority alert + sound/vibration at 0:00 | `shortService` ~3 min limit → rests > ~2:50 hand off to inexact `setAndAllowWhileIdle`; verify on Pixel8_API34 | Exact alert; works even with notifications denied (sound/vibration) |
| C. WorkManager | delayed work | can be minutes late | Late alerts |

**iOS:** `UNUserNotificationCenter` + `UNTimeIntervalNotificationTrigger`, one request id `rest-timer`, replaced on ±15 s, removed on Skip. Time Sensitive entitlement → M19.

**Active workout:** one app-wide `ActiveWorkoutStore` (Koin `single`, app scope) shared by mini bar, session, Start buttons, "Add to workout". DB first on every write, so state rebuilds after process death.

**Units seam:** new `units/` package — `WeightUnit { KG, LB }`, `UnitsSource { val unit: StateFlow<WeightUnit> }` bound to `FixedUnitsSource(KG)`; `BodyWeightSource { fun bodyWeightKg(): Double? }` bound to `NoBodyWeight`. M04 rebinds at merge (one Koin line). M05 does **not** edit `AppSettings.kt`.

## 4. Edge cases (★ = not in the brief)
| Case | Behaviour | Covered by |
|---|---|---|
| Process death mid-workout/rest | Sets in DB on tick; relaunch rebuilds session + mini bar; rest rebuilt from `active_session.rest_ends_at` (rescheduled if future, dropped if past) | Step 4; E2E 2 |
| Two workouts | One active per phone; Start while active → "Resume / Discard and start new"; checked inside the transaction | 1, 4 |
| ★ Double tap Complete/Finish | Idempotent + Mutex | 4 |
| Time zone / travel | UTC epoch millis; "last time" = latest finished workout by `started_at` | 4 |
| ★ Clock backwards | Order by `started_at`, `id`; durations ≥ 0 | 2, 4 |
| ★ Workout left open for hours | If last set > 3 h old, `ended_at = last set + 1 min`; calories capped at 3 h | 2, 4 |
| Hidden exercise | Name from stored `exercise_name`; still loggable; hidden program items skipped ("1 exercise unavailable") | 1, 4 |
| ★ Deleted exercise (full replace) | Full replace hides referenced exercises instead of deleting; deletes only unreferenced | 1 |
| ★ First time on an exercise | No suggestion (weight empty, reps = rep_min); no PR (baseline) | 2 |
| ★ Bodyweight (0 kg) | Suggest 0 kg, best reps + 1; reps PR only | 2 |
| ★ Ramping sets | Progression uses top working weight W and sets at W | 2 |
| ★ Warm-ups | Excluded from progression, PRs, volume | 2 |
| ★ Finish with planned sets left | `s-finish` warns; planned rows tombstoned | 4 |
| ★ Finish with 0 sets | "Discard empty workout?"; nothing saved | 4 |
| ★ Discard | Red text + second confirm; tombstones + outbox | 4 |
| Units kg/lb | Stored kg (2 dp); stepped in user unit (kg ±2.5, lb ±5); 140 lb → 63.50 kg → "140 lb" | 2 |
| ★ Odd values | Reps 0–1000, weight 0–9999.99, duration ≥ 0 (= server CHECKs, `3-Database-Design.txt:668-671`) | 2 |
| ★ Rest edited during rest | ±15 s / Skip reschedule/cancel; clamp 0–5:00 | 4, 5a |
| ★ Notifications denied | Android still sounds/vibrates; iOS in-app haptic/sound only; no error | 5a, 6a |
| ★ DND / Focus | System wins; documented | Risks |
| ★ Sign-out with workouts | Keep them (M06 decides) | Defaults |
| Offline | All paths local | E2E 1 |
| ★ Large font, TalkBack/VoiceOver | Labelled steppers + adjustable actions; done = icon + colour; countdown announced at 10 s and 0 | 5, 6 |
| ★ Reduce Motion | PR celebration without animation, haptics kept | 5c, 6b |
| ★ Light theme | Built for both; E2E dark only | Previews |

## 5. Security
- Local, single-user data, no new API → no IDOR in M05 (M06 adds `user_id` scoping).
- Body weight is health data: M05 only *reads* it via `BodyWeightSource` (M04 fills it only after `health_ai` consent); never stores it. Koin test: default returns null.
- No set/weight values in `CrashReporter` breadcrumbs or logs (reviewer greps).
- `RestTimerService` `exported="false"`, `PendingIntent.FLAG_IMMUTABLE`, channel `rest_timer` (high).
- Lock-screen shows exercise + weight (as designed; low sensitivity).
- Input bounds in shared code; SQLDelight bound parameters only.
- `yeahbuddy.db` stays in Android Auto Backup (user's own data).
- No mutation checks needed (nothing security/money-critical).

## 6. Gaps
1. No programs anywhere → seed (step 3, Q1).
2. MET missing → category fallback table (step 2).
3. Rest 90/60 can't come from `default_rest_seconds` → rule: user setting > program item > isolation 60 > catalog default.
4. Full replace deletes referenced exercises → fixed in step 1.
5. Programs list/detail screens never built → 5b, 6b.
6. PRD "persistent Start bar" vs design (Today Start card + Workouts `+`, mini bar only in session) → follow design; Today gets a plain Start button now, M07 replaces it.
7. `s-active-session` sample "77.5 × 8, 8, 7 → try 80 × 8" breaks the PRD rule → follow PRD.
8. "Heaviest weight for 8" copy → PRD PR kinds; recorded as intentional design difference.
9. Phone tables singular (`workout_set`; `set` is SQL keyword) vs server plural → M06 maps.
10. Docs: update M03 "deferred" comments in both detail screens, HANDOVER, journal.

## 7. Plan
**Order:** **1 ∥ 2 ∥ 3** → **4** → lanes **A** (5a → 5b → 5c) ∥ **I** (6a → 6b) → **7**.

| Lane | Owns |
|---|---|
| S (1) | `sqldelight/**`, `catalog/CatalogRepository.kt`, `jvmTest/db/**`, `jvmTest/catalog/CatalogRepositoryTest.kt` |
| R (2) | `shared/.../rules/**`, `units/**`, `commonTest/rules/**`, `commonTest/units/**` |
| P (3) | `tools/catalog-import/**`, `shared/catalog/catalog-snapshot.json` |
| 4 | `shared/.../workout/**`, `program/**`, `platform/RestAlarm.kt`, `catalog/ExerciseDetailStore.kt`, `di/SharedModule.kt`, `testing/TestIds.kt`, `iosMain/di/IosKoin.kt`, tests |
| A | `androidApp/**` |
| I | `iosApp/**` |

### Step 1 — phone schema `2.sqm`, outbox, keep referenced catalog rows (lane S)
**Files:** `migrations/2.sqm` (new), `db/Workout.sq` (rewrite), `Training.sq` (new), `Catalog.sq` (two queries), `catalog/CatalogRepository.kt` (`apply`), `jvmTest/.../db/{TrainingMigrationTest,WorkoutQueriesTest}.kt`, `jvmTest/.../catalog/CatalogRepositoryTest.kt`.

`2.sqm` drops the placeholder `workout` (never written by the app; `RENAME COLUMN` needs SQLite 3.25 = API 30) and creates the tables below. Epoch-millis UTC. `server_version` default 0 ("never synced"). No FKs to the catalog.

| Table | Columns |
|---|---|
| `workout` | `id` PK, `started_at`, `ended_at` NULL, `source` CHECK (`empty`,`program`,`exercise`,`repeat`), `program_id`, `title`, `notes`, `calories_est`, `created_at`, `updated_at`, `server_version`, `deleted` |
| `workout_exercise` | `id`, `workout_id`, `exercise_id`, `exercise_name` (local copy), `position`, `notes`, `rep_min`, `rep_max`, `rest_seconds` (local plan), + 4 sync columns |
| `workout_set` | `id`, `workout_exercise_id`, `position`, `kind` CHECK (`warmup`,`working`,`drop`,`failure`), `reps`, `weight_kg` REAL, `duration_seconds`, `distance_m`, `completed_at` NULL (= planned), `is_pr`, + sync columns |
| `personal_record` | `id`, `exercise_id`, `kind` CHECK (`max_weight`,`e1rm`,`max_reps_at_weight`,`max_duration`), `value`, `set_id`, `achieved_at`, + sync columns |
| `user_exercise_setting` | `id`, `exercise_id` UNIQUE, `rest_seconds`, `rep_min`, `rep_max`, `increment_kg`, + sync columns |
| `outbox` | `change_id` PK (UUIDv7), `table_name` CHECK (5 names), `row_id`, `op` CHECK (`upsert`,`delete`), `created_at` |
| `active_session` | `id = 1`, `workout_id`, `current_workout_exercise_id`, `rest_set_id`, `rest_started_at`, `rest_ends_at` (local-only) |

Indexes: `workout(deleted, ended_at, started_at)`, `workout_exercise(workout_id, position)`, `workout_exercise(exercise_id)`, `workout_set(workout_exercise_id, position)`, `personal_record(exercise_id, kind)`, `outbox(created_at)`. Queries: active workout, workout with exercises/sets, last N finished sessions of an exercise, best set per exercise, programs list, program with items, `insertOutbox`.

Catalog full replace → `UPDATE catalog_exercise SET hidden = 1`, `deleteUnreferencedExercises` (`WHERE id NOT IN (SELECT exercise_id FROM workout_exercise)`), then upserts. Media/programs still fully replaced.

**Tests:** v2 → v3 from `1.db` + migrations == `Schema.create` (`verifyMigrations` green); CHECKs reject bad `kind`/`source`/`op`; full replace keeps a referenced exercise (hidden, name intact), removes an unreferenced one; delta hide keeps the row.
**Done when:** `./gradlew :shared:jvmTest --tests "app.yeahbuddy.db.*" --tests "*CatalogRepositoryTest"` green.

### Step 2 — pure rules (lane R)
**Files:** `rules/{ProgressionRule,PrDetector,Calories,RestPolicy,SetInput}.kt`, `units/{WeightUnit,UnitsSource,BodyWeightSource,WeightFormat}.kt`, tests in `commonTest`.

**Progression** (extend `ProgressionRule`, keep `next()`):
- Rep range R = user setting > program item > **8–12**.
- Increment = user `increment_kg` > region: LOWER if `body_part == legs` or primary muscles ∋ quadriceps/hamstrings/glutes/calves, else UPPER. kg 2.5/5, lb 5/10.
- History = last finished sessions, newest first, completed non-warm-up sets.
- Per session W = top working weight, T = sets at W; `hit = all(T.reps ≥ R.max)`; `misses` = consecutive newest `!hit` **at the same W**.
- Next: last hit → W + inc; misses ≥ 3 → `floor(W × 0.9 / step) × step` (step 2.5 kg / 5 lb); else W.
- Target reps: increase → R.min; repeat/deload → R.max. Bodyweight: 0 kg, best reps + 1. Maths in display unit, stored kg 2 dp.

**PRs** (`PrDetector`): counting set = completed, not warm-up, reps ≥ 1. Baseline B = counting sets from earlier finished workouts + earlier sets in this workout; B empty → no PR. Epley `e1RM = w × (1 + r/30)` for 2 ≤ r ≤ 12, = w at r = 1, none above 12. Kinds: `max_weight` (w > max B.w), `e1rm` (> max + 0.01), `max_reps_at_weight` (r > max B.r at same weight ±0.01 kg, weight seen before), `max_duration`. One celebration per set (max_weight > e1rm > reps); summary lists the best per exercise.

**Calories:** `kcal = round(MET_w × BW × h)`; `MET_w = Σ(MET_e × n_e) / Σ n_e` over exercises with completed sets; `MET_e` = exercise.met else category: strength 3.5, powerlifting/olympic/strongman 6.0, plyometrics 8.0, cardio 7.0, stretching 2.3, other 3.5 (Compendium of Physical Activities); `h = clamp(ended − started, 0, 3 h)`; `BW` = `BodyWeightSource` else 70 kg (Q2); no sets → null.

**Volume:** Σ w × r over completed non-warm-up sets. **Rest:** user > program item > isolation 60 > catalog 90; clamp 0–300 s.

**Tests:** every branch — ramp, misses at different weights don't count, 3rd miss deloads, lb round trip, bodyweight, first session no PR, equal weight not PR, e1RM at r = 1/12/13, warm-up ignored, fixed calorie example, 0 sets null, 3 h cap, negative duration → 0, `SetInput` bounds.
**Done when:** `./gradlew :shared:jvmTest --tests "app.yeahbuddy.rules.*" --tests "app.yeahbuddy.units.*"` green.

### Step 3 — starter programs (lane P; needs Q1)
**Files:** `tools/catalog-import/programs.json`, `.../SeedPrograms.kt` (`seed-programs` command), `Main.kt`, `CatalogImportIT.kt`, `README.md`, regenerated `shared/catalog/catalog-snapshot.json` (version ≥ 2).
12 programs (Push/Pull/Legs/Core × Gym/Home/Bodyweight) by dataset slug, shaped like `s-program-detail` (4–7 items, sets, rep_min/max, optional rest). `seed-programs` → drafts → `publish-initial` → `export-snapshot`. Idempotent by slug; unknown slug fails.
**Tests:** seeding twice = no duplicates; unknown slug fails; snapshot has 12 programs.
**Done when:** snapshot `programs.length == 12`, version > 1, `:tools:catalog-import:test` green. **Must land after step 1** (a new snapshot version triggers a full replace on every install).

### Step 4 — shared repository, stores, DI, seams (after 1 + 2)
**Files:** `workout/{WorkoutRepository,ActiveWorkoutStore,ActiveWorkoutState,WorkoutSummaryStore,RestTimer,WorkoutPrefs,ExerciseHistory}.kt` (`WorkoutPrefs` = own `Settings` wrapper, not `AppSettings`), `program/{ProgramListStore,ProgramDetailStore}.kt`, `platform/RestAlarm.kt` (+ `NoopRestAlarm`), `catalog/ExerciseDetailStore.kt` (+ `history`, `onAddToWorkout()`), `di/SharedModule.kt` (additions), `testing/TestIds.kt` (`// Workout (M05)` block), `iosMain/di/IosKoin.kt` (new overload taking `RestAlarm`), tests `commonTest/testing/{FakeRestAlarm,WorkoutFixtures}.kt`, `jvmTest/workout/{WorkoutRepositoryTest,ActiveWorkoutStoreTest,WorkoutSummaryStoreTest}.kt`, `jvmTest/program/ProgramStoresTest.kt`, `KoinModulesCheckTest`.

- Every write = **one `transaction {}`**: row + outbox row, `updated_at = clock.now()`.
- `start(source, programId?, exerciseId?)` returns the active workout if any; from a program creates planned sets with suggestions.
- `completeSet` (sets `completed_at`, starts rest), `uncomplete`, `edit`, `addSet`, `removeSet`, `addExercise`, `swapExercise` (logged sets stay with old exercise), `setRest` (saves `user_exercise_setting`), `adjustRest(±15 s)`, `skipRest`.
- `finish`: tombstone planned rows, recompute PRs in order, write `personal_record` + `is_pr`, `calories_est`, `ended_at` — one transaction. `discard`.
- `ActiveWorkoutStore` (Koin `single`, `CoroutineScope(SupervisorJob() + Main)`): course chips + done state, current exercise, rows with Previous + suggestion + display strings ("77.5 × 8", "Last time 77.5 × 8 · try 80 × 8"), rest remaining (ticks only while observed), mini bar text, elapsed clock. Events `PrAchieved`, `Finished`, `ConfirmFinish`, `AlreadyActive`. On start rebuilds from DB and reschedules a running rest.
- `RestAlarm.schedule(endsAtMs, title, body)` / `cancel()`. `WorkoutPrefs.notificationPromptDue()` true once after the first finished workout.
- Koin: repository `single`, `ActiveWorkoutStore` `single`, other stores `factory`, `UnitsSource`/`BodyWeightSource`/`RestAlarm` defaults `single`; apps override `RestAlarm` (check Koin 4.2 override rules, else pass a module like `authModule`).

**Tests:** write + outbox atomic (mid-failure rolls back both); start while active → same id; complete twice → one row; finish drops planned rows, 0 sets = discard, PR rows only after baseline, next start suggests +2.5 kg (Done-when as a unit test); process death: new store on same DB shows same sets + rest remaining (`advanceTimeBy`); Skip/±15 s call `FakeRestAlarm`; hidden exercise name still shows; "last session" ignores calendar dates; Turbine: `PrAchieved` once.
**Done when:** `./gradlew :shared:allTests` + `KoinModulesCheckTest` green.

### Step 5a — Android platform glue (lane A)
**Files:** `AndroidManifest.xml` (`POST_NOTIFICATIONS`, `FOREGROUND_SERVICE`, `WAKE_LOCK`, `VIBRATE`; service `foregroundServiceType="shortService"`, `exported=false`), `android/workout/{RestTimerService,AndroidRestAlarm,RestNotifications}.kt`, `YeahBuddyApp.kt` (bind `RestAlarm`, create channel), `res/raw` (optional sound), `strings.xml`.
API 34+: `ServiceCompat.startForeground` type `shortService`; `onTimeout` → `setAndAllowWhileIdle` for the remainder. Ongoing notification with `setUsesChronometer` + `setChronometerCountDown(true)`, Skip action, tap opens session.
**Tests:** Robolectric `AndroidRestAlarmTest` (schedule starts service with right extras; cancel stops; rest > 170 s also sets fallback alarm), `RestNotificationsTest` (importance high, immutable `PendingIntent`).
**Done when:** `:androidApp:testDevDebugUnitTest` green + manual Pixel8_API34 locked-screen alert at 0:00.

### Step 5b — Android Workouts tab, session, mini bar (lane A)
**Files:** `ui/workout/{WorkoutsTab,ProgramListScreen,ProgramDetailScreen,ProgramsViewModel,ActiveWorkoutHost,SessionScreen,SessionViewModel,SetRow,Stepper,MiniBar,AddSwapSheet}.kt`, `shell/AppShell.kt` (wrap in `ActiveWorkoutHost`, Workouts → `WorkoutsTab`; few lines), `ui/today/TodayScreen.kt` (Start button), `strings.xml`, `compose_compiler_config.conf` (if present: `app.yeahbuddy.workout.*`).
Workouts header Programs | Exercises + `+`; program detail variant switch (Gym/Home/Bodyweight) + Start; session = full-screen overlay (collapse, clock, Finish), course strip, 56 dp steppers, 64 dp set rows, one orange **Complete set** (`s-active-session`, `s-android-session`); tap number → keypad; predictive back → 64 dp mini bar (`s-rest-timer`); Add/Swap sheet = `s-swap` minus "Rex picks", mic, coach.
**Tests:** complete set calls intent; stepper labels; back collapses; mini bar on every tab; `AppShellTest` green.
**Done when:** Android gate green + design check `s-programs`, `s-program-detail`, `s-active-session`, `s-android-session`, `s-swap`.

### Step 5c — Android rest UI, PR, finish, summary, detail, prompt, adaptive (lane A)
**Files:** `ui/workout/{RestPanel,FinishSheet,SummaryScreen,SummaryViewModel,PrCelebration,NotificationPrompt,SessionLayouts}.kt`, `ui/exercises/ExerciseDetailScreen.kt` (Last time/Best, Add to workout), `strings.xml`.
Rest panel −15/+15/Skip + "Next:"; PR orange medal + haptic (no animation with Reduce Motion); `s-finish`, `s-summary` (no Rex, no Share); notification pre-prompt after first finished workout (Q3) → system dialog on 33+; `s-ad-session`, `s-ad-tabletop`/`s-ad-rest` (`FoldingFeature`).
**Tests:** finish copy with planned sets left; summary "estimated" + info tip; PR row; prompt shown once.
**Done when:** Android gate green + design check `s-rest-timer`, `s-finish`, `s-summary`, `s-exercise-detail`, `s-ad-session`, `s-ad-tabletop`, `s-ad-rest`.

### Step 6a — iOS rest alarm + wiring (lane I)
**Files:** `iosApp/iosApp/Workout/IosRestAlarm.swift` (`UNUserNotificationCenter`; `willPresent` → banner + sound + haptic), `App/YeahBuddyApp.swift` (pass alarm to `setUpKoin`), `project.yml`, `iosAppTests/IosRestAlarmTests.swift` (fake centre protocol).
**Tests:** schedule adds one request (interval + id); ±15 s replaces; cancel removes.
**Done when:** iOS build + `xcodebuild test` green.

### Step 6b — iOS screens (lane I)
**Files:** `iosApp/iosApp/Workout/{WorkoutsView,ProgramListView,ProgramDetailView,ProgramModels,ActiveWorkoutModel,SessionView,SetRowView,StepperView,MiniBarView,AddSwapSheet,RestPanel,FinishSheet,SummaryView,NotificationPromptView,SessionLayouts}.swift`, `Shell/AppShell.swift` (`.fullScreenCover` + `.safeAreaInset` mini bar, few lines), `Today/TodayView.swift`, `Exercises/ExerciseDetailView.swift`, `Localizable.xcstrings`, `iosAppTests/{ActiveWorkoutModelTests,ProgramModelsTests}.swift` + fakes.
Same behaviour as Android; `accessibilityAdjustableAction` on steppers; `onHingeChange` for tabletop. Closures, not method references (Swift 6.2.1 crash).
**Done when:** iOS build + tests green, SwiftLint/SwiftFormat clean.

### Step 7 — E2E, docs, status
**Files:** `e2e/mobile/flows/{workout_offline_progression,workout_program_pr_resume}.yaml`, `subflows/{get_started_offline,complete_set}.yaml`, `e2e/mobile/scripts/assert-rest-notification.sh` (`adb shell dumpsys notification | grep rest_timer`), `docs/status/M05-workout-logging.md`, `docs/HANDOVER.md`, `docs/learn/BUILD-JOURNAL.md`, `docs/status/M19-launch.md` (iOS Time Sensitive entitlement, Play FGS declaration).
**Done when:** both flows pass with `./scripts/e2e.sh` (Android, dark) + recording of flow 1.

## 8. Verification
| Area | Command |
|---|---|
| shared | `:shared:allTests` |
| Android | `:androidApp:lintDevDebug :androidApp:testDevDebugUnitTest :androidApp:assembleDevDebug` |
| iOS | build + `xcodebuild test` |
| tools | `:tools:catalog-import:test` (Docker) |
| all | `./scripts/lint.sh` |
Full gate once before merge; no server changes (API smoke only). No mutation checks.

**E2E (Android, dark):**
1. **`workout_offline_progression`** (Done-when): airplane mode, fresh install, Get started (local guest) → Workouts → Exercises → "bench" → detail → **Add to workout** → 60 kg × 12 → complete 3 sets (Skip rest) → Finish → summary "2,160 kg" + "estimated" → Done → bench detail again → row shows **62.5** and "Last time 60 × 12". Time Complete-set taps (< 3 s).
2. **`workout_program_pr_resume`**: offline → Programs → Pull → Gym → Start → complete set 1, rest timer visible → `stopApp` + `launchApp` (no clearState): mini bar back, set 1 done, rest counting → Finish → empty workout, same exercise +2.5 kg → **PR celebration** + PR in summary → `assert-rest-notification.sh`.
3. Lock-screen alert: manual check on Pixel8_API34.
Note: M04 changes `subflows/start_guest.yaml` (skips onboarding) — after rebasing on M04, re-run these flows through it.

## 9. Risks
- **Phone migration numbering:** M05 = `2.sqm` (agreed). If M04 later needs one it takes `3.sqm` at merge.
- **Flyway:** M05 adds none; next server migration after M04's V008 is V009 (M06).
- **Shared-file conflicts with M04:** `SharedModule.kt`, `TestIds.kt` additions only; `AppShell.kt/.swift` ~3–5 lines; strings in a `<!-- M05 -->` block; `IosKoin.kt` new overload, not changed signature; `AppSettings.kt` untouched.
- **`shortService`** limits are from memory — verify on API 34; fallback typed FGS needs a Play declaration (M19).
- **Snapshot regeneration** triggers a full replace on every install → step 1 must land first.
- DND/Focus can silence alerts; iOS Time Sensitive → M19.
- Biggest milestone so far: one step per executor; 5b/6b heaviest.
- Rules: offline-first; orange only for Complete set, Start, Finish, PR medal; 48 dp; no business formatting in UI; tokens only; `feat(M05)`; no Claude lines.

## 10. Out of scope
Server tables + sync (M06) · history list/detail, repeat workout, Today card stats (M07) · mic/voice (M12) · Ask coach, Rex lines (M10/M11) · Share report (M16) · reminders, quiet hours (M14) · supersets, RPE, plate calculator (V1.1) · distance UI · editing a finished workout · iOS Live Activity · Time Sensitive (M19) · real MET values in admin.

## 11. Lesson
```
tap "Complete set" → SessionScreen → ActiveWorkoutStore → WorkoutRepository → SQLite (workout_set + outbox, one transaction)
                                         ├→ rules (PR? next weight? calories?) — pure Kotlin, same on both phones
                                         └→ RestAlarm → Android foreground service / iOS local notification
```
- **Android analogy:** `WorkoutRepository` = Room DAO + Repository (SQLDelight generates Kotlin from SQL; Room from annotations). `ActiveWorkoutStore` = an app-scoped `@Singleton` StateFlow holder. `RestTimerService` = a foreground service with a `PARTIAL_WAKE_LOCK`; iOS has no such service so it asks the OS to fire a notification later.
- **Outbox** = a to-do list for the server: every local change also writes "row X changed" in the same transaction; M06 replays it (like a WorkManager queue that survives restarts).
- **Terms:** `.sqm` migration (Room's `Migration(1,2)` + schema check via `verifyMigrations`); tombstone (`deleted = 1` instead of delete, so other devices learn about it); `server_version` (0 until M06); Epley e1RM (`w × (1 + r/30)`); MET (kcal = MET × kg × hours).
- **Takeaways:** write locally + outbox in one transaction; put every rule both apps must agree on in shared code; anything that must survive process death lives in the DB.

## 12. Defaults chosen
No server migration; phone `2.sqm` drops/recreates placeholder `workout` · singular phone tables + local-only `exercise_name`, `rep_min`, `rep_max`, `rest_seconds`, `active_session` · rep range 8–12; increments 2.5/5 kg or 5/10 lb; LOWER = legs or leg primaries · rest user > program > isolation 60 > catalog 90, 0–5:00, ±15 s · PRs only after a baseline; e1RM for 1–12 reps; one celebration per set · MET fallback by category; calories capped at 3 h · units default kg via `UnitsSource` (M04 rebinds) · sign-out keeps workouts · Start entry points per design · mic/coach/Rex/Share hidden · time-based sets (`category == cardio` or `force == static`) get a duration stepper + `max_duration` PR · lock-screen shows exercise + weight.

## Questions for the owner (answers recorded below once given)
1. Starter programs — recommended: we draft 12 (Push/Pull/Legs/Core × Gym/Home/Bodyweight), seed + bundle them, the owner reviews in admin.
2. Calories without body weight — recommended: estimate with 70 kg and say so in the info tip.
3. Notification permission timing — recommended: follow design (ask after first finished workout) with a slim rest-timer-only `s-notif-prompt`.
4. Time-based sets — recommended: yes, duration stepper for cardio/static exercises.

## The owner's answers (2026-11-24)
1. **Starter programs: the owner writes them in the admin panel** (not the recommendation). Changes to the plan:
   - **Step 3 (seed 12 programs) is dropped** — no `programs.json`, no `seed-programs` command.
   - Instead, once the owner has authored programs in admin: run the existing `tools/catalog-import export-snapshot` to bundle them into `shared/catalog/catalog-snapshot.json` (only after step 1 has landed, because a new snapshot version triggers a full replace).
   - Programs screens must handle **zero programs** gracefully (empty state: "No programs yet").
   - E2E `workout_program_pr_resume` needs one program: if the owner's programs aren't bundled yet, the flow uses a git-ignored seed script that adds one test program to the local DB + snapshot for the test run only (never committed).
2. **Calories without body weight: estimate with 70 kg** + info tip "Based on 70 kg — add your weight in Profile for a better estimate".
3. **Notification permission: ask after the first finished workout** (design) with a slim rest-timer-only `s-notif-prompt`.
4. **Time-based sets: yes** — duration stepper for cardio/static exercises + `max_duration` PR.
