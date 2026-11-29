# M07 — Today dashboard & history

**Status:** 🟢 Done · **Launch?** Yes · **Started:** 2026-11-25 · **Done:** 2026-11-25

**Done when:** The dashboard numbers match the logged workouts. (Play closed test + TestFlight moved to M19 — the owner 2026-11-25: release only after GCP + domain.)

See `../MILESTONES.md` for scope. Design detail: `../text/*.txt`.

## Checklist

### Android
- [x] Today card, week stats, muscle-balance body map
- [x] Estimated calories, history list + detail, repeat workout (+ delete, D4)

### iOS
- [x] Same screens in SwiftUI (unit tests + build; iOS E2E in the M19 pre-launch run)

### Tests
- [x] Stats calculation tests (TrainingStats/MuscleBalance/TodaySuggestion incl. DST, zones, streak; history/delete/repeat; E2E `today_dashboard_numbers`, `history_repeat_delete`, `sync_two_devices`)

## Learn (try `/explain <topic>`)
- Derived data from local DB
- Play testing tracks (moved to M19 with the closed test)
- Guide: `docs/learn/derived-data-from-local-db.md`

## Log
- 2026-11-25 — 🟡 In progress: plan approved; worktree m07
- 2026-11-25 — Done-when proven on Android (dark): logged 60×12×3 + 60×12×2 → Today 2 sessions · 3,600 kg · chest/shoulders 5 sets → lb 7,937; history repeat/delete; phone B after sync shows Push day + 3 sets. Regression 13/14 then fixes → targeted 5/5. Evidence `~/Desktop/QA-findings/M07/`.
- 2026-11-25 — 🟢 Done: Done-when proven on Android; CI command green
