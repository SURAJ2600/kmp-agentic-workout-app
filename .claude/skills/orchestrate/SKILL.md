---
name: orchestrate
description: YeahBuddy's build flow — plan → (ask the owner only if there are doubts) → execute → code review + security review → executor fixes → final E2E with screenshots and design check → status, learning docs (journal + topic guide + handbook), handover, commit → plain-text handover chat with the owner. Use when the owner says "orchestrate M02", "work on <milestone/feature>", "plan and build …", "pick the next milestone", "/orchestrate", or night mode builds a milestone. Project version of the owner's personal orchestrate skill (that one stays for his other repos).
---

# orchestrate (YeahBuddy)

`$ARGUMENTS` = a milestone id (`M02`), "next" (use `python3 .claude/skills/milestone-status/status.py next`), or a feature sentence.

Rules come from `CLAUDE.md` (Definition of done, Git, conventions) and the project skills. Agents live in `.claude/agents/` (project versions of planner, executor, reviewer, qa-tester). If one isn't in the available agent list (added mid-session), spawn `subagent_type: "general-purpose"` with `model: opus` and paste that agent file's body as the start of the prompt.

| Phase | Who | Changes code? |
|---|---|---|
| Plan | `planner` | no |
| Doubts → the owner | main session | — |
| Execute (+ fixes) | `executor` | yes — local commits only |
| Review + security review | `reviewer` | no |
| Final E2E + design check | `qa-tester` ×3 (lead + iOS + Android in parallel) | tests/flows/evidence only |
| Status, learning docs, handover, commit, handover chat with the owner, ask before merge/push | main session | docs only |

## Usage gate (the owner, 2026-11-17) — before every agent batch
Run `python3 .claude/skills/night-mode/night.py usage` before spawning each executor batch, reviewer or QA run:
- `ok` → continue. `pause` (5-hour ≥ 80%) or `stop` (weekly ≥ 80%) → stop, tell the owner the numbers, wait.
- `unknown` (no file, or older than 2 h — e.g. inside Orca the status line doesn't run) → ask the owner to check `/usage` and tell you the numbers; continue only if both are below 80%.
Keep 20% of the plan for the owner's own work.

## Local-only (until launch prep)
**Local-only until launch prep (the owner, 2026-11-17):** no cloud accounts yet (domain, GCP, Firebase projects, Sentry, stores, RevenueCat, OpenRouter, Resend). Build every milestone locally with stand-ins (Docker Postgres, Firebase Auth emulator, Mailpit, fakes/test keys); move any item that needs a real account into `docs/status/M19-launch.md` › "Cloud setup (deferred)" instead of blocking the milestone.

## 0. Set up (main session)
1. Scope: for a milestone, read its section in `docs/MILESTONES.md` and its checklist `docs/status/Mxx-*.md`; for a feature sentence, find the milestone it belongs to.
2. Branch `mxx/<slug>` from up-to-date `main` (`git switch main && git pull && git switch -c m02/accounts`). Confirm `git config user.email` is `<your-email>`.
3. `python3 .claude/skills/milestone-status/status.py set Mxx in-progress "orchestrate: planning"`.

## 1. PLAN — planner
Spawn `planner` with: the milestone/feature, its checklist, decisions already made, branch, and "plan only". It returns a plan with steps, tests, edge cases, security, gaps, **Doubts / decisions for the owner**, local-vs-owner classification of every item, and a "How it works" lesson.

**Check the plan before using it:** spot-read 1–2 `path:line` claims; drop anything out of scope. Save it to `docs/plans/Mxx-<slug>.md`.

## 2. DOUBTS — ask only when needed (the owner's rule, 2026-11-16)
- **Plan has doubts, decisions, or anything only the owner can answer** (product/copy/pricing/billing, scope, cloud accounts, a contradiction in the docs) → ask with `AskUserQuestion` (recommended option first) and wait. Update the plan with his answers.
- **No doubts** → show the owner a compact plan summary (steps table · edge cases · security · lesson) and **go straight to execute** — no approval stop.
- Night mode: never asks; follows the night-mode skill's conservative-default rule and lists decisions in the night report.

## 3. EXECUTE — executor
Spawn `executor` with the plan steps verbatim (ordered batch, "one commit per step"), branch, milestone id, decisions. Independent steps (disjoint files) may run as parallel executors; then the main session runs `/simplify` once over the combined diff. **Parallel lanes (M03 lesson):** create each lane's worktree yourself from the milestone branch (`git worktree add .claude/worktrees/<lane> -b mxx-<lane> mxx/<slug>`) and tell the executor to work there — `isolation: worktree` starts from `main`. Keep one lane per executor small enough (a security-heavy lane froze at ~560k tokens): split auth core and editors. Merge lanes back with `--no-ff`, re-run the combined scoped gates, then `git worktree remove`.
**Verify yourself:** `git log`/`git diff` each step, re-run the gates from `CLAUDE.md` › Commands, compare numbers. A wrong or out-of-scope step → send it back with the correction.

## 4. REVIEW — reviewer (code review + `/security-review`)
Spawn `reviewer` with: branch, commit range `main..HEAD`, plan, decisions, executor deviations, risks to check. It runs its own review **and** the `security-review` skill; if that skill couldn't run, the main session runs `/security-review` itself.
**Check each 🔴/🟡 yourself** (read the `path:line` or write the failing test). Real findings →

## 5. FIX — executor again
Spawn `executor` in **fix mode** with the confirmed findings (each with its proving test). It fixes, adds the tests, runs the gate, commits (`fix(Mxx): …`). If any 🔴 was fixed, re-run the `reviewer` on the new commits only. Tell the owner each finding: what was wrong · how it was fixed · how to avoid it next time.

## 6. FINAL E2E — qa-tester (pre-approved for local devices)
**Speed rules (the owner, 2026-11-18, see CLAUDE.md › Definition of done 5): during milestones ONE qa-tester, Android only, dark only, 2–3 flows — no lead/device split, no iOS device agent.** The iOS + Android × light + dark parallel setup below is used only for the single pre-launch run after all launch milestones.
**Boot check first (M03 lesson):** before spawning QA, run `./scripts/dev-up.sh` and curl `/readyz` + `/v1/config` — unit tests don't run the real `module()`, so a start-up crash only shows here.
**Scope first (the owner, 2026-11-17):** run `.claude/skills/e2e/scope.sh main`. Spawn device agents only for the platforms it lists (`ios`, `android`); `web` → Playwright only; `api` → server smoke only; `none` → skip E2E entirely (unit tests + lint already ran) and go to FINISH. Only one platform listed → no lead/device split, one qa-tester does it.
Three stages, each `qa-tester` told its **role**:
1. **Lead** (`role: lead`, one agent): test matrix, unit-test gaps, web (Playwright) and server/DB checks; starts ONE local stack detached (Docker Postgres + server), builds both apps, boots the iOS simulator and the Android emulator, installs both, then returns **`STACK READY`** with the device case list, each device id, and whether seeds are **platform-isolated** or **global**.
2. **Devices** — spawn `role: device, platform: ios` and `role: device, platform: android` **in the same message** (parallel), each with the lead's case list and its device id. Each runs its platform × light + dark, the design check for every touched screen, and the "Done when" demo. Platform-isolated seeds → each runs freely. Global seeds → **lockstep**: the main session seeds state N, tells both "test state N", waits for both, then N+1.
3. **Merge + clean up** — the main session merges `QA-REPORT-ios.md` + `QA-REPORT-android.md` + the lead's report into `~/Desktop/QA-findings/<Mxx>/QA-REPORT.md`, then resumes the lead to reset seeds, stop the server and devices, restore themes.
If concurrent Maestro runs collide (driver ports, `--device` ignored), run the two device agents one after the other and say so — don't fight it.
A ❌ bug → back to step 5 (executor fix mode), then re-run only the failing cases on the affected platform. **Open the key screenshots yourself** (both platforms, both themes) before accepting PASS.

## 7. FINISH — main session
1. Tick the checklist items that are truly done; `status.py set Mxx done` (refused unless all ticked) or `blocked "<exactly what the owner must do>"`.
2. **Learning docs — MANDATORY, never skipped (the owner, 2026-11-27).** Applies to every milestone AND every follow-up piece of work (e.g. a feature change like "coach styles", a big fix). `build-journal`: append the layer-by-layer entry to `docs/learn/BUILD-JOURNAL.md` (shared / Android / iOS / server-DB / infra, gotchas, commands, QA evidence), create or update the matching topic guide in `docs/learn/` (with a short quiz), `python3 docs/learn/build-handbook.py`. The work is not "done" until these are committed.
3. **Handover for this milestone — MANDATORY (the owner, 2026-11-27).** Update `docs/HANDOVER.md`: header (date, what just finished, merge/push state), §0 "Start here" (what's done, what's in flight on which branch/worktree, exactly what's left and the next step), §1 status line for this milestone, reserved migration numbers, open items/owner-items, lessons. Commit it with the docs (`docs: handover - …`).
4. `pre-commit-check` once more (**full gate — the one full run of the milestone**; earlier steps run only scoped checks), commit docs/status/journal/handover (`docs(Mxx): status → …`).
5. **Then chat with the owner — MANDATORY (the owner, 2026-11-27).** In the chat (not just files): a plain-text handover summary — what was built and why, gate numbers, QA verdict + key screenshots, findings fixed, which learning docs were updated (paths), what's left, owner-items, cost table. Then **stop and talk**: ask what he didn't understand, answer in plain text, step by step, one example at a time, Android analogies (re-explain differently if he's still confused). **Ask before merging, pushing or opening a PR** (never in night mode).
6. **Lesson + quiz (the owner, 2026-11-18):** as part of that chat, offer a lesson on how this milestone works. If yes: teach it layer by layer in simple words with Android analogies, then check his learning with questions (a few at a time, feedback on each answer, re-explain misses). Skip in night mode — offer it in the morning report instead.

## Testing approach (the owner, 2026-11-18)
No TDD: implement, then unit-test the logic; verify behaviour with change-scoped UI E2E + screenshots. Mutation checks only for security/money-critical code (auth, permissions, App Check, rate limits, idempotency, credits, billing).

## Cost
After every agent: `💰 <agent> (<model>) · <tokens> · <tool calls> · <minutes> · ≈ $<x>` + one saving idea (rates and formula: `cost.md` in this folder). At FINISH: a table of all runs and the total; point the owner to `/cost` for the main session.

## Never
Planner and reviewer never write; executor never pushes; no agent touches cloud consoles, stores, billing, real API keys or production; product/copy/pricing decisions go to the owner; no Claude co-author lines anywhere.
