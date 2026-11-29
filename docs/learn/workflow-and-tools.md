# How work gets done — Definition of done, milestones, skills, git, E2E and night mode

A guide for the owner. It explains the **process** around the code: the rules in `CLAUDE.md`, the project skills in `.claude/skills/`, how milestones and status work, git rules, E2E tests, night mode — and, for each, **how to do it by hand without Claude**.

The code side is in [kmp-project-guide.md](kmp-project-guide.md) (§7 "Building a new feature" is the short version of this guide's pipeline).

> **Today vs target.** Some steps of the pipeline can't run fully yet: lint tools (Spotless/ktlint, detekt, SwiftLint/SwiftFormat) are **not set up** (M01 item), there is no CI yet (M01), and the only E2E flows are one Maestro smoke flow and one Playwright spec. The process below is the target; where a tool is missing, the rule is "report it as a failure, don't skip silently" (`pre-commit-check` skill).

---

## 1. Claude Code features we use, in simple words

| Feature | What it is | Where in this repo | Android analogy |
|---|---|---|---|
| **`CLAUDE.md`** | A file Claude reads at the start of every session: project facts and rules | `CLAUDE.md` (project), `~/.claude/CLAUDE.md` (your personal one) | A README the IDE enforces |
| **Skill** | A folder with `SKILL.md` (instructions + a `description`). Claude loads it automatically when your request matches the description, or you call it as `/name` | `.claude/skills/*/SKILL.md` (project), `~/.claude/skills/` (personal, every repo) | A checklist/playbook a senior dev follows for one kind of task |
| **Subagent** | A separate Claude with its own context window and limited tools, started for one job; returns a report | personal agents `planner`, `executor`, `reviewer`, `qa-tester` in `~/.claude/agents/` | A background worker thread with its own memory |
| **Plugin** | An installable bundle of skills/agents/hooks/MCP servers | `.claude/settings.json` › `enabledPlugins`: impeccable, frontend-design, figma | A Gradle plugin |
| **`/loop`** | Runs a prompt again on a timer (e.g. every 30 min) inside the session | used by night mode: `/loop 30m /night-mode tick` | `PeriodicWorkRequest` |
| **Statusline** | A script that draws the bottom line of Claude Code; it receives session data (incl. usage %) as JSON | `~/.claude/statusline.sh` (global) | A notification that updates itself |
| **Memory** | Notes Claude keeps between sessions | `~/.claude/projects/-Users-<you>-<project>/memory/` | SharedPreferences for Claude |
| **settings.json** | Config: plugins, env vars, permissions, hooks | `.claude/settings.json` sets `DO_NOT_TRACK=1` (Impeccable telemetry off) | `gradle.properties` |

---

## 2. The Definition of done (10 steps)

From `CLAUDE.md` › *Definition of done*. A piece of work (feature, milestone step, fix) is **not done until every step is green**, in this order:

| # | Step | What happens | Skill / tool | By hand |
|---|---|---|---|---|
| 1 | **Plan** | Scope, steps, tests, design screens touched (`s-today` …) | orchestrate › planner | Write `docs/plans/Mxx-<slug>.md` yourself |
| 2 | **Build** | Code following the architecture/UI skills | kmp-architecture, compose-ui, swiftui-ui | Read those SKILL.md files as checklists |
| 3 | **Unit tests** | Written with the code; shared + server + platform green | unit-testing | `./gradlew :shared:allTests :server:api:test` |
| 4 | **Lint** | Format + detekt/SwiftLint + Android lint; required before every commit/PR | pre-commit-check | `./gradlew :androidApp:lintDebug` (others after M01) |
| 5 | **E2E** | Maestro on iOS sim + Android emulator; Playwright for web/admin. Pre-approved for **local** devices, never staging/prod | e2e (+ personal mobile-e2e/web-e2e) | `maestro test …`, `npm test` (§6) |
| 6 | **Design check** | Screenshot each touched screen, compare to the design frame | e2e › Design check | `node e2e/web/scripts/design-shot.mjs <id> out.png` ([design-system.md](design-system.md) §6) |
| 7 | **Verify end to end** | The milestone's "Done when" demo works phone → API → DB, evidence saved | qa-tester | Run server + app, do the demo, save screenshots |
| 8 | **Review** | reviewer agent + `/simplify` + `/security-review`; fix real findings | orchestrate › reviewer | Read your own diff: `git diff main...` |
| 9 | **Status** | Tick checklist items; `done` only when all ticked; `blocked` with what the owner must do | milestone-status | `python3 .claude/skills/milestone-status/status.py …` (§3) |
| 10 | **Journal** | Same session: entry in `docs/learn/BUILD-JOURNAL.md` + update topic guides | build-journal | Copy the template (§4) |

---

## 3. Milestones and status

- **Plan:** `docs/MILESTONES.md` — M01 … M19, each ships **one complete feature across all layers** (DB + API + shared + Android + iOS + web/admin). **No dates.** Order follows dependencies (M05 needs M03, etc.).
- **Live status:** `docs/status/` — one checklist per milestone (`M01-foundation.md` …) and the **board** `docs/status/README.md` (a Markdown table: id, feature, launch?, status, progress `n / total`, file).

| Status | Meaning | Effect on "what's next" |
|---|---|---|
| ⚪ `not-started` | nothing yet | returned as `start` when first in line |
| 🟡 `in-progress` | picked up | returned as `resume` |
| 🟢 `done` | **every** item ticked + "Done when" demo passed | skipped |
| 🔴 `blocked` | needs the owner (account, cloud, decision, a step that stays red) | **stops the queue** — nothing after it is picked |
| ⏸ `deferred` | postponed on purpose by the owner | skipped |

### `status.py` — never edit the board by hand
```sh
S=.claude/skills/milestone-status/status.py      # run from the repo root
python3 $S show                                  # board summary
python3 $S next                                  # "M01 resume" | "M02 start" | "M02 blocked" | "none"
python3 $S set M02 in-progress "building step 2/5"
python3 $S set M02 blocked "needs Firebase project — the owner"
python3 $S set M02 done                          # refused while any "- [ ]" is unticked
python3 $S sync                                  # recount ticked items into the board
```
How it works (`status.py`):
- It parses each board row with a regex (`ROW`) and counts `- [x]` vs `- [ ]` lines in the milestone file (`checklist_counts`).
- `set` rewrites the milestone file's `**Status:**` line, fills `**Started:**` / `**Done:**` dates, appends a dated line to the file's Log, and rewrites the board row — so file, board and log always agree.
- `next` walks the board **in order**: the first milestone that isn't done/deferred decides. That's why one blocked milestone stops everything after it.
- `done` is refused if `ticked < total`.

**By hand:** edit `- [ ]` → `- [x]` in `docs/status/Mxx-*.md`, then still run `status.py sync` / `set` (the script keeps the format the regex expects).

---

## 4. The build journal rule

`CLAUDE.md` step 10 + `.claude/skills/build-journal/SKILL.md`: after **any** piece of work, in the **same session**, append an entry to `docs/learn/BUILD-JOURNAL.md` (newest at the bottom) and update the matching guide (new library → its library table; new Docker service → `server-and-database.md`; new Mac tool → `mac-setup.md`; new UI pattern → `android-compose.md` / `ios-swiftui.md`; workflow change → this file). Every status change is paired with a journal entry.

Entry template (fill every section, "—" if a layer was untouched): `## YYYY-MM-DD · Mxx · title` → **Goal**, **Why this way** → *What we built, layer by layer* (contract/design, server, shared, Android, iOS, web/infra) → *Libraries & tools* table → *Commands we ran* → *Gotchas* → *Do it yourself (manual steps)* → *Verify*.

The point: you must be able to rebuild everything yourself from the journal.

---

## 5. Git rules

| Rule | Where it's written | Details |
|---|---|---|
| **Remote** | `CLAUDE.md` › Git | `git@github.com:<your-github-user>/yeahbuddy.git`, **private**, branch `main` |
| **Identity** | `CLAUDE.md` › Git | Repo-local `user.email = <your-email>` (not your global email). Check: `git config user.email`. Set once: `git config user.email <your-email>` (no `--global`) |
| **No AI attribution** | `CLAUDE.md`, `git-commit` rule 2 | Never `Co-Authored-By: Claude` / "Generated with Claude Code" in commits, PRs or tags |
| **Commit only when asked** | `git-commit` rule 1 | Finishing a task is not permission to commit |
| **Conventional Commits, milestone scope** | `git-commit` | `feat(M05): log a set offline`, `fix(M06): …`, `docs(M01): tick …`, `build(deps): bump ktor …`. Subject ≤ 72 chars, imperative, lower case, no full stop |
| **Branches** | `git-commit` › Branch naming | `m05/offline-set-logging` (milestone, zero-padded) or `fix/sync-retry-loop` |
| **Stage by name** | `git-commit` rule 3 | `git add path/a.kt path/b.kt` — never `git add -A` / `.` / `commit -a` |
| **Secrets check** | `git-commit` rule 4, `pre-commit-check` step 0.5 | Never commit `.env*`, `local.properties`, keystores (`*.jks`, `*.p12`, `*.p8`), real `google-services.json` / `GoogleService-Info.plist`, `build/`, `iosApp/iosApp.xcodeproj/`. Grep the diff: `git diff \| grep -nEi '(api[_-]?key\|secret\|password\|bearer [a-z0-9])'` |
| **No `--no-verify`, no force-push** | `git-commit` rules 6–7 | A failing hook is a real failure |
| **Lint before commit** | `CLAUDE.md`, `pre-commit-check` | Required gate |

**By hand, a normal commit:**
```sh
git switch main && git pull && git switch -c m01/tokens-generator   # branch
git status && git diff                                              # look
./gradlew :shared:jvmTest :androidApp:assembleDebug                 # check (pre-commit-check scoped by hand)
git add tools/tokens/Generate.kt androidApp/src/main/kotlin/…        # stage BY NAME
git commit -m "feat(M01): generate compose theme from tokens"        # message
git log -1 --format='%h %s'                                         # confirm
```
Push and PRs only when you decide: `git push -u origin HEAD`, `gh pr create --base main …`.

---

## 6. E2E testing

| Tool | Tests | Where | Run |
|---|---|---|---|
| **Maestro** | Android + iOS apps, one YAML flow for both (`appId: app.yeahbuddy`) | `e2e/mobile/flows/smoke_today.yaml` | `cd e2e/mobile && maestro test flows/smoke_today.yaml` |
| **Playwright** | The static `web/` site (desktop Chrome + Pixel 7), later the admin | `e2e/web/tests/landing.spec.ts`, `playwright.config.ts` | `cd e2e/web && npm install && npx playwright install chromium && npm test` |
| **Design check** | App screenshot vs design frame | `e2e/web/scripts/design-shot.mjs` | see [design-system.md](design-system.md) §6 |

- The smoke flow asserts only static texts ("YeahBuddy", "Server", "Refresh", "progression rule demo"), so it passes even with the server off. `scrollUntilVisible` because the offline error is long.
- Playwright's config starts `http-server ../../web -p 4173` itself (`webServer`) unless you set `BASE_URL`.
- Selector convention (target): same id on both apps — Compose `Modifier.testTag("today_refresh")` + `testTagsAsResourceId` on the root; SwiftUI `.accessibilityIdentifier("today_refresh")`; Maestro `tapOn: { id: "today_refresh" }`. Shared `TestIds` constants are an M01 item.
- Useful: `maestro hierarchy` (what Maestro sees), `maestro check-syntax flows/x.yaml`, `maestro record flows/x.yaml e2e/mobile/artifacts/x.mp4`, `npx playwright test --ui`, `npm run report`.
- Evidence (videos, screenshots, reports) goes to `e2e/mobile/artifacts/`, `e2e/web/test-results/`, `playwright-report/` — all git-ignored.
- Foldables/tablets: same flows on Pixel Fold AVD / iPad; Maestro can't change fold posture — use the emulator's posture control and note it.
- Natural-language E2E (Maestro AI, Midscene.js) is a **pending decision**, not adopted.
- **Speed rules (the owner, 2026-11-18):** during a milestone `./scripts/e2e.sh` runs **Android only, dark only**, and a milestone adds only 2–3 long flows (shared steps live in `e2e/mobile/flows/subflows/`, e.g. `start_guest.yaml`, `link_idp.yaml`, `accept_consent.yaml`). The **full gate** (lint + all tests + both apps) runs once per milestone. Both phones × both themes run once before launch: `./scripts/e2e.sh --all --both-phones --themes light,dark` (M19 checklist).
- **Checking the database after a flow (M02):** a Maestro flow can't run SQL, so `scripts/e2e.sh` runs `e2e/mobile/scripts/assert-user.sh <email|uid> <provider>` afterwards — it looks the uid up in the Auth emulator and checks `identity.users` in Docker Postgres.

---

## 7. Night mode, end to end

Night mode = you leave the laptop open, Claude keeps building milestones in order, unattended, under strict guardrails. Files: `.claude/skills/night-mode/SKILL.md`, `night.py` (usage gate + lock), `milestone-status/status.py`. Runtime state in `.claude/night-mode/` (git-ignored): `lock.json`, `loop.json`, `caffeinate.pid`, `reports/YYYY-MM-DD.md`.

```
 "enable night mode"
   │ preflight: repo has a commit, clean tree, usage not "stop", Docker up, board prints
   │ caffeinate (Mac stays awake) · /loop 30m /night-mode tick · start report · first tick now
   ▼
 ┌──────────────────────── every 30 min: tick ─────────────────────────┐
 │ 1 usage gate   night.py usage → ok | pause (skip tick) | stop (disable)│
 │ 2 busy check   night.py lock  → free | busy (skip) | stale (resume)    │
 │ 3 pick         status.py next → Mxx start/resume | blocked → disable | none → disable │
 │ 4 take lock    night.py take Mxx planning · status.py set Mxx in-progress │
 │ 5 branch       mxx/<slug> (stacked on the previous milestone)          │
 │ 6 orchestrate  plan (auto-approved) → execute → review → lint → design check → local QA │
 │                night.py beat <phase> after each phase (heartbeat)      │
 │ 7 finish       all ticked + demo ok → done │ else blocked "<what the owner must do>" → disable │
 │ 8 journal      BUILD-JOURNAL.md entry                                  │
 │ 9 report       append to reports/<date>.md                             │
 └──────────────────────────────────────────────────────────────────────┘
   ▼
 "disable night mode" / "good morning" → delete loop, kill caffeinate, morning summary
```

### The usage gate — how Claude knows how much quota is left
1. `~/.claude/statusline.sh` runs every time the status line redraws. Claude Code passes it JSON that includes `rate_limits`. Line 5 saves it:
   ```sh
   echo "$input" | jq -c '{rate_limits: .rate_limits, captured_at: (now|floor)}' > ~/.claude/usage-latest.json.tmp \
     && mv ~/.claude/usage-latest.json.tmp ~/.claude/usage-latest.json
   ```
   (write to `.tmp`, then `mv` = atomic: a reader never sees a half-written file).
2. `night.py usage` reads `~/.claude/usage-latest.json`:
   - weekly (`seven_day.used_percentage`) **≥ 70% → `stop`** (night mode ends),
   - 5-hour window (`five_hour.used_percentage`) **≥ 70% → `pause`** (skip this tick, try in 30 min),
   - file missing or older than 2 h → `unknown` (skip the tick),
   - otherwise `ok`.

### The lock — never two workers on one milestone
`lock.json` = `{milestone, phase, started_at, heartbeat_at}`. `take` refuses if a fresh lock exists. `beat` refreshes `heartbeat_at`. If the heartbeat is older than **45 min**, `lock` says `stale` → the previous run died (crash, restart), so the tick releases it and **resumes** that milestone.

### Guardrails (whatever a plan says)
- Never `git push`, never PRs, never force-push, never `reset --hard`/`clean -f` over unreviewed work, never delete branches. **Local commits only**, one branch per milestone.
- Nothing outside the laptop: no cloud projects (GCP/Firebase), DNS, store consoles, RevenueCat, OpenRouter, Resend, PostHog, Sentry, real keys, emails to real people. Local Docker/emulators/simulators and fake keys only — so **no paid services**.
- Never edit the original design docs (`docs/1-PRD.pdf` … `docs/6-openapi.yaml`, `docs/text/`) or `~/.claude` config.
- Unanswered product/copy/pricing questions → most conservative option, listed under "Decisions to confirm". Never invent prices, claims or legal text.
- A step still red after 2 fix attempts → `blocked`, and night mode **stops** (it never skips ahead).

In the morning: read `.claude/night-mode/reports/<date>.md`, review the branches **in merge order**, and answer the blocker / decisions.

---

## 8. Personal global skills and the local profile

These live in `~/.claude/skills/` (your machine, every repo), **not** in this repo:

| Skill | What it does |
|---|---|
| **orchestrate** | Plan → approve → execute → review → QA with subagents: `planner` (read-only, writes the plan), you approve, `executor` (one local commit per step), `reviewer` (read-only + `/security-review`), `qa-tester` (unit tests, then E2E, evidence to `~/Desktop/QA-findings/`). The main session verifies and asks before any PR. Reports token cost per agent (`~/.claude/skills/orchestrate/cost.md`). |
| **mobile-e2e** | Write + run + record a Maestro flow for a visible mobile change; attach evidence to the ticket/PR. |
| **web-e2e** | Record a Playwright run (video, screenshots, trace) for a web change. |

orchestrate is general; the project specifics come from **`.claude/orchestrate.local.md`** — the "profile": tracker (no Linear here: milestone checklist items are the tickets), gates per folder, branch naming `m05/short-desc`, rules to read, never-commit list, where plans go (`docs/plans/`), and standing rules (follow the Definition of done; E2E pre-approved for local devices; lint is a required gate). It is kept out of git through **`.git/info/exclude`** (a per-clone ignore file — same effect as `.gitignore` but never committed), so it's personal to this clone.

---

## 9. The project skills, at a glance

| Skill | Say… | It does | By hand |
|---|---|---|---|
| `explain` | "explain SKIE", `/explain sync` | Teaches a topic from this repo's real code; saves to `docs/learn/<topic>.md` | Read the code + official docs |
| `git-commit` | "commit", "start M05", "raise a PR" | Branch, stage by name, Conventional Commit, no attribution | §5 |
| `pre-commit-check` | "check my changes", "run lint" | Maps changed paths → checks (format, detekt, shared/server tests, Android lint/build, iOS build), secrets scan, short report | Run the matching `./gradlew` / `xcodebuild` commands from `CLAUDE.md` › Commands |
| `kmp-architecture` | "new feature/store/repository" | Shared vs platform, layering, Store pattern, Koin, offline-first, errors | kmp-project-guide §7 |
| `compose-ui` | any Android UI | Route/Screen, previews, tokens, a11y, adaptive | android-compose.md |
| `swiftui-ui` | any iOS UI | `@Observable` model, `.task`, tokens, a11y, adaptive | ios-swiftui.md |
| `unit-testing` | "write tests", "is this tested?" | kotlin.test, fakes, Turbine, MockEngine, Testcontainers, `given_when_then` names | `./gradlew :shared:jvmTest` etc. |
| `e2e` | "maestro flow", "playwright test" | Flows, selectors, seeding, design check | §6 |
| `milestone-status` | "mark M02 done", "what's next" | `status.py` | §3 |
| `night-mode` | "enable/disable night mode" | §7 | — (it's automation by definition) |
| `build-journal` | "update the journal" | Journal entry + guide updates | §4 |

---

## 10. Doing all of it by hand, without Claude

A full piece of work, manually:

1. `python3 .claude/skills/milestone-status/status.py next` → which milestone.
2. `python3 … status.py set M01 in-progress "manual"`; branch `git switch -c m01/<slug>`.
3. Read the milestone section in `docs/MILESTONES.md`, its checklist, the relevant `docs/text/*.txt`, and the design screens (`s-…`) in `docs/design/design-system.html`.
4. Write a short plan in `docs/plans/M01-<slug>.md`.
5. Build bottom-up (kmp-project-guide §7.2), using the skills' SKILL.md files as checklists.
6. Tests: `./gradlew :shared:allTests`, `./gradlew :server:api:test` (Docker on), `./gradlew :androidApp:assembleDebug`, the iOS `xcodebuild` from `CLAUDE.md`.
7. Lint: `./gradlew :androidApp:lintDebug` (+ Spotless/detekt/SwiftLint once M01 adds them).
8. E2E: start Postgres + server, install both apps, `maestro test flows/…`; `npm test` in `e2e/web` if web changed.
9. Design check with `design-shot.mjs`, compare, fix.
10. Do the "Done when" demo, save screenshots.
11. Review your diff (`git diff main...`), look for secrets.
12. Tick items, `status.py sync`, `status.py set M01 done` (or `blocked "…"`).
13. Journal entry in `docs/learn/BUILD-JOURNAL.md`.
14. Commit by name with a `feat(M01): …` message.

---

## 11. Gotchas

| Gotcha | Why |
|---|---|
| `status.py set … done` refused | An unticked `- [ ]` remains — finish it or set `blocked` with the reason |
| Night mode stops at the first tick | `next` returned a `blocked` milestone, or usage is `stop`/`unknown` (statusline hasn't run yet → no `usage-latest.json`) |
| Night mode "busy" for hours | The lock heartbeat is fresh; another session is working. Stale only after 45 min |
| Server tests "green" but DB tests didn't run | Testcontainers tests are skipped when Docker is off — check `docker info` |
| Commit has the wrong email | `user.email` wasn't set in this repo; it's repo-local, not global |
| A file you edited isn't in the commit | You staged by name and forgot it — check `git status` |
| `.xcodeproj` shows up as untracked | It shouldn't: `.gitignore` excludes `iosApp/iosApp.xcodeproj/` |

---

## 12. Check yourself

1. Name the 10 steps of the Definition of done in order. Which one can't fully run today, and why?
2. M02 is `blocked` and M03 is `not-started`. What does `status.py next` print, and what does night mode do?
3. Where does the usage percentage night mode uses come from, and what happens at 72% of the 5-hour window vs 72% of the week?
4. Why does night mode keep a heartbeat in `lock.json` instead of just "locked: true"?
5. Write a correct commit subject for "added the rest timer" in milestone 5.
6. Why is `.claude/orchestrate.local.md` not in git, and how is it excluded?

Next topics to `/explain`: Claude Code skills vs subagents · git worktrees · GitHub Actions CI (M01).

## Parallel agents with git worktrees (M03)
A **git worktree** is a second folder checked out from the same repo on its own branch — like having two clones that share one history. M03 ran three builders at once (server, mobile, admin), each in its own worktree so their files and commits didn't clash.
- Create them from the milestone branch: `git worktree add .claude/worktrees/lane-s -b m03-lane-s m03/exercise-library` (automatic agent worktrees start from `main`).
- When a lane is done: `git merge --no-ff m03-lane-s`, re-run the tests on the combined code, then `git worktree remove .claude/worktrees/lane-s`.
- `.claude/worktrees/` is git-ignored and excluded from Spotless/detekt.
