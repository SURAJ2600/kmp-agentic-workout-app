# Project skills

Claude Code loads these automatically when a request matches a skill's `description`,
or you can call one by name (e.g. `/pre-commit-check`). Each folder holds a `SKILL.md`
and sometimes a longer reference file.

| Skill | Use it when |
|---|---|
| [`explain`](explain/SKILL.md) | You want a topic taught step by step using this repo's real code ("explain sync", "how does SKIE work") |
| [`git-commit`](git-commit/SKILL.md) | Making a branch, committing, pushing, opening a PR. Conventional Commits with milestone scope (`feat(M05): …`), staged by name, no AI attribution |
| [`pre-commit-check`](pre-commit-check/SKILL.md) | Before any commit, or "are my changes ready?" — format, detekt, tests, Android/iOS builds, scoped to the diff |
| [`kmp-architecture`](kmp-architecture/SKILL.md) | Adding a feature, store, repository, rule, sync code or platform adapter; deciding shared vs platform; wiring Koin |
| [`compose-ui`](compose-ui/SKILL.md) | Building or changing Android screens/components in Compose + Material 3 |
| [`swiftui-ui`](swiftui-ui/SKILL.md) | Building or changing iOS screens in SwiftUI over shared Stores |
| [`unit-testing`](unit-testing/SKILL.md) | Writing or fixing tests anywhere: shared, Android, server, iOS glue; coverage with Kover |
| [`e2e`](e2e/SKILL.md) | Writing/running end-to-end tests: Maestro flows (Android + iOS), Playwright for `web/` and the admin panel, testTag/accessibilityIdentifier convention, evidence |
| [`milestone-status`](milestone-status/SKILL.md) | Read/update milestone status (`status.py show/next/set/sync`); mark in progress, done, blocked (blocked stops the queue) |
| [`night-mode`](night-mode/SKILL.md) | "enable night mode" → every 30 min: usage gate (5h ≥80% pause, weekly ≥80% stop), work lock, pick next milestone, build it with orchestrate under guardrails, local commits only, a blocked milestone stops the loop; "disable night mode" → morning report |
| [`build-journal`](build-journal/SKILL.md) | After any work: append a layer-by-layer entry to `docs/learn/BUILD-JOURNAL.md` (what, why, libraries, commands, gotchas, manual steps) and update the topic guides |
| [`orchestrate`](orchestrate/SKILL.md) | Build a milestone/feature: plan → ask only if doubts → execute → code + security review → executor fixes → final E2E with screenshots + design check → status, journal. Uses the project agents in `.claude/agents/` |

## Commands

Exact build, test and lint commands live in the project `CLAUDE.md` → **Commands**.
Skills show typical `./gradlew` task names as examples only.

## Personal global skills used with this project

These live in `~/.claude/skills` (not in this repo) and work alongside the ones above:

- **orchestrate** (personal) — superseded in this repo by the project `orchestrate` skill + `.claude/agents/`.
- **mobile-e2e** — write/run a Maestro flow for a visible mobile change and record it.
- **web-e2e** — record a Playwright run for web changes (landing page, admin panel).
