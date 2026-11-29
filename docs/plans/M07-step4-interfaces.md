# M07 — platform contract (from S4, commit e228fdd)

Both apps build against exactly this. Shared code: `shared/src/commonMain/kotlin/app/yeahbuddy/{today,history,profile/MuscleMap.kt,platform/LocalCalendar.kt}`.

## Stores (all: `state: StateFlow<…>`, `close()`, last ctor param `scope: CoroutineScope = MainScope()`)
Android: get from Koin (`get()`), pass `viewModelScope`. **`TodayViewModel` currently builds the old 3-arg `TodayStore(config, showServerVersion, scope)` — must switch to Koin** (androidApp doesn't compile until then). iOS: `IosDependencies.todayStore()`, `historyStore()`, `historyDetailStore()`, `muscleMapStore()`. Dates: `CalendarDay(year, month 1–12, day, isoDayOfWeek 1=Mon…7=Sun)` — format on the platform.

**TodayStore** (`app.yeahbuddy.today`)
- `TodayState(loading, date: CalendarDay?, week: List<StripDay>, stats: WeekLine?, suggestion: TodayPlan?, balance: List<BalanceRowSets>, figure: List<ShadedRegion>, recent: List<HistoryEntry>, isEmpty, server: ServerStatus)`
- `StripDay(day, sessions, split: String?, isToday)` — 7 cells, oldest first.
- `WeekLine(sessions, target: Int?, volume: StatValue("12,480","kg"), caloriesKcal: Int?, caloriesTip, streakWeeks)` — `target == null` → no "of N"; `caloriesKcal == null` → hide that part; **`streakWeeks == 0` → hide the streak part** (the owner).
- `TodayPlan(split, title "Pull day", daysSinceTrained: Int?)` — subtitle: `0` → "Trained today", `1` → "Last trained yesterday", `N` → "Last trained N days ago", `null` → **"Not trained in the last 4 weeks"** (the owner).
- `BalanceRowSets(row: BalanceRow, label, sets)` — 4 rows, most sets first. `figure` = front view `ShadedRegion(region: MuscleMapRegion, shade 0…4)`.
- `isEmpty` = no finished workout on the phone → `s-states` empty state.
- Intents: `refresh()` (dev server card only), `onResume()` (call on screen resume), `startSuggested()` → result via `ActiveWorkoutStore` events (`Opened` / `AlreadyActive` → existing "Discard and start new" dialog).

**HistoryStore** — `HistoryState(loading, months: List<HistoryMonth>, canLoadMore, isEmpty)`; `HistoryMonth(year, month, entries)` newest first; `HistoryEntry(workoutId, title, split: String?, startedAtMs, day: CalendarDay, durationMinutes, volume: StatValue)` (also Today's `recent`). Intent `loadMore()` (+30).

**HistoryDetailStore** — state `Loading` | `Closed` (navigate back) | `Content(detail, confirmingDelete)`. `HistoryDetail(workoutId, title, split, startedAtMs, duration: StatValue("58","min"), volume, records: Int, counts: StatValue("18","sets · 6 exercises"), calories: StatValue?, caloriesTip, exercises: List<HistoryExercise>, prs: List<SummaryPr>)`; `HistoryExercise(workoutExerciseId, name, split, sets: List<SummarySetLine>)`; `SummarySetLine(setId, number, text, isWarmup, isPr)`. Intents `show(workoutId)`, `repeat()` (→ ActiveWorkoutStore events), `delete()` (shows confirm), `cancelDelete()`, `confirmDelete()` (→ `Closed`).

**MuscleMapStore** — `MuscleMapState(period: MuscleMapPeriod WEEK(7)/MONTH(30), loading, groups: List<MuscleGroupSets>, front, back: List<ShadedRegion>)`; `MuscleGroupSets(group, label, row: BalanceRow, sets, shade 0–4, fraction 0–1)` 8 groups, most first. Intent `selectPeriod(period)`.

**MuscleMap** (`app.yeahbuddy.profile`) — `regions(view)` → `MuscleMapRegion(view, muscle, side, group, x, y, width, height, cornerRadius)`, `id` like `front_chest_left`; `outline(view)` neutral head/knee circles. viewBox 120×240; front mirrored like `BodyMap`. Draw natively (Compose Canvas / SwiftUI Canvas or Shapes) — no Compose Multiplatform.

## TestIds (`testing/TestIds.kt`; keep `today_refresh`, `today_server_version`, `today_start_workout`)
`today_screen` (root of Today — E2E landmark), `today_week_sessions`, `today_week_volume`, `today_week_calories`, `today_week_streak`, `today_card_start`, `today_history_row`, `today_see_all`, `history_list`, `history_row`, `history_detail_repeat`, `history_detail_menu`, `history_detail_delete`, `history_delete_confirm`, `muscle_map_period`, `muscle_map_open`, balance rows `TestIds.todayMuscleRow(row)` → `today_muscle_row_push|_pull|_core|_legs`.
Each stats part (sessions / volume / calories / streak) must be its own text node carrying its id so E2E can assert it (e.g. `today_week_volume` text = "2,160 kg").

## Copy
From shared (show as given): card title "Push day"/"Pull day"/"Leg day"; row fallback "Workout"; balance/group labels; calorie tip **"Estimated from the exercises and the time — not measured"** (the owner).
Platform strings (Android `strings.xml`, iOS `Localizable` keys like existing):
- Stats line parts: "3 of 4 sessions" / "3 sessions" (no target; plural "1 session") · "12,480 kg" · "~920 kcal estimated" + ⓘ (shows the tip) · "3-week streak". Joined with " · ".
- Headers: "Last 7 days", "Muscle balance", "7 days", "Sets per muscle group", "History", "See all".
- Card: subtitles above, button "Start workout".
- Empty: "No workouts yet" / "Your sessions show up here. Start today's plan or pick a program." / "Browse programs" (→ Workouts › Programs).
- History detail: "Repeat this workout", "minutes", "kg volume" (unit from StatValue), "record"/"records". Share + Rex line hidden (M16/M10).
- Delete dialog (the owner): title "Delete this workout?" · body "It's removed from your history and stats on all your devices. This can't be undone." · [Delete] (destructive) [Cancel].
- Muscle map: "7 days" / "30 days", legend "Fewer sets" / "More".
- The design's Today-card line "6 exercises · about 55 min · Gym" is **not in M07** (no program lookup) — omit.

## Defaults from S4 (recorded)
Suggestion lookback 28 days · experience → level: new/under_1y → beginner, 1_3y/over_3y → intermediate · `WorkoutSummaryStore` mentions body weight only for a workout that ended < 1 h ago, else the generic tip · deltoids narrowed (no overlap); front hip → Quads, forearms → Back/biceps, shins → Calves · lists sorted by sets, most first · history-detail split from exercise tags only.
