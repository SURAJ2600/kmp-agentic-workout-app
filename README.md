# Repcoach

A side project of mine: a workout app built on public exercise data. It plans AI-assisted workouts for you
through an AI companion coach that remembers your injuries, your gear and your recent training.

> **Updates:** I develop in a private repository. This public copy is synced from time to time, usually after a
> milestone, so commits arrive in batches.

## This is a portfolio project

This repository is a portfolio project. I built a fully featured product (Android and iOS apps, a Kotlin backend, a database, an admin panel and a web site) with Claude Code and wrote no code by hand, to find out how far agentic engineering goes and to learn backend Kotlin and the full product lifecycle along the way. It is shared so you can read the code, the specification and the workflow. A separate private repository holds the business and distribution plan. I do not accept pull requests.

## Why this repo exists

This repo is for learning. I wanted to find out how far **agentic engineering** can go: a fully featured product,
built with Claude Code, with **no code written by hand**. I am an Android developer. Along the way I am learning
KMP (Kotlin Multiplatform), SwiftUI, backend development in Kotlin (Ktor, Postgres) and the full product
lifecycle: planning, design, build, review, test, release.

A separate private repository holds the business and distribution plan. This public copy leaves those out:
the PRD is redacted (`docs/PRD-public.md`) and the AI coach persona prompts are placeholders.

## How it was built

```
Claude (web)                          Claude Code ($20 Claude subscription)
PRD, system design,        ->   CLAUDE.md + project skills + agents (planner / executor / reviewer / qa-tester)
database design,                                    |
API design                                          v
                                  one milestone at a time (M01 - M20):

     plan --> my decisions --> build --> code + security review --> E2E QA + screenshots --> learning docs + handover
       ^                                                                                              |
       +----------------------------------------- next milestone <-----------------------------------+
```

1. I used Claude (web) to write the PRD, system design, database design and API design.
2. Then I built everything with Claude Code on a $20 Claude subscription.
3. `CLAUDE.md` holds the rules every agent must follow. Skills teach repeatable jobs. Agents split the work.
4. Each feature milestone follows the same loop: the planner writes a plan and lists the open questions, I make
   the decisions, the executor builds with tests, a reviewer checks code and security, the qa-tester runs
   end-to-end flows on emulators and saves screenshots, and the last step writes learning docs and a handover.

## Project specification

I wrote the specification first, with Claude, before any code. The agents treat these documents as the source of truth.

| Document | What it covers |
|---|---|
| [PRD (public summary)](docs/PRD-public.md) | What the product does and for whom |
| [System design](docs/text/2-System-Design.txt) | Services, clients, offline-first sync, security, AI gateway |
| [Database design](docs/text/3-Database-Design.txt) | Schemas, ids, timestamps, soft-delete rules, migrations |
| [API design](docs/text/4-API-Design.txt) | REST conventions, error shape, pagination, idempotency |
| [DevOps and launch operations](docs/text/5-DevOps-and-Launch-Operations.txt) | Environments, CI/CD, release and operations |
| [OpenAPI contract](docs/6-openapi.yaml) | The machine-readable API contract |
| [AI-routing addendum](docs/PRD-addendum-ai-routing.md) | On-device versus server AI, coach agent, memory approach |
| [Design system](docs/design/design-system.html) | Tokens, components and every screen (open in a browser); source values in [`tokens.json`](docs/design/tokens.json) |
| [Milestones](docs/MILESTONES.md) | Feature slices M01 to M20, each complete across all layers; progress in [`docs/status/`](docs/status/README.md) |

## The AI workflow: agents and skills

The project is built by four specialised subagents that follow the project rules in [`CLAUDE.md`](CLAUDE.md), and twelve skills that teach them how to build, test, review and document. `/orchestrate <feature>` chains them: plan, owner's decisions, execute, code and security review, fix, E2E QA with screenshots, then status, learning docs and handover. Nothing is pushed without my approval. The full story, including the failures that shaped the rules, is in [`docs/AI-WORKFLOW.md`](docs/AI-WORKFLOW.md).

> Note: everything lives in the [`.claude/`](.claude/) folder. It starts with a dot, so it is easy to miss when browsing on GitHub.

### Agents

| Agent | Role | Limits |
|---|---|---|
| [`planner`](.claude/agents/planner.md) | Reads the code and specs, writes a step-by-step plan with edge cases, security notes and questions for me | Read-only |
| [`executor`](.claude/agents/executor.md) | Implements plan steps (or confirmed fixes), one commit per step | Commits locally, never pushes |
| [`reviewer`](.claude/agents/reviewer.md) | Code and security review, runs the gates, explains each finding | Read-only |
| [`qa-tester`](.claude/agents/qa-tester.md) | Tests the feature like a user with Maestro and Playwright, saves evidence | Writes only tests and evidence, never app code |

### Skills

| Skill | What it teaches the agent |
|---|---|
| [`orchestrate`](.claude/skills/orchestrate/SKILL.md) | The plan, execute, review, fix, QA, finish loop with usage gate and cost reporting |
| [`e2e`](.claude/skills/e2e/SKILL.md) | Maestro (Android and iOS) and Playwright (web), scoped to what changed |
| [`git-commit`](.claude/skills/git-commit/SKILL.md) | Conventional Commits with milestone scope, staged by name, no AI co-author lines |
| [`pre-commit-check`](.claude/skills/pre-commit-check/SKILL.md) | Format, lint, tests and builds scoped to the diff |
| [`unit-testing`](.claude/skills/unit-testing/SKILL.md) | Fakes, Turbine, Testcontainers, coverage, and when to run mutation checks |
| [`kmp-architecture`](.claude/skills/kmp-architecture/SKILL.md) | Shared versus platform code, the Store pattern, offline-first sync |
| [`compose-ui`](.claude/skills/compose-ui/SKILL.md) | Android screens in Compose and Material 3 |
| [`swiftui-ui`](.claude/skills/swiftui-ui/SKILL.md) | iOS screens in SwiftUI over shared Stores |
| [`milestone-status`](.claude/skills/milestone-status/SKILL.md) | Reading and updating the milestone board by script |
| [`night-mode`](.claude/skills/night-mode/SKILL.md) | Unattended overnight building with guardrails |
| [`build-journal`](.claude/skills/build-journal/SKILL.md) | Appends a layer-by-layer entry to the [build journal](docs/learn/BUILD-JOURNAL.md) after every piece of work |
| [`explain`](.claude/skills/explain/SKILL.md) | Teaches a topic step by step using this repo's real code |

Read more: [`docs/AI-WORKFLOW.md`](docs/AI-WORKFLOW.md) and the [skills overview](.claude/skills/README.md).

## Key design decisions

The full write-up (problem, decision, why, trade-off, code paths) is in [`docs/DESIGN-DECISIONS.md`](docs/DESIGN-DECISIONS.md).

- [Offline-first: the phone DB is the source of truth, every write is a row plus an outbox row](docs/DESIGN-DECISIONS.md#1-offline-first-mobile)
- [Sync: server_version cursor, per-change idempotent apply, per-user lock, delete-wins tombstones](docs/DESIGN-DECISIONS.md#2-sync-across-devices)
- [Idempotency keys with a fencing token so only the claim owner completes a request](docs/DESIGN-DECISIONS.md#3-idempotency)
- [Kotlin Multiplatform: shared core and Stores, thin Compose and SwiftUI UIs](docs/DESIGN-DECISIONS.md#4-kotlin-multiplatform-split)
- [API conventions: REST `/v1`, one error shape, cursor pagination, OpenAPI contract](docs/DESIGN-DECISIONS.md#5-api-conventions)
- [Database conventions: schema per module, UUIDv7, text+CHECK, least-privilege roles](docs/DESIGN-DECISIONS.md#6-database-conventions)
- [Privacy by design: one server-side consent choke point and a real hard delete with a guard test](docs/DESIGN-DECISIONS.md#7-privacy-and-gdpr-by-design)
- [AI gateway: spend guard, kill switches, numbers-only usage log, own agent loop](docs/DESIGN-DECISIONS.md#8-ai-gateway)
- [Companion memory in Postgres plus rules, with injury-aware plan validation](docs/DESIGN-DECISIONS.md#9-companion-memory-and-plan-safety)
- [Security basics: verified ID tokens, App Check, rate limits, audited admin panel with TOTP](docs/DESIGN-DECISIONS.md#10-security-basics)
- [Design tokens as one source of truth, adaptive layouts by window size class](docs/DESIGN-DECISIONS.md#11-design-system-and-adaptive-ui)
- [Testing: real Postgres, scoped E2E, and designing bug classes out up front](docs/DESIGN-DECISIONS.md#12-testing-strategy-and-agent-workflow)

Where to look:

| What | Where |
|---|---|
| Project skills (architecture, UI, testing, e2e, orchestrate ...) | [`.claude/skills/`](.claude/skills/) |
| The planner / executor / reviewer / qa-tester agents | [`.claude/agents/`](.claude/agents/) |
| The milestone list (M01-M20) | [`docs/MILESTONES.md`](docs/MILESTONES.md) |
| Status of every milestone | [`docs/status/`](docs/status/README.md) |
| Plans, one per milestone | [`docs/plans/`](docs/plans/) |
| Learning docs, handbook and the build journal | [`docs/learn/`](docs/learn/) |
| Design decisions (the why behind the architecture) | [`docs/DESIGN-DECISIONS.md`](docs/DESIGN-DECISIONS.md) |
| The rules the agents follow | [`CLAUDE.md`](CLAUDE.md) |
| Design system and screens | [`docs/design/`](docs/design/) |

## What I learned (honestly)

- **At AI speed I can't read every line.** What I own is the overall design, how the pieces integrate, and every
  product decision. I direct the AI, not the other way around. The agents write the code; the plan, the
  questions and the "no" are mine.
- **A pipe hid a failing lint.** `cmd | tail && git commit` returns the exit code of `tail`, not of the lint, so a
  broken build got committed. Now the rule is `pipefail` or no pipe (see `docs/HANDOVER.md`, section 0, step 6).
- **A full disk hung Docker.** With about 2.5 GB free, the iOS build failed and Docker froze. Now every build
  starts with `df -h /`, and merged worktrees are deleted (see `docs/learn/BUILD-JOURNAL.md`).
- **"No error" is not "it worked".** `INSERT OR IGNORE` also swallows a failed CHECK constraint, so synced rows
  were counted as applied but never written. Review caught it; the fix checks the changed-row count.
- **Agents don't always follow the rules.** One rule says a builder agent does its own cleanup pass, without
  starting more agents. One builder started four reviewer agents anyway and then sat waiting for them. I caught
  it, told it to finish on its own, and now every brief repeats the rule. Rules work best when they're
  repeated where the work happens, not just written once in `CLAUDE.md`.
- **Reviews find real bugs.** For example: a guest's answers could be uploaded as another account's, and a stale
  upload landed after sign-out. Both were found by the reviewer agent, not by me reading code.

## My setup

I run two agent orchestration setups, **Orca** and **Vibestation**. I can connect to both from my phone over
local Wi-Fi to check progress and unblock agents while I'm away from the desk.

## Stack

- **KMP shared core:** models, rules, Ktor client, SQLDelight, Koin (one `shared/` module)
- **Android:** Jetpack Compose + Material 3
- **iOS:** SwiftUI (Kotlin used through SKIE)
- **Server:** Ktor with three services (API, admin panel, worker), Exposed + HikariCP
- **Database:** Postgres with Flyway migrations
- **Local services:** Firebase Auth emulator, Mailpit (Docker Compose)
- **Testing:** unit and integration tests (Testcontainers), Maestro for mobile E2E, Playwright for web and admin

## Status

**10 of 20 milestones are done.**

- Done: M01 Foundation, M02 Accounts & sign-in, M03 Exercise library + admin panel core, M04 Onboarding & profile, M05 Workout logging (offline), M06 Sync across devices, M07 Today dashboard & history, M10 AI companion chat, M11 Companion memory, M17 Privacy & data rights
- Not done yet: 1 blocked, 1 deferred, 8 not started

The full board is in [`docs/status/README.md`](docs/status/README.md).

## Run it locally

Short version (details, prerequisites and gotchas are in [`docs/DEVELOPMENT.md`](docs/DEVELOPMENT.md)):

```sh
./scripts/dev-up.sh          # Postgres, Firebase Auth emulator, Mailpit + the API on :8080
./scripts/run-android.sh     # boot an emulator and install the dev app
./scripts/run-ios.sh         # boot a simulator, build and open the iOS app (needs Xcode + XcodeGen)
./scripts/lint.sh            # the same lint script CI runs
```

The AI coach talks to a real model only if you add your own key (see `infra/local/.env.example`). Without a key
the local stack uses a fake model, so everything still runs.

## Contributions

Pull requests are not accepted (a bot closes them). This repo is a reference and a template: fork it and use
anything you like. See [`CONTRIBUTING.md`](CONTRIBUTING.md).

## License

MIT. See [`LICENSE`](LICENSE).
