# How this project was built: the AI workflow

I wrote none of the code in this repository by hand. Every line was written by Claude Code agents that I steered with a spec, a set of rules, four specialised subagents and twelve skills. This page explains that system: how it works, where it helped, where it failed, and how you can copy it.

## 1. What this is

This is a **portfolio project**. I wanted to answer two questions:

1. How far can agentic engineering go on a real, fully featured product (mobile apps for Android and iOS, a Kotlin backend, a database, an admin panel, a web site, infrastructure)?
2. Can I use it to learn backend Kotlin and the whole product lifecycle (spec, build, test, review, release) while I build?

I am an Android developer by background. Kotlin Multiplatform, SwiftUI, Ktor, Postgres and cloud infrastructure were new to me. So the workflow is built to teach me as well as to ship: every agent explains what it did, and every milestone ends with a learning document ([`docs/learn/`](learn/)).

The product itself is a workout logger with an AI companion that remembers the user (injuries, equipment, history). The product is the vehicle. The workflow is the point.

## 2. The spec phase (before any code)

I wrote the specification first, with Claude (web chat), as a chain where each document builds on the last. Agents later treat these as the source of truth.

| Step | Document | What it fixes |
|---|---|---|
| 1 | [PRD (public summary)](PRD-public.md) | What the product does and for whom |
| 2 | [System design](text/2-System-Design.txt) | Services, clients, offline-first sync, security, AI gateway |
| 3 | [Database design](text/3-Database-Design.txt) | One schema per module, ids, timestamps, soft-delete rules, migrations |
| 4 | [API design](text/4-API-Design.txt) and [OpenAPI contract](6-openapi.yaml) | REST under `/v1`, error shape, pagination, idempotency |
| 5 | [DevOps and launch operations](text/5-DevOps-and-Launch-Operations.txt) | Environments, CI/CD, release and operations |
| 6 | [AI-routing addendum](PRD-addendum-ai-routing.md) | On-device versus server AI, coach agent, memory approach. It overrides the PRD where they differ |
| 7 | [Design system](design/design-system.html) and [tokens](design/tokens.json) | Colours, type, spacing, every screen. Code is generated from the tokens |
| 8 | [Milestones](MILESTONES.md) | The feature slices M01 to M20, each one complete across all layers |

The point of doing this first: an agent that has to guess the architecture produces something plausible and inconsistent. An agent that reads a database design and an API contract produces code that fits.

## 3. `CLAUDE.md`: the project constitution

[`CLAUDE.md`](../CLAUDE.md) is loaded into every agent session. It holds the commands, the conventions, the privacy rules and the **definition of done** (plan, build, unit tests, lint, E2E, design check, verify, review, status, journal). Four representative rules:

- **Definition of done:** "a piece is not done until every step is green." The order is fixed: plan, build, unit tests, lint, E2E, design check, end-to-end verification, review, status, journal.
- **Privacy and consent (GDPR):** "health data ... is stored or sent to AI only with a current `health_ai` consent. Check it on the server, not just in the UI." Analytics SDKs start only after consent, and health data is never logged.
- **Database:** "Never edit a migration that already ran. Add a new `V0xx__*.sql`." Soft delete only on synced tables; personal data is hard-deleted.
- **Git:** "Never add Co-Authored-By: Claude or Generated with Claude Code lines to commits." Commits are Conventional Commits, staged by file name.

`CLAUDE.md` also records decisions I made along the way, with dates (for example "no TDD, speed over ritual" and "Android only, dark theme only during milestones"). When a decision changes, I change the rule once and every agent follows it.

## 4. The four subagents

Agent definitions live in [`.claude/agents/`](../.claude/agents/). Each one has one job and hard limits. Splitting the roles matters because the agent that writes code is the worst one to judge it.

### Planner ([`planner.md`](../.claude/agents/planner.md))
- **Role:** reads the milestone, the code, `CLAUDE.md`, the skills and the design docs, then writes a plan.
- **May:** read files, run read-only git and grep commands, look up library versions on the web.
- **May not:** edit, write, commit, install or call anything. It is read-only.
- **Input:** milestone or feature, its checklist, decisions already made.
- **Output:** a fixed 14-part plan: goal, what exists today (`path:line`), options table, which items can be done locally, edge cases, security, gaps, **doubts for the owner**, numbered steps (one commit each), verification, risks, out of scope, a "how it works" lesson, and a cost note.

### Executor ([`executor.md`](../.claude/agents/executor.md))
- **Role:** implements plan steps, or in *fix mode* implements confirmed review findings.
- **May:** write code and tests, run the gates, commit **locally**, one commit per step, files staged by name.
- **May not:** push, open or merge PRs, touch `main`, create cloud or billing resources, loosen an assertion, or decide a product question (it stops and reports instead).
- **Input:** the plan steps verbatim, branch, milestone id, decisions.
- **Output:** commit shas, tests added, gate numbers per area, deviations from the plan, and what it would do cheaper next time.

### Reviewer ([`reviewer.md`](../.claude/agents/reviewer.md))
- **Role:** code review plus security review of the executor's commits.
- **May:** read, and run tests and gates. It also runs the `security-review` skill.
- **May not:** edit or commit. It checks `git status` before and after to prove it.
- **Input:** branch, commit range, plan, executor deviations.
- **Output:** a verdict (`READY`, `FIX FIRST`, `BLOCKED`) and findings, most severe first. Each finding names `path:line`, what is wrong, when it breaks, the fix and the test that proves it, and how to avoid it next time.

### QA tester ([`qa-tester.md`](../.claude/agents/qa-tester.md))
- **Role:** tests the built feature like a real user.
- **May:** write tests, Maestro flows, Playwright specs, git-ignored seed scripts and evidence (screenshots, recordings, a QA report). It runs the app on a local stack.
- **May not:** edit app source, commit, push, or touch cloud, staging or stores. Bugs are reported, not fixed.
- **Input:** milestone, branch, plan, review findings, and a role (lead or one device).
- **Output:** a QA report with a test matrix, evidence, a design comparison for every touched screen, and the milestone's "Done when" demo run end to end.

## 5. The orchestrate loop

The [`orchestrate` skill](../.claude/skills/orchestrate/SKILL.md) chains the agents. I type `/orchestrate M05` (or a feature sentence) and the main session runs this:

```
 /orchestrate <milestone or feature>
        |
        v
  [ PLAN ]  planner (read-only) --> docs/plans/Mxx-<slug>.md
        |
        v
  [ DECISIONS ]  my questions, asked ONCE, batched, recommended option first
        |          (no doubts? go straight on)
        v
  [ EXECUTE ]  executor: one commit per step
        |        parallel lanes = separate git worktrees
        v
  [ REVIEW ]  reviewer: code review + security review (read-only)
        |
        v
  [ FIX ]  executor in fix mode (each finding comes with a proving test)
        |
        v
  [ E2E QA ]  qa-tester: Maestro / Playwright, screenshots, design check
        |
        v
  [ FINISH ]  status board, learning docs, handover, full gate once
        |
        v
  I read the summary, ask questions, and approve merge / push myself
```

Details that make the loop work:

- **Doubts are batched.** The planner lists every product or scope question in one place. I answer once, and the plan is updated. If there are no doubts, the loop does not stop.
- **The main session verifies.** After each agent it reads the diff and re-runs the gates instead of trusting the agent's report. A wrong step goes back with a correction. I also open the key screenshots myself before accepting a QA pass.
- **Usage gate.** Before every agent batch, a small script checks my Claude plan usage. If the 5-hour window is at 80% or more, the loop pauses. If the weekly window is at 80% or more, it stops. That keeps 20% of the plan for my own work.
- **Cost reporting.** After every agent run the main session reports tokens, tool calls, minutes and a rough cost, plus one idea for doing it cheaper. The formula is in [`cost.md`](../.claude/skills/orchestrate/cost.md): assume about 90% input and 10% output tokens, multiply the tokens by the blended per-million rate, and say it is rough. At the end of a milestone it adds up every agent. This showed me early that executors cost the most and that long gate output was the biggest single item, which led to the "full gate once" rule.
- **Night mode** ([`night-mode`](../.claude/skills/night-mode/SKILL.md)) runs the loop unattended. Every 30 minutes it checks usage and a work lock, then builds the next milestone. Guardrails: local commits only, never push, never open PRs, nothing outside the laptop (no cloud, no store consoles, no real keys), product questions get the most conservative option and are listed in a morning report, and a step that fails twice marks the milestone blocked and stops the night.
- **Finish is not optional.** A milestone is not done until the status board, the build journal, the topic guide and the handover are committed. Then the main session talks me through what was built and offers a lesson and a quiz.

## 6. Skills

Skills are instruction files an agent loads when a task matches. They live in [`.claude/skills/`](../.claude/skills/) (see its [README](../.claude/skills/README.md)).

| Skill | What it teaches the agent |
|---|---|
| [`orchestrate`](../.claude/skills/orchestrate/SKILL.md) | The plan, execute, review, fix, QA, finish loop above, with the usage gate and cost reporting |
| [`e2e`](../.claude/skills/e2e/SKILL.md) | **Highlight.** Maestro flows for Android and iOS, Playwright for web and admin, test-id conventions, evidence. A scope script (`scope.sh`) looks at the diff and prints which suites to run (`ios`, `android`, `web`, `api` or `none`), so docs-only changes run no E2E |
| [`git-commit`](../.claude/skills/git-commit/SKILL.md) | **Highlight.** Conventional Commits with the milestone as scope (`feat(M05): ...`), files staged by name, no AI co-author lines, commits only when asked |
| [`pre-commit-check`](../.claude/skills/pre-commit-check/SKILL.md) | **Highlight.** Format, detekt, SwiftLint, Android lint, tests and builds, scoped to what the diff touches |
| [`unit-testing`](../.claude/skills/unit-testing/SKILL.md) | **Highlight.** Fakes over mocks, Turbine for flows, in-memory database tests, Testcontainers for the server, coverage with Kover, and when a mutation check is worth it |
| [`kmp-architecture`](../.claude/skills/kmp-architecture/SKILL.md) | What lives in shared Kotlin versus platform code, the Store pattern, offline-first with an outbox, Koin wiring |
| [`compose-ui`](../.claude/skills/compose-ui/SKILL.md) | Android screens in Compose and Material 3: state hoisting, design tokens, accessibility |
| [`swiftui-ui`](../.claude/skills/swiftui-ui/SKILL.md) | iOS screens in SwiftUI as thin views over the shared Stores |
| [`milestone-status`](../.claude/skills/milestone-status/SKILL.md) | Reading and updating the status board through a script, so status is never edited by hand |
| [`night-mode`](../.claude/skills/night-mode/SKILL.md) | Unattended overnight building with guardrails |
| [`build-journal`](../.claude/skills/build-journal/SKILL.md) | **Learning loop.** After any work, append a layer-by-layer entry to [`BUILD-JOURNAL.md`](learn/BUILD-JOURNAL.md): what, why, libraries, commands, gotchas |
| [`explain`](../.claude/skills/explain/SKILL.md) | **Learning loop.** Teaches a topic step by step with this repo's real code, using Android as the bridge |

The learning loop is why I can rebuild the project from the journal and explain it in an interview: the journal and the [topic guides](learn/) are written at the same time as the code.

## 7. Quality guardrails that came from real failures

None of these rules were designed up front. Each one is a scar.

- **The M10 bug-class checklist.** The review of the AI chat milestone found nine kinds of bug that passed green tests. I turned them into a checklist, and it is pasted into every planner and executor brief now. Examples: *a block must stick* (blocked self-harm messages went back to the model in the next turn's history); *gate every path to money* (retrying a failed message skipped the rate limit); *every server safety field needs a client consumer* (the server sent a safety flag that no app read, so the logic was dead); *build and launch iOS before merging a shared lane* (a dependency-injection cycle crashed the iOS app on launch while every unit test passed). The full list is in [`docs/learn/companion-chat.md`](learn/companion-chat.md) under "Bug classes to design out".
- **Mutation checks only for security and money code.** Early on, agents broke every rule once to prove a test fails. That was slow and mostly wasted. Now it is required only for auth, permissions, rate limits, idempotency, credits and billing, and skipped elsewhere.
- **Lint before the first build.** Executors kept failing the gate on formatting after a long build. The brief now says format and lint first, then build.
- **Never `cmd | tail && git commit`.** A pipe hides the exit code of the first command, so lint failed and the commit went through anyway. Always check the real exit code.
- **Full gate once per milestone.** Executors run only the checks for what they touched. The full gate runs once, right before merge. E2E in fix loops runs only the changed flows, and the full regression runs once before merge.
- **Run the real stack early.** A dev-stack demo in the AI-gateway milestone caught a start-script bug that no unit test could, because tests do not run the real server entry point. The QA step now boots the stack and checks the health endpoints first.
- **Housekeeping lessons from the handover:** a full disk once hung Docker and broke iOS builds, so check free space before builds. The Gradle daemon is shared between worktrees, so do not start extra Gradle commands while a gate runs.

## 8. Parallelism

Independent milestones, and independent lanes inside a milestone, run at the same time. The recipe (from [`docs/HANDOVER.md`](HANDOVER.md)):

- **One git worktree per milestone** from up-to-date `main`, so agents never share a working directory. Lanes (for example server, Android, iOS) get their own worktree from the milestone branch.
- **Migration numbers are reserved up front.** Two parallel milestones that both create "the next" migration collide. The handover records the next free number.
- **At most three heavy builds at once.** Gradle and Xcode builds are heavy on a laptop.
- **Planners run in parallel; all questions are asked once.** E2E runs one milestone at a time because there is one emulator.
- **Merge lanes with `--no-ff`**, merge `main` into the other branch, re-run the scoped gates, then remove the worktree right away (each one holds many gigabytes).
- **Keep lanes small.** One security-heavy lane froze at a very large context; splitting it fixed that.

## 9. Reuse it in your own KMP project

1. Copy [`.claude/`](../.claude/) (agents and skills) into your repo.
2. Adapt [`CLAUDE.md`](../CLAUDE.md): your commands, conventions, privacy rules and definition of done. This is the most important file. Skills reference it instead of repeating it.
3. Edit the skills that name this product's modules, scripts and design tokens (`kmp-architecture`, `e2e`, `pre-commit-check`). Drop the iOS ones if you only ship Android.
4. Write a milestone list and a status board (`docs/MILESTONES.md`, `docs/status/`), or point `milestone-status` at your own.
5. Run `/orchestrate <feature>` in Claude Code and read the plan before the executor starts.

## 10. Honest limits

- **At AI speed I do not read every line.** I own the architecture, the integration, the product decisions and the merge. I verify through gates, reviews, screenshots and demos, not by reading each diff. That is a real trade-off.
- **Agents sometimes ignore rules.** In one run an executor started four reviewer agents of its own, against an explicit rule that the main session does that. Because of this, the important rules are repeated in every brief instead of living only in `CLAUDE.md`.
- **Green tests are not enough.** The nine M10 bug classes passed all tests. Review, QA and a human reading the screenshots caught them.
- **It still costs real attention.** Decisions, merges, secrets, accounts and anything involving money stay with me. Agents never push, never touch cloud consoles and never decide product questions.
- **Docs drift.** Agents are told not to edit the spec documents, so the API contract has fallen behind the code in places. The handover lists these as known deltas.

If you only take one idea from this page: give agents narrow roles, hard limits and a written definition of done, then make the main session verify instead of trust.
