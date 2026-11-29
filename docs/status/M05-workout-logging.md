# M05 — Workout logging (offline)

**Status:** 🟢 Done · **Launch?** Yes · **Started:** 2026-11-24 · **Done:** 2026-11-24

**Done when:** A full workout is logged in airplane mode, and the next session suggests the right weight.

See `../MILESTONES.md` for scope. Design detail: `../text/*.txt`.

## Checklist

### Shared (KMP)
- [x] SQLDelight: workouts, workout_exercises, sets, personal_records, user_exercise_settings
- [x] Rules: progression, PR detection, calories (unit-tested)
- [x] Session store (active workout state)

### Android
- [x] Start-workout button, full-screen session + mini bar
- [x] Log a set in < 3s, rest timer 90s/60s + lock-screen alert
- [x] Start from a program, PR celebration, finish summary

### iOS
- [x] Same screens in SwiftUI + local notification for rest timer

### Tests
- [x] Rule tests in commonTest, session store tests

## Learn (try `/explain <topic>`)
- SQLDelight vs Room
- Business rules in shared code
- Local notifications

## Log
- 2026-11-24 — 🟡 In progress: parallel with M04
- 2026-11-24 — Android 5c built (rest sheet, PR celebration, finish sheet, summary, notification pre-prompt, exercise detail history + Add to workout, expanded + tabletop session). Still open on Android: lock-screen alert + < 3 s timing on a device (E2E, step 7) and program start with real programs (none bundled yet).
- 2026-11-24 — Step 7 E2E (Android, dark, `./scripts/e2e.sh`: 10/10 flows green incl. M04's). `workout_offline_progression` = the Done-when: airplane mode, 3 × 60 kg × 12 → summary 2,160 kg "estimated" → next session suggests 62.5 kg, "Last time 60 × 12". Complete set → rest/notification in 20–300 ms (adb + logcat; < 3 s). `workout_program_pr_resume`: test "Pull" program (git-ignored local seed, the owner's programs aren't written yet) → Gym → set 1 → rest notification "Next: … 40 × 10" → app killed → mini bar + rest back → PR celebration + PR in summary. Lock screen (manual, Pixel8_API34): 60 s rest, screen locked, "Rest done" alert 52 ms after 0:00 with sound + buzz. iOS screens built + unit-tested; iOS E2E waits for the pre-launch run (speed rule). Fixed: Programs list never synced the catalog; PR celebration hidden under the rest scrim (and from TalkBack); an open workout stayed readable by TalkBack behind the re-consent prompt.
- 2026-11-24 — 🟢 Done
