# Design decisions

These are the choices I made (with the AI agents doing the typing) that shape Repcoach. Each one follows the
same format: **Problem, Decision, Why, Trade-off, Where in the code**. Only things that are really built on
`main` are described (milestones M01-M07, M09, M10, M11 and M17). The paths are real; open them.

1. [Offline-first mobile](#1-offline-first-mobile)
2. [Sync across devices](#2-sync-across-devices)
3. [Idempotency](#3-idempotency)
4. [Kotlin Multiplatform split](#4-kotlin-multiplatform-split)
5. [API conventions](#5-api-conventions)
6. [Database conventions](#6-database-conventions)
7. [Privacy and GDPR by design](#7-privacy-and-gdpr-by-design)
8. [AI gateway](#8-ai-gateway)
9. [Companion memory and plan safety](#9-companion-memory-and-plan-safety)
10. [Security basics](#10-security-basics)
11. [Design system and adaptive UI](#11-design-system-and-adaptive-ui)
12. [Testing strategy and agent workflow](#12-testing-strategy-and-agent-workflow)
13. [Local-first development](#13-local-first-development)

---

## 1. Offline-first mobile

**Problem.** People log sets in a gym basement with no signal. A logger that waits for a server is unusable.

**Decision.** The phone's SQLite database (SQLDelight) is the source of truth. The UI only reads and writes it.
Every write is **one transaction that changes the row and adds an outbox row** ("this change still has to
reach the server").

**Why.** If both inserts are in the same transaction, they cannot disagree: a crash never leaves a change
without an outbox entry, or an outbox entry without a change. Logging a set never touches the network, so it
stays fast.

**Trade-off.** I now own a sync engine, conflict rules and a local schema with migrations (the phone DB and the
server DB are two schemas to keep aligned).

**Where.** `shared/src/commonMain/sqldelight/app/repcoach/db/Training.sq` and `Workout.sq` (writes plus their
outbox rows), `shared/src/commonMain/kotlin/app/repcoach/workout/WorkoutRepository.kt`.

## 2. Sync across devices

**Problem.** Phone A logs offline, phone B should see it later. Requests get retried, two devices push at once,
and a user can sign out and another can sign in on the same phone.

**Decision.** Push, then pull. The server stamps a global `server_version` on every write (a database trigger,
so a phone cannot fake it) and phones keep a cursor ("highest version I have seen").
- Every change has a **change id**; the server records applied ids in `sync.applied_changes`, so re-sending is
  harmless (`applied` / `skipped` / `rejected` per change).
- A **per-user advisory lock** serialises two pushes of the same user; each change runs in its **own
  savepoint**, so one bad change does not sink the other 499.
- **Delete wins:** a delete is a tombstone row, and a tombstone never comes back.
- If a phone's cursor is older than the purge watermark, the server says `fullResyncRequired` and the phone
  rebuilds from scratch (after pushing what it has).
- Before **each batch**, the phone asks "who is signed in right now?" and stops if it is not the data's owner.

```
phone A   write = row + outbox row (1 tx)
   |  push: up to 500 changes, each with a changeId
   v
server    advisory lock(user) -> per change: savepoint -> apply or skip -> stamp server_version
   |  pull: ?since=<cursor>  (one REPEATABLE READ snapshot over all 5 tables)
   v
phone B   apply rows + save the new cursor in the SAME transaction
```

**Why.** Idempotent per-change apply makes retries safe; the trigger makes ordering trustworthy; the
re-check came from a real bug (a guest's outbox was pushed with another account's token).

**Trade-off.** More server code than "last write wins on the whole row", and tombstones must be purged by a job.

**Where.** `shared/src/commonMain/kotlin/app/repcoach/sync/SyncEngine.kt`, `OutboxBatcher.kt`,
`SyncOwnership.kt`; server `server/modules/training/src/main/kotlin/app/repcoach/server/training/SyncRepository.kt`;
migration `server/migrations/src/main/resources/db/migration/V009__training_sync.sql`; explained in
`docs/learn/sync-across-devices.md`.

## 3. Idempotency

**Problem.** A flaky connection makes the app retry a write. Without protection, "delete my account" or "send
this chat message" could run twice, or two requests could both think they own the same key.

**Decision.** Retryable writes accept an `Idempotency-Key` header. The server **claims** the key (a row marked
running), runs the action, and stores the response; a repeat gets the stored response, a different body with the
same key gets `409`. Each claim carries a random **claim token (a fencing token)**: only the holder of the
current token may complete or release the key. A claim stuck for 2 minutes (a crashed process) can be taken over.
Transactions use **READ COMMITTED**, set explicitly.

**Why.** The fencing token fixes a real race: a slow request A wakes up after B took over its claim, and
without the token A would delete or overwrite B's row. READ COMMITTED makes a second `UPDATE` of the same row wait,
re-read and re-check, which is what the idempotency claim and the spend guard (section 8) need. REPEATABLE READ
would abort with serialization errors and need retries. I use it only where I want one snapshot (sync pull).

**Trade-off.** One extra table and a lease to reason about. Responses are replayed for 24 hours, then forgotten.

**Where.** `server/core/src/main/kotlin/app/repcoach/server/core/http/Idempotency.kt`,
`server/core/src/main/kotlin/app/repcoach/server/core/db/ReadCommitted.kt`,
migrations `V004__ops_idempotency.sql` and `V010__ops_idempotency_claim_token.sql`.

## 4. Kotlin Multiplatform split

**Problem.** One app on two platforms: how much to share without making both UIs feel foreign?

**Decision.** Everything that is not pixels goes in one `shared/` module: models, rules, the Ktor network
client, the SQLDelight DB, sync, and a **Store per screen** exposing `StateFlow<UiState>`. Android (Compose) and
iOS (SwiftUI) are thin: Android ViewModels and iOS `@Observable` classes only wrap a Store. Koin wires the
graph; **SKIE** makes the Kotlin flows and sealed types pleasant to use from Swift.

**Why.** The hard parts (sync, consent, validation) are written and tested once. A bug fix lands on both
platforms. The UIs stay native, so platform features (foldables, widgets, system AI) are easy to use.

**Trade-off.** Kotlin/Native tooling is slower and has rough edges; iOS can only call what Kotlin exports; a
shared change must build and launch on both platforms before merge.

**Where.** `shared/src/commonMain/kotlin/app/repcoach/today/TodayStore.kt` (the pattern),
`shared/src/commonMain/kotlin/app/repcoach/di/SharedModule.kt` (Koin), `shared/build.gradle.kts` (SKIE).

## 5. API conventions

**Problem.** Two apps, a web admin and an AI agent all talk to the same server; inconsistent endpoints become bugs.

**Decision.** REST with JSON under `/v1`, camelCase fields, **one error shape**
`{"error":{"code","message","requestId"}}`, **cursor pagination** (`nextCursor`, never page numbers), and an
**OpenAPI file as the contract**.

**Why.** Clients write one error handler. Cursors stay correct when rows are inserted while paging. A written
contract lets me check the generated and hand-written code against one document, and the `/v1` prefix leaves room
for a breaking change later.

**Trade-off.** The OpenAPI file must be updated with every route change (it is reviewed as part of "done").

**Where.** `docs/6-openapi.yaml`, `server/core/src/main/kotlin/app/repcoach/server/core/http/ErrorResponse.kt`
and `ApiException.kt`, `shared/src/commonMain/kotlin/app/repcoach/network/ApiClient.kt`.

## 6. Database conventions

**Problem.** A schema written by many agent sessions drifts unless the rules are explicit.

**Decision.**
- **One Postgres schema per module** (`identity`, `training`, `ai`, `memory`, ...).
- **UUIDv7 ids** generated in Kotlin (time-ordered, so inserts are index-friendly), except the user id, which is the Firebase UID.
- **`timestamptz` in UTC**; money as **bigint micro-dollars** (whole numbers, no float drift).
- **`text` + `CHECK`** instead of Postgres enums (adding a value is a normal migration, not an `ALTER TYPE`).
- **Soft delete only on synced tables** (a `deleted` tombstone so other phones learn about it). Everywhere else a delete is a real delete, because GDPR erasure needs it.
- **Never edit a migration that already ran**; add the next `V0xx__*.sql`.
- **Least-privilege DB roles per service:** `app_api`, `app_admin`, `app_worker`, `app_privacy`, each with only the grants it needs.

**Why.** Each rule closes a class of bugs seen in earlier projects: forgotten `WHERE deleted_at IS NULL`,
float rounding, enum migrations, and a compromised service doing more than its job.

**Trade-off.** Grants must be written for every new table, and a few things (like the hard delete) need a
special role. That friction is the point.

**Where.** `server/migrations/src/main/resources/db/migration/` (`V001__init.sql`, `V002__roles.sql`, ...),
conventions in `CLAUDE.md`, `docs/text/3-Database-Design.txt`.

## 7. Privacy and GDPR by design

**Problem.** Injuries, conditions and body stats are health data (a special category under GDPR), and an AI coach
wants to use them.

**Decision.**
- Health data is stored or sent to an AI **only with a current, versioned `health_ai` consent**, checked **on the server in one choke point**, not just in the UI.
- Consents are an **insert-only log** (the newest row wins, so a withdrawal is just a new row); the API roles cannot UPDATE or DELETE it.
- **Analytics only after consent.**
- **Account deletion** = a 30-day grace period, then a **real hard delete** across every table, plus the Firebase user. `ai_calls` cost rows are kept but anonymised.
- A **guard test** asks Postgres's own catalogue for every table with a user id and fails if a new one is not covered by the delete job.
- A **GDPR data export** as a downloadable file.
- **No health data or AI text in logs**, checked by a canary-string test.

**Why.** One choke point cannot be forgotten by the next route. The guard test turns "someone added a table and forgot
privacy" from a silent legal problem into a red build.

**Trade-off.** Every health-data path pays for a consent check (inside its transaction), and deletion must delete
Firebase first and the database second so a failure can be retried.

**Where.** `server/modules/identity/src/main/kotlin/app/repcoach/server/identity/HealthAiConsent.kt`,
`server/worker/src/main/kotlin/app/repcoach/server/worker/privacy/HardDeleteJob.kt` and `ExportBuilder.kt`, guard test
`server/worker/src/test/kotlin/app/repcoach/server/worker/privacy/HardDeleteIT.kt`; `docs/learn/privacy.md`.

## 8. AI gateway

**Problem.** AI calls cost money, can leak data, and providers fail. Scattered calls would be impossible to control.

**Decision.** **Every cloud AI call goes through one gateway** (`AiGateway`) with the provider hidden behind an
`AiProvider` interface.
- **Fallback models** (only before the first streamed word).
- **Spend guard:** reserve the maximum cost in one atomic SQL statement, call the model, then settle the real cost. Twenty parallel calls near the limit cannot overspend.
- **Kill switches** that admins flip without a deploy.
- **Append-only usage rows with numbers only** (tokens, cost, latency, status; never prompt or reply). The database itself rejects text in the error column.
- **Zero-data-retention routing** requested on every call.
- **My own small agent loop** for the coach instead of an agent framework. A day-1 spike of Koog (JetBrains) worked, but it logged prompts at DEBUG and tool arguments at ERROR, which fails the "no health text in logs" rule.
- **On-device vs cloud:** small, structured, foreground jobs (like a one-line workout summary) can run on the phone's own model through `AiRouter`; the coach chat stays in the cloud. On-device calls bypass the gateway because nothing leaves the phone.

**Why.** One door means cost, safety and model choice are decided in one place.

**Trade-off.** I maintain a tool loop, SSE streaming and a provider adapter myself. A fatter framework would save
code but bring logging and control I cannot fully audit.

**Where.** `server/modules/ai/src/main/kotlin/app/repcoach/server/ai/` (`AiGateway.kt`, `DefaultAiGateway.kt`,
`SpendGuard.kt`, `KillSwitches.kt`, `CallRecorder.kt`, `OpenRouterProvider.kt`),
`server/modules/companion/src/main/kotlin/app/repcoach/server/companion/agent/LoopCoachAgent.kt`,
`shared/src/commonMain/kotlin/app/repcoach/ai/AiRouter.kt`, `docs/PRD-addendum-ai-routing.md`, `docs/learn/ai-gateway.md`.

## 9. Companion memory and plan safety

**Problem.** The coach should remember "my knee hurts" and never put deep squats in the next plan.

**Decision.** Memories are plain rows in **Postgres plus rules**, not a vector database or graph framework.
Injury, goal, equipment and preference memories are always sent; others are retrieved by matching entities
(muscles, joints) within a token budget. One class (`MemoryStore`) is the only door to the memory tables and holds
the consent check. Memory text goes into the prompt as marked, escaped *data*. A memory the user deleted leaves a
text-free marker so the nightly job never re-adds it.

**Safety is code, not trust:** every plan the model proposes passes `PlanValidator`. It swaps or flags exercises that
load an injured area (rules from muscles and exercise names), and swaps or drops exercises that need gear the user lacks.

**Why.** No second service and no second copy of health data; behaviour is testable with plain assertions. I will add
pgvector only if evals show misses.

**Trade-off.** Retrieval is rule-based, so loose facts phrased unexpectedly can be missed.

**Where.** `server/modules/memory/src/main/kotlin/app/repcoach/server/memory/MemoryStore.kt` and `MemoryRetriever.kt`,
`server/modules/companion/src/main/kotlin/app/repcoach/server/companion/tools/PlanValidator.kt`,
`.../companion/safety/ExerciseRisk.kt` and `EquipmentRules.kt`; `docs/learn/companion-memory.md`.

## 10. Security basics

**Problem.** A public API that spends money and holds health data is a target.

**Decision.**
- **Firebase Auth** for sign-in; the server **verifies the ID token itself** on every request.
- **App Check** as a second token proving the request comes from my real app (rolled out as off / monitor / enforce).
- **Rate limits where the cost happens** (per user for the API, per IP for the admin login).
- **Admin panel** with **server-side sessions** (the cookie holds random bytes; the table stores only their hash), **TOTP** two-factor, CSRF tokens, and **an audit row for every admin write** in the same transaction as the change.

**Why.** Never trust the client; make a leaked table useless; and make "who changed what" impossible to skip.

**Trade-off.** Per-user rate-limit counters live in one server's memory (fine for one instance, a known item before scaling).

**Where.** `server/core/src/main/kotlin/app/repcoach/server/core/auth/` (`FirebaseIdTokenVerifier.kt`, `AppCheck.kt`,
`RateLimits.kt`), `server/admin/src/main/kotlin/app/repcoach/server/admin/` (`AdminSessions.kt`, `Totp.kt`,
`AdminAction.kt`, `Csrf.kt`).

## 11. Design system and adaptive UI

**Problem.** Two native UIs and a web page should look like one product, on phones, tablets and foldables.

**Decision.** `docs/design/tokens.json` is the **single source of truth**; a small Kotlin tool generates the Compose,
Swift and CSS token files, and a check fails if the generated files are stale. The theme **follows the system**
appearance. Layouts are chosen by **window size class** (compact / medium / expanded), **never by device type or
orientation**; foldables get list-detail on expanded and a tabletop layout for the active workout.

**Why.** A colour changes in one place. Size classes handle tablets, split-screen and foldables with one rule.

**Trade-off.** The generator is more code than hand-written constants, and each screen needs adaptive thought.

**Where.** `docs/design/tokens.json`, `tools/design-tokens/src/main/kotlin/app/repcoach/tools/tokens/Generator.kt`,
`androidApp/src/main/kotlin/app/repcoach/android/ui/theme/generated/YbTokens.kt`,
`iosApp/iosApp/DesignSystem/Tokens.generated.swift`, `androidApp/src/main/kotlin/app/repcoach/android/ui/workout/SessionLayouts.kt`.

## 12. Testing strategy and agent workflow

**Problem.** AI writes code fast, so I cannot read every line. The safety net has to be automatic.

**Decision.** Tests are written **with** the code (I do not do TDD). **Mutation checks** (break the rule once,
confirm a test fails) are for security and money code only. Server tests use **Testcontainers Postgres**, so SQL,
locks and grants are tested for real. **Maestro** (mobile) and **Playwright** (web/admin) E2E run only for what the
change touches, and the **full gate runs once per milestone**, right before merge.

**Agent lesson: design bug classes out up front.** After the M10 review found nine kinds of bugs (a block quietly
undone by a retry, an unguarded path to money, consent checked in two places, work lost on shutdown, ...), I turned them
into a checklist that goes into every planner and executor brief. M11 was planned so those classes could not appear.

**Why.** Real databases catch what mocks hide; scoped E2E keeps the loop fast; a checklist is cheaper than finding
the same bug again in review.

**Trade-off.** Mutation checks and Testcontainers cost time, so I spend them only where a bug is expensive.

**Where.** `.claude/skills/unit-testing/SKILL.md`, `.claude/skills/e2e/`, `scripts/e2e.sh`, `scripts/ci-local.sh`,
`docs/learn/companion-memory.md` (section 7, the checklist in use), `CLAUDE.md` ("Definition of done").

## 13. Local-first development

**Problem.** Cloud accounts (auth, email, AI, stores) take time to set up and would block every milestone.

**Decision.** Every cloud service has a **local stand-in**: Docker Postgres, the Firebase Auth emulator, Mailpit for email,
and a **fake AI model** (a scripted provider) used when no key is configured. Anything that truly needs a real account
is parked on a "deferred" list instead of blocking the milestone.

**Why.** Anyone can clone the repo and run the whole product with `./scripts/dev-up.sh`, and tests never depend on a
paid service or the network.

**Trade-off.** Some behaviour (real App Check, real provider errors) can only be proven later, against real services.

**Where.** `infra/local/docker-compose.yml`, `scripts/dev-up.sh`,
`server/modules/ai/src/main/kotlin/app/repcoach/server/ai/FakeAiProvider.kt`, `docs/DEVELOPMENT.md`.

---

**In progress (not on `main` yet): email.** An email outbox with a worker that sends it, signed one-click
unsubscribe links, and a password reset that does not reveal whether an address has an account (anti-enumeration).
I will write it up here once it is merged.
