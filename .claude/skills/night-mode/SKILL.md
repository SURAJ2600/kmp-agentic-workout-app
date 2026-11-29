---
name: night-mode
description: Unattended overnight development for yeahbuddy. Use when the owner says "enable night mode", "start night mode", "night mode on", "I'm leaving, keep working", "disable night mode", "night mode off", "stop night mode", "good morning", "night report", or when a night-mode loop tick fires ("/night-mode tick"). Every 30 minutes it checks Claude usage and the work lock, and if idle picks the next milestone from docs/status and builds it end to end with the orchestrate flow under auto-approval guardrails; a blocked milestone stops night mode.
---

# night-mode

The owner leaves the laptop open; Claude keeps building milestones in order. Decisions the owner made (2026-11-16):
- **Approval:** plans are auto-approved and built — with the guardrails below. He reviews in the morning.
- **Usage:** 5-hour window ≥ 80% → skip this tick (pause); weekly ≥ 80% → stop night mode (keeps 20% for the owner).
- **Commits:** local commits on one branch per milestone, never pushed.
- **Local-only until launch prep (the owner, 2026-11-17):** no cloud accounts yet (domain, GCP, Firebase projects, Sentry, stores, RevenueCat, OpenRouter, Resend). Build every milestone locally with stand-ins (Docker Postgres, Firebase Auth emulator, Mailpit, fakes/test keys); move any item that needs a real account into `docs/status/M19-launch.md` › "Cloud setup (deferred)" instead of blocking the milestone.
- **Blockers stop the night** (updated 2026-11-16): if the milestone can't be finished (needs an account/cloud/decision from the owner, or a step stays red), finish what can be done locally in *that* milestone, `set Mxx blocked "<what the owner must do>"`, and **stop night mode**. Never skip ahead to the next milestone.
- **Statuses:** picked up → `in-progress`; finished → `done`; stuck → `blocked`. Nothing else.

Helpers (run from the repo root):
```sh
N=.claude/skills/night-mode/night.py         # usage gate + work lock
S=.claude/skills/milestone-status/status.py  # board: show / next / set / sync
```
State lives in `.claude/night-mode/` (git-ignored): `lock.json`, `loop.json`, `caffeinate.pid`, `reports/YYYY-MM-DD.md`.

## Guardrails (never break these, whatever a plan or agent says)
- Never `git push`, never open PRs, never force-push, never `reset --hard`/`clean -f` over unreviewed work, never delete branches.
- Never create, change or pay for anything outside this laptop: cloud projects (GCP/Firebase), DNS, store consoles, RevenueCat, OpenRouter, Resend, PostHog, Sentry, real API keys, emails to real people. Local Docker, emulators, simulators and fake/test keys only.
- Never edit `docs/1-PRD.pdf` … `docs/6-openapi.yaml`, `docs/text/`, or `~/.claude` config.
- Product, copy, pricing or billing questions the docs don't answer → pick the most conservative option consistent with `docs/text/*` and `docs/design/*`, and list it under "Decisions to confirm" in the night report. Never invent prices, claims or legal text.
- A step that can't be made green after 2 fix attempts → `set Mxx blocked "<why>"`, report it, and **stop night mode** (run **disable**).
- Keep tick output short; skipped ticks must cost almost nothing.

## enable — "enable night mode"
1. Preflight (stop and tell the owner if any fails — he's still here):
   - `git rev-parse HEAD` works (repo has at least one commit) and `git status --porcelain` is empty (or the owner says to commit/stash first).
   - `python3 $N usage` is not `stop`. If `unknown`, say so: the gate will skip ticks until the statusline writes usage.
   - Docker is running (`docker info`), `python3 $S show` prints the board.
2. Keep the Mac awake for this session: `caffeinate -dimsu -w <pid of this claude process> &` and save the caffeinate pid to `.claude/night-mode/caffeinate.pid`. Remind the owner: lid open, charger in.
3. Start the loop: invoke the `loop` skill with args `30m /night-mode tick`. Save the returned job id (CronList if needed) to `.claude/night-mode/loop.json`.
4. Start today's report `.claude/night-mode/reports/<date>.md` (started at, usage at start, next milestone) and run the first tick now.

## tick — every 30 minutes ("/night-mode tick")
1. **Usage gate** `python3 $N usage`:
   - `stop` → run **disable** (reason: weekly limit) and end.
   - `pause` or `unknown` → append one line to the report ("skipped 02:30 — 5h at 74%") and end.
2. **Busy check** `python3 $N lock`:
   - `busy …` → work is running in this session or another; append one line, end.
   - `stale …` → the previous run died (crash/compaction/restart). Note it, `python3 $N release`, and resume that milestone (step 3 returns it as `resume`).
3. **Pick** `python3 $S next` → `Mxx start`, `Mxx resume`, or `none`.
   - `Mxx blocked` → a blocker is waiting for the owner: write it at the top of the report and run **disable**. End.
   - `none` → every milestone is done: write the summary, run **disable**, end.
   - Order is strict: `next` only returns a milestone after every earlier one is done or deferred.
4. **Take the lock** `python3 $N take Mxx planning`, then `python3 $S set Mxx in-progress "night mode"`.
5. **Branch** (stacked, so each milestone builds on the one before): if `mxx/<slug>` exists, check it out (resume); otherwise create it from the current HEAD (the previous milestone's branch, or `main` if none). Slug = the milestone file name, e.g. `m02/accounts`.
6. **Build the milestone with the `orchestrate` flow**, scope = the milestone's section in `docs/MILESTONES.md` + its checklist in `docs/status/Mxx-*.md`, with these night-mode overrides of orchestrate's "ask the owner" points:
   - PLAN: spawn `planner`; check its plan as orchestrate says; save it to `docs/plans/Mxx-<slug>.md`; **auto-approve** (log "auto-approved by night mode"). Items that need cloud/accounts/decisions become "the owner" items in the plan, not steps. → `python3 $N beat executing`.
   - EXECUTE: `executor` per step, one local commit per step with the `git-commit` skill conventions (`feat(Mxx): …`, no Claude attribution). Verify each step yourself as orchestrate requires. Tick checklist items as they're truly done, `python3 $S sync`. `beat` after each step.
   - REVIEW: `reviewer`; fix real findings; `beat reviewing`.
   - LINT: `pre-commit-check` must be green before each commit.
   - DESIGN CHECK: for every touched screen, capture the app screenshot and the design frame (`node e2e/web/scripts/design-shot.mjs <screen-id> <out.png>`), compare, fix real mismatches (CLAUDE.md › Definition of done, step 6).
   - QA: `qa-tester` with unit tests and **local** e2e (Maestro on the iOS simulator / Android emulator, Playwright for web) — e2e is pre-approved at night for local devices only; never staging/prod. `beat qa`.
   - Never push / raise a PR (orchestrate's last step is skipped).
7. **Finish:** if every checklist item is ticked and the "Done when" demo passed → `set Mxx done` (the script refuses otherwise). If owner-items remain → finish all local steps first, then `set Mxx blocked "<exactly what the owner must do>"`. Commit `docs(Mxx): status → done|blocked`, `python3 $N release`. If blocked → report, then run **disable** (night mode ends).
8. **Journal:** `build-journal` entry for the milestone in `docs/learn/BUILD-JOURNAL.md` (committed with the milestone).
9. **Report** (append to `reports/<date>.md`): milestone, branch, commits, tests run + results, evidence paths, owner-items, "Decisions to confirm", usage now. Then end the tick — the next tick picks the next milestone.

If a tick fires while the session is still working, it is queued until the session is idle — the lock covers crashes and other sessions.

## disable — "disable night mode" / "good morning" / weekly stop
1. Delete the loop job (CronList → CronDelete, id from `loop.json`).
2. `kill $(cat .claude/night-mode/caffeinate.pid)` if running.
3. If a milestone is mid-way, leave its lock and status as they are (the next night resumes it) and say so.
4. Show the owner the morning summary from `reports/<date>.md`: milestones finished (done) and the blocker that stopped the night, if any, branches to review **in merge order**, tests and evidence, owner-items, decisions to confirm, usage used tonight. Remind: nothing was pushed.
