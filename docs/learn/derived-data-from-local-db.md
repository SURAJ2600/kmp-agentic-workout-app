# Derived data from the local DB (M07: Today dashboard and history)

> **Status: built in M07.** This guide explains how the Today tab ("3 of 4 sessions · 12,480 kg · 3-week streak", muscle balance, history, repeat, delete) is computed from the workouts already on the phone, in simple words with Android analogies. The story of the build is in [BUILD-JOURNAL.md](BUILD-JOURNAL.md); the plan is `docs/plans/M07-today-dashboard.md`; the screen contract is `docs/plans/M07-step4-interfaces.md`. It builds on [sync-across-devices.md](sync-across-devices.md) (M06).

**No server or database change in M07.** History is already on the phone (M05 wrote it, M06 syncs it), every number is *derived* from those rows, and delete reuses the tombstone + outbox + sync path of M06. So there is no `V010` migration and no endpoint. The server/DB layer of this guide is therefore only "why nothing changed" (section 7).

## 1. Why the dashboard stores nothing

Nothing new is saved for "sessions this week", "volume" or "streak". Each time something changes we read the workout rows and **recompute**. A stored counter can drift from the log (a sync pull adds a workout, a delete removes one, you change kg to lb); a recomputed number cannot, because it *is* the log.

How does the screen know to recompute? SQLDelight's `asFlow()` is the twin of Room's invalidation tracker: a `Query` becomes a `Flow` that re-runs whenever any write touched a table that query reads.

| Android you know | Here |
|---|---|
| Room `@Query` returning `Flow<List<T>>` | SQLDelight `query.asFlow().mapToList(io)` |
| Room invalidation tracker (per table) | SQLDelight notifies every query on a table after a write |
| `ViewModel` + `StateFlow` | shared `TodayStore` with `state: StateFlow<TodayState>` |
| Hilt `@HiltViewModel` | Koin `factory { TodayStore(...) }`, wrapped by a tiny Android `ViewModel` |

```
 SQLite tables            HistoryRepository            pure rules (no I/O)         Store                 UI
 workout                  observeWindow(fromMs)        TrainingStats.week()        TodayStore            Compose
 workout_exercise  --->   observeStartTimes()   --->   MuscleBalance.of()    --->  state: StateFlow ---> SwiftUI
 workout_set  (asFlow)    observeHistory(limit)        TodaySuggestion.suggest()   (combine of Flows)
 catalog_exercise
      ^
      |  finish a workout / sync pull / delete  => the Flow re-emits by itself
```

The repository (`shared/.../history/HistoryRepository.kt`) is small:

```kotlin
fun observeWindow(fromMs: Long): Flow<List<FinishedWorkout>> =
    history.finishedSetsSince(fromMs, ::HistoryRow).asFlow().conflate()
        .map { query -> withContext(io) { HistoryRows.group(query.executeAsList()) } }
        .distinctUntilChanged()
```

- `finishedSetsSince` is a query in `shared/.../db/History.sq`. It returns one flat row per completed set of every finished workout (JOINs to `catalog_exercise` for the exercise's push/pull/legs tag and muscles, and to `catalog_program` for the split). A finished workout with no completed set still comes back once, with NULL set columns, so it still counts as a session.
- `HistoryRows.group` folds the flat rows into plain `FinishedWorkout` data classes. **The rules never touch SQL**: they take plain data, so they are tested with plain lists (like unit-testing a use case without Room).
- `conflate()` drops stale emissions if several writes land at once; `distinctUntilChanged()` stops a recompute that gives the same list from redrawing the screen.

What counts (one place, `History.sq`): workout `ended_at IS NOT NULL AND deleted = 0`; exercises `deleted = 0`; sets `deleted = 0 AND completed_at IS NOT NULL`. The active workout never counts.

## 2. Dates done right

Dates are where dashboards lie. The rules use **kotlinx-datetime** (`shared/.../rules/TrainingStats.kt`):

```kotlin
fun localDate(epochMs: Long, tz: TimeZone): LocalDate =
    Instant.fromEpochMilliseconds(epochMs).toLocalDateTime(tz).date

fun startOfDayMs(date: LocalDate, tz: TimeZone): Long = date.atStartOfDayIn(tz).toEpochMilliseconds()

fun windowStart(nowMs: Long, tz: TimeZone, days: Int = WEEK_DAYS): LocalDate =
    localDate(nowMs, tz).minus(DatePeriod(days = days - 1))
```

Word list:

| Word | Simple meaning | Android analogy |
|---|---|---|
| `Instant` | one moment in time (epoch ms), no zone | `System.currentTimeMillis()` / `java.time.Instant` |
| `TimeZone` | rules that turn a moment into a wall-clock date | `java.time.ZoneId` |
| `LocalDate` | a calendar day with no time and no zone | `java.time.LocalDate` |
| `atStartOfDayIn(tz)` | the moment that local midnight happens in that zone | `LocalDate.atStartOfDay(zone).toInstant()` |

**Why not "now − 168 hours"?** Two days a year the clock jumps. In Berlin, 29 March 2026 has 23 hours and 25 October 2026 has 25. "168 hours ago" then lands at 01:00 or 23:00 instead of midnight and you either miss or double-count a workout. The window is "today plus the 6 *calendar days* before", and its start is `atStartOfDayIn(tz)`. A workout belongs to the **local date of its start** (a session crossing midnight counts on the day it began).

**The clock, zone and week start are injected, never read inside the rules.** `LocalCalendar` (`shared/.../platform/LocalCalendar.kt`) bundles them:

```kotlin
class LocalCalendar(private val clock: Clock, private val zones: ZoneSource, private val weekStart: WeekStart) {
    fun now(): LocalNow = LocalNow(clock.now().toEpochMilliseconds(), zones.zone(), weekStart.firstDayOfWeek())

    fun midnights(): Flow<LocalNow> = flow {          // emits now, then at every local midnight
        while (true) {
            val now = now()
            emit(now)
            val tomorrow = TrainingStats.localDate(now.nowMs, now.tz).plus(DatePeriod(days = 1))
            delay((TrainingStats.startOfDayMs(tomorrow, now.tz) - now.nowMs).coerceAtLeast(1))
        }
    }
}
```

- `ZoneSource` and `WeekStart` are `fun interface`s (a function, not a value) because the user can travel or change locale while the app runs. `WeekStart` has an Android/JVM binding (`WeekFields.of(Locale)`) and an iOS one (`NSCalendar.firstWeekday`, converted by `dayOfWeekFromCalendarWeekday`).
- **The midnight ticker**: if the app stays open across midnight, `delay` until the next local midnight and emit again, so the 7-day window rolls without a restart. The delay is computed from the *next day's* `startOfDayMs`, so a 23 h or 25 h day is handled. `TodayStore.onResume()` also pushes a tick, because a sleeping phone may have skipped the timer.
- **Re-read the clock on every recompute.** In `TodayStore.dashboard()` the tick only picks the window's first day; the mapper calls `calendar.now()` again each time. Without this, a workout finished at 10:00 looks "in the future" of the 00:00 tick and is dropped.

**Tests.** No `Clock.System` in logic; tests pass a clock that follows the coroutine scheduler's virtual time. `TrainingStatsTest` (`shared/src/commonTest/.../rules/`) covers: Berlin spring-forward (29 Mar) and fall-back (25 Oct), Los Angeles and Auckland, a workout crossing midnight, future-dated workouts, and the window boundary.

> **Version note.** kotlinx-datetime resolves to Ktor's `0.8.0-0.6.x-compat` build. The code only uses `kotlin.time.Instant`, which works with both.

## 3. Rolling 7 days vs the calendar-week streak (D1, D2)

Two different "weeks" live on one screen, on purpose:

- **D1, the strip and the sessions count** = a *rolling* last 7 local days (today + 6 before). Always 7 cells, oldest first. "Sessions" = workouts in that window; "target" = the profile's `daysPerWeek`.
- **D2, the streak** = *calendar* weeks (first day from the locale: Monday in Germany, Sunday in the US). A streak week has at least `target` sessions (at least 1 when there is no target). The current week adds 1 once it reaches the target, but **never breaks the streak while it is still running**, so you do not lose a 5-week streak on a Monday morning.

```kotlin
fun weekStart(date: LocalDate, firstDayOfWeek: DayOfWeek): LocalDate {
    val back = (date.dayOfWeek.isoDayNumber - firstDayOfWeek.isoDayNumber + DAYS_PER_WEEK) % DAYS_PER_WEEK
    return date.minus(DatePeriod(days = back))
}
// streakWeeks(): group start times by weekStart(), walk back week by week while count >= needed
```

The streak looks back further than the 7-day window, so it uses a second, cheap query: `finishedStartTimes` (just `started_at`, no sets).

## 4. Muscle balance (D3) and the shared `MuscleMap`

D3: count **primary muscles only, whole sets**. A set counts 1 for each display *group* that holds one of its primary muscles (a chest + triceps set is 1 in "Chest" and 1 in "Shoulders, triceps"; in the Today *row* "Chest, shoulders" it counts once). The mapping table muscle → group → Today row is in the plan; the code is `rules/MuscleBalance.kt`. An unknown muscle or a missing catalog row goes to "Other" and is not shown. Shade buckets are 0, 1-3, 4-6, 7-9, 10+ (`Shade` 0..4).

The body figure is **data, not a picture**. `shared/.../profile/MuscleMap.kt` holds rounded rectangles in a 120 x 240 viewBox (front and back), each tagged with its muscle and group; `regions(view)` returns them. Each platform draws the same rectangles natively (no Compose Multiplatform):

Android `ui/history/MuscleFigureCanvas.kt`:
```kotlin
Canvas(modifier.clearAndSetSemantics { this.contentDescription = contentDescription }) {
    val unit = size.width / MuscleMap.VIEW_WIDTH
    regions.filter { it.region.view == view }.forEach { (region, shade) ->
        drawRoundRect(fill, Offset(region.x * unit, region.y * unit),
            Size(region.width * unit, region.height * unit), CornerRadius(region.cornerRadius * unit))
    }
}
```

iOS `History/MuscleFigureView.swift`:
```swift
Canvas { context, _ in
    for shaded in regions {
        let region = shaded.region
        let rect = CGRect(x: CGFloat(region.x) * scale, y: CGFloat(region.y) * scale,
                          width: CGFloat(region.width) * scale, height: CGFloat(region.height) * scale)
        let path = Path(roundedRect: rect, cornerRadius: CGFloat(region.cornerRadius) * scale)
        context.fill(path, with: .color(hue.opacity(Shade.companion.share(level: shaded.shade))))
    }
}
```

Same geometry, same shade rule (`Shade.share`), two native draw calls. The figure is hidden from TalkBack/VoiceOver; the list beside it carries the same numbers as text.

## 5. Repeat and the Today-card Start (D5, D6)

There is **one start path** (M05's `WorkoutRepository.startLocked`). M07 adds a new *source* (`WorkoutSource.TODAY_CARD("today_card")`) and a new *plan*, not a new way to write a workout. `StartPlanner.kt` turns a request into a plan:

- **Repeat (D6):** the finished workout's live exercises in position order, each with `plannedSets` = its completed-set count. Weights and reps are *not* copied; they come from the normal progression rule, so a repeat suggests the next step up (62.5 kg after 60 kg x 12). Hidden catalog exercises are marked unavailable; if all are gone the result is NotFound.
- **Today card (D5):** a chain that falls down to the first thing that works:

```kotlin
private fun todayPlan(request: StartRequest): StartPlan =
    request.programId?.let(::visibleProgram)?.let { programPlan(request.source, it) }   // 1. a visible program of the split
        ?: request.fromWorkoutId?.let { repeatPlan(request.source, it) }                // 2. repeat the latest of that split
        ?: StartPlan(request.source, null, null, emptyList())                          // 3. empty "<Split> day"
```

`todayStart(split, location, level)` picks the program (matching the profile's location, then level) when drawing the card, and `todayPlan` re-checks when you tap, so a program hidden or a workout deleted in between falls down the chain instead of crashing. Empty titles come from `splitDayTitle`: "Push day", "Pull day", "Leg day".

## 6. Delete = tombstones + outbox + PR replay (D4)

You never `DELETE` a workout row: other phones must learn about it. `WorkoutRepository.deleteWorkout` (one transaction, under the repository lock):

```kotlin
private suspend fun deleteLocked(workoutId: String): Boolean = write { now ->
    val workout = workouts.workoutById(workoutId).executeAsOneOrNull()
        ?.takeIf { !it.deleted && it.ended_at != null } ?: return@write false
    ...
    tombstoneRows(workout, now)                 // sets, exercises, workout: deleted = 1 + outbox "delete" row each
    exercises.forEach { ...tombstoneRecord(...) // its personal records too
        replayLaterRecords(workout, exerciseId, ...) }   // later workouts recompute is_pr from what is left
    true
}
```

- **Tombstone** = `deleted = 1` (a soft delete). **Outbox row** with op `delete` = "tell the server". The Today/History Flows already filter `deleted = 0`, so the numbers drop at once.
- **PR replay**: if the deleted workout held your 100 kg PR, later workouts are replayed against what came before, so their `is_pr` flags and records are what they *would have been*. Reuses the existing `replayRecords` logic.
- Afterwards `sync.requestSync(immediate = false)` is called.

**"Delete wins" on the server.** In `SyncRepository.kt`: if the row on the server is already a tombstone, a push that edits it changes nothing and is answered `applied`. Ids are never reused, so a delete is final.

**Why a pulled row cannot bring a deleted workout back.** Two guards:
1. The engine does **push before pull** (M06). Our tombstone goes up first, so the server version is already deleted when we pull.
2. If the delete has not been sent yet, `SyncLocalStore.applyPage` skips any pulled row whose id is still in the outbox: `row.id in pending -> Unit` ("the unsent local change wins").

Together: an unsent delete is protected locally, a sent delete is a tombstone everywhere.

## 7. No server or DB change: why

Server/Postgres layer: **nothing**. M06's `training.*` tables already hold `workout`, `workout_exercise` and `workout_set` with `deleted` and `server_version`, and `POST /v1/sync/push` already accepts `delete` ops (`app_api` can never SQL-`DELETE`, only tombstone). The dashboard is a *read-side* feature on the phone's SQLite. The one phone-side schema consideration was an index: `ix_workout_state ON workout(deleted, ended_at, started_at)` from migration 3 already serves the new queries (see section 9), so no `4.sqm` index was needed.

## 8. Store lifecycle

Stores are plain Kotlin classes that own a `CoroutineScope` and expose `close()`. Who calls it differs:

Android, `ui/today/TodayViewModel.kt`: the store comes from Koin (a `factory`, one per screen), and the ViewModel only forwards:
```kotlin
override fun onCleared() = store.close()   // cancels the store's scope, so the DB observation stops
```
(Stores take `scope: CoroutineScope = MainScope()` last. The Android code does not pass `viewModelScope`; it closes the store in `onCleared` instead. That is the same cleanup `viewModelScope` would do.)

iOS, `Today/TodayModel.swift`:
```swift
isolated deinit { store.close() }   // Swift 6.2: runs on the main actor, so it may touch `store`
```

**Why a confirmed delete is `UNDISPATCHED` + `NonCancellable`** (`HistoryDetailStore.confirmDelete`):
```kotlin
scope.launch(start = CoroutineStart.UNDISPATCHED) { withContext(NonCancellable) { workouts.deleteWorkout(id) } }
```
Problem: you tap Delete and immediately leave the screen. On iOS `deinit` calls `store.close()` which cancels the scope. A normal `launch` may not have started yet, or is cancelled midway, so the user confirmed a delete that never happened. Two fixes combined:
- `UNDISPATCHED` runs the coroutine body *right now* on the calling thread until its first suspension, instead of queueing it; so it is already running before any `close()` can arrive.
- `NonCancellable` makes the part after that first suspension ignore cancellation, so the transaction finishes.

Small example:
```kotlin
val scope = CoroutineScope(Dispatchers.Default)
scope.launch { save() }; scope.cancel()                       // save() may never run
scope.launch(start = CoroutineStart.UNDISPATCHED) { withContext(NonCancellable) { save() } }
scope.cancel()                                                // save() already started, and cancel can't stop it
```
Use it only for short "the user said yes" writes, never for long work.

## 9. Performance

We never load all history. Two tools:

**1. `EXPLAIN QUERY PLAN`** asks SQLite how it will run a query. `SEARCH workout USING INDEX ...` is good (jumps via an index); `SCAN workout_set` is bad (reads every row; with 3 years of data ~24,000 sets that is slow). `HistoryRepositoryTest` seeds ~3 years (~1,000 workouts, 24,000 sets), runs `EXPLAIN QUERY PLAN` on the three queries and **fails if any plan has `SCAN workout_set` or a non-index SCAN**. It is a test, so a future edit that kills an index breaks the build, not the user's phone.

**2. Growing-limit paging** instead of Paging 3. `HistoryStore` keeps `limit` in a `MutableStateFlow` (start 30); when the list nears its end it does `limit += 30` and the query is re-subscribed with the bigger `LIMIT`:
```kotlin
fun loadMore() { if (state.value.canLoadMore) limit.update { it + PAGE_SIZE } }
// canLoadMore = rows.size >= limit
```
Why not Paging 3? Paging 3 is Android-only (we need one shared store for iOS too), and our list is *live*: a sync pull or a delete must change it in place. With a growing `LIMIT` over a `Flow`, every change just re-emits the same top-N newest. The query is cheap because it is index-backed and the page is small. Trade-off: a very long scroll re-reads N rows each time; fine for hundreds of workouts, and we can revisit with keyset paging if needed.

## 10. Review lessons

- **Compute one value in one shared function.** The history *detail* screen computed its "split" (Push/Pull/Legs) separately from the list row and the Today strip. A workout whose program was hidden showed one split in the list and another in the detail. Fix: detail reads the program split through the same lookup (`HistoryRepository.programSplit`) and `TrainingStats.workoutSplit` rules. *Rule: when two screens show the same number, there must be one function, in `shared`, that both call; then a mismatch is impossible instead of unlikely.*
- **Move a test id, grep `e2e/`.** The Today tab got longer, so some ids (for example the dev server card's `today_server_version`) moved below the fold. Maestro flows that asserted them started failing. Fix: flows wait for the new landmark `today_screen` and scroll to the card where needed (`subflows/server_version.yaml`). *Rule: after moving or renaming a test id, `grep -rn "<id>" e2e/` before you push.*
- Small ones: a Today row counts a set once; detekt size limits split `StartPlanner.kt` out of `WorkoutRepository`; a mutation check (break the code, see the test fail) is needed for every new rule.

## 11. Try it yourself

Run from the repo root (these use Gradle, so run them when no other build is running):

```sh
./gradlew :shared:jvmTest --tests "app.yeahbuddy.rules.TrainingStatsTest"        # DST, zones, window, streak
./gradlew :shared:jvmTest --tests "app.yeahbuddy.history.HistoryRepositoryTest"   # Flow re-emits + EXPLAIN QUERY PLAN
./gradlew :shared:jvmTest --tests "app.yeahbuddy.workout.WorkoutRepositoryDeleteTest"
./gradlew :shared:allTests                                                         # everything in shared
```

Experiments:
1. In `TrainingStats.windowStartMs`, replace `startOfDayMs(...)` with `nowMs - days * 24 * 3600_000L`. Run `TrainingStatsTest`: the Berlin DST tests fail. That is the whole reason for section 2.
2. In `History.sq`, drop the `s.completed_at IS NOT NULL` condition: planned-but-unlogged sets inflate the volume.
3. In `HistoryDetailStore.confirmDelete`, change `launch(start = UNDISPATCHED) { withContext(NonCancellable) {...} }` back to plain `launch`, then run `HistoryDetailStoreTest`.

## 12. Quiz

1. Why does the dashboard store no "sessions this week" counter?
2. Why is the window built with `atStartOfDayIn(tz)` and not `now - 168 h`?
3. A phone stays open overnight. What makes the strip roll over, and why must each recompute call `calendar.now()` again?
4. You delete a workout offline, then a sync pull arrives. Name two reasons it does not come back.
5. Why does `confirmDelete` use `UNDISPATCHED` and `NonCancellable`?

<details>
<summary>Answers</summary>

1. A stored counter can drift from the log (sync pull, delete, unit change). Recomputing from the workout rows through SQLDelight `asFlow()` (like Room's invalidation tracker) means the number is always the log.
2. DST days are 23 or 25 hours long, so 168 hours back is not local midnight 7 days ago. Calendar days from `atStartOfDayIn(tz)` are always right.
3. The `LocalCalendar.midnights()` ticker (delay to the next local midnight, plus `onResume()`). Each recompute re-reads the clock, otherwise a workout finished after the tick looks like it is in the future and is dropped.
4. Push runs before pull, so the server already has the tombstone; and `applyPage` skips any pulled row whose id has a pending outbox entry. Also, on the server a tombstone wins over any later edit.
5. The user may leave the screen right after the tap (iOS `deinit` calls `close()`, cancelling the scope). `UNDISPATCHED` starts the write immediately, `NonCancellable` lets it finish after cancellation.

</details>
