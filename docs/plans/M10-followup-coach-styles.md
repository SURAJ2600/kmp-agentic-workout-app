# M10 follow-up — Coach styles (replace the tone slider)

**Asked by the owner, 2026-11-26** (during M11). **Build:** right after M11 merges to `main` (both touch `CoachPrompt.kt`).
**Status:** decided, not planned in detail yet — run a planner on this file first.

## What the owner wants
The tone should be a *kind of person*, chosen by the user, each with a short description:
friend, motivator, a real coach who pushes you, an "orderer" (drill sergeant), a teacher.

## Decisions (the owner, 2026-11-26)
1. **Five coach styles, each with a one-line description** (and a sample line in the preview):

   | key | Name | Description | Sample line |
   |---|---|---|---|
   | `friend` | Friend | Warm and fun. Cheers every win, big or small. | "Look at you go! Every rep counts." |
   | `motivator` | Motivator | High energy. Keeps you going when it gets hard. | "You're stronger than you think. One more!" |
   | `coach` | Real coach | Honest and demanding. Pushes you and explains the plan. | "Good. Now two more sets, same weight, clean reps." |
   | `drill_sergeant` | Drill sergeant | Short orders. No excuses, all respect. | "Move. Three more sets. No shortcuts." |
   | `teacher` | Teacher | Patient. Explains form and the why behind each step. | "Slow down the lowering part — that's where you grow." |

   Names/descriptions are a draft — show the owner the final copy in the plan's question batch.
2. **Remove the Gentle–Tough slider.** The style decides how hard the coach pushes.
3. **Changeable later:** a **Profile → Coach** row to change style (and name/emoji). Reset/delete chat stays in M17.

## Notes for the planner (what exists today, M10)
- `companion.persona_presets` (V012): 4 rows — `coach`, `hype_friend`, `calm_mentor`, `drill_sergeant`; `sample_lines` = exactly 3 lines ordered gentle/balanced/tough (CHECK); admin can edit prompts (version bump).
- `companion.companions.tone smallint 0–100 NOT NULL`; shared `CompanionRules.toneBucket` (0–33 / 34–66 / 67–100) picks the sample line; `CoachPrompt.kt` adds a tone sentence.
- Setup UI: Android + iOS companion setup screens (persona picker + tone slider + preview); copy in shared `CompanionText` (`TONE_GENTLE`, `TONE_TOUGH`).
- Migration: next free number after M11 (M11 took **V014**). Never edit V012 — add a new migration: map `hype_friend → friend`, `calm_mentor → teacher`, add `motivator`; relax `sample_lines` to 1 line or keep 3 and use the middle one; stop reading `tone` (keep the column with a default, or drop it in the same migration — planner decides, with existing-row handling).
- Keep `persona_version` behaviour (chat messages record which prompt version answered).
- Old apps (M10 build) send `tone` — server must keep accepting it (ignore) so they don't break.
- E2E: update `companion_plan_start` flow (setup step) — Android dark only.
