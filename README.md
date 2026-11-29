# YeahBuddy

A side project of mine: a workout app built on public exercise data. It plans AI-assisted workouts for you
through an AI companion coach that remembers your injuries, your gear and your recent training.

> **Updates:** I develop in a private repository. This public copy is synced from time to time, usually after a
> milestone, so commits arrive in batches.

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

Where to look:

| What | Where |
|---|---|
| Project skills (architecture, UI, testing, e2e, orchestrate ...) | [`.claude/skills/`](.claude/skills/) |
| The planner / executor / reviewer / qa-tester agents | [`.claude/agents/`](.claude/agents/) |
| The milestone list (M01-M20) | [`docs/MILESTONES.md`](docs/MILESTONES.md) |
| Status of every milestone | [`docs/status/`](docs/status/README.md) |
| Plans, one per milestone | [`docs/plans/`](docs/plans/) |
| Learning docs, handbook and the build journal | [`docs/learn/`](docs/learn/) |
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
