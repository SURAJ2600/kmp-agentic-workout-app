# The AI gateway (M09)

Every cloud AI call in YeahBuddy goes through **one door**: the gateway in `server/modules/ai/`.
This guide explains how that door works, why it is built this way, and how to run it on your Mac.
No phone or shared (KMP) code changed in M09: it is all server, database, admin and scripts.

> Code lives in `server/modules/ai/src/main/kotlin/app/yeahbuddy/server/ai/`. Plan: `docs/plans/M09-ai-gateway.md`.

## 1. The idea in Android words

| Server idea | Android analogy |
|---|---|
| **Gateway** (`AiGateway`) | A `Repository` every ViewModel must use. Nobody calls Retrofit directly, so caching, logging and limits live in one place. |
| **Kill switches** | Firebase Remote Config flags, but checked **on the server** on every call, so a flag takes effect on the next request. |
| **`AiProvider`** interface | The Retrofit `interface ApiService`. `OpenRouterProvider` is the real one, `FakeAiProvider` the fake. |
| Ktor **`MockEngine`** | OkHttp `MockWebServer`: a fake OpenRouter inside the test. |
| `server/api/src/dev/` source set | A **product flavor** (`dev`) whose code is not in the `release` build. |
| **Spend guard** | A daily data/quota limit, but in money, shared by all users. |

Why one door? Money. A bug that loops AI calls can cost real dollars in minutes. With one door we can
turn AI off, cap daily spend, switch models in the admin and record every call, **without a deploy**.

## 2. The call flow

```
 caller (M10 chat later, dev ping now)
        |
        v
 1. KILL SWITCH?   all / companion / task:<x>   -- off --> 503 companion_paused (row: blocked)
        |
 2. ROUTE          ai.model_routes: primary model + ONE fallback for this task
        |            (missing or disabled --> task_disabled)
 3. ACCESS POLICY  "may this user spend?"  (M08 will plug credits in here)
        |
 4. SPEND GUARD    reserve worst-case $ on today's row (one SQL statement)
        |            (would pass the limit --> 503 companion_paused, row: blocked)
        v
 5. PROVIDER       OpenRouter, primary model, streaming
        |
        |-- failed BEFORE the first word? --> 6. FALLBACK model (steps 4+5 again)
        |
        v
 7. SETTLE         real cost moves into "spent", reservation released
                   + ONE ai.ai_calls row per attempt (numbers only, no text)
                   + AccessTicket.settle(cost, aiCallId)   <- after the row exists
```

Key files:

| Step | File |
|---|---|
| flow | `DefaultAiGateway.kt`, `AttemptRunner.kt` (one attempt) |
| 1 | `KillSwitches.kt` (`all`, `companion`, `task:<wire>`, `model:<id>`) |
| 3 | `AccessPolicy.kt` |
| 4 | `SpendGuard.kt` |
| 5 | `OpenRouterProvider.kt`, `SseLines.kt`, `FakeAiProvider.kt` |
| 7 | `CallRecorder.kt`, `AiRepository.kt`, `CostMath.kt` |

A kill switch is a **target state** ("companion = OFF"), never a toggle. Clicking twice cannot flip it back by accident.

## 3. Streaming and SSE

Models answer word by word. OpenRouter sends that as **SSE** (Server-Sent Events): one long HTTP
response whose body is text lines:

```
data: {"choices":[{"delta":{"content":"Hi"}}]}

: OPENROUTER PROCESSING            <- keep-alive comment, ignore (starts with ":")

data: {"choices":[{"delta":{"content":" there"}}], "usage":{"cost":0.000055}}

data: [DONE]
```

`SseLines.kt` reads those lines; `OpenRouterProvider` turns them into a Kotlin `Flow` of text pieces.
Gotchas we handled: keep-alive lines, the **usage and cost only arrive in the last event**, and a stream
that is cut by the client (then we estimate the cost).

Ktor's CIO client has a **15 s default request timeout** that would cut a long stream. We turned it off:
the gateway owns the timeouts (45 s per attempt, 100 s total, below the 2-minute idempotency lease).

## 4. Fallback: only before the first word

Each route has a primary and at most one fallback model. Rule:

- Primary **failed before it sent anything** (5xx, timeout, 404 model, no ZDR endpoint) --> try the fallback.
- Primary already **sent words** and then broke --> do **not** retry. The user already saw half an answer;
  a second model would start over and cost twice. We end the call with an error row.
- 401 / 402 (our key or credit problem) --> no fallback, an ERROR log without the key. The fallback uses the same key.

Both models failed --> 503 `model_unavailable`. Switching a model off (`model:<id>` switch) just means "use the fallback".

## 5. The spend guard and the race it prevents

Wrong way ("read, decide, write"):

```kotlin
val spent = readSpentToday()          // both requests read 3.99 $
if (spent + cost <= limit) {          // both think "OK, limit is 4"
    writeSpent(spent + cost)          // both pay -> 4.5 $ spent
}
```

Twenty parallel calls near the limit would all pass. The fix is to make the database check and write
in **one statement** (`SpendGuard.kt`):

```sql
WITH lim AS (SELECT CASE WHEN ? THEN hard_limit_micros ELSE soft_limit_micros END AS micros
             FROM ai.spend_settings)
UPDATE ai.spend_days d SET reserved_micros = d.reserved_micros + ?
FROM lim
WHERE d.day = ? AND (lim.micros IS NULL OR d.spent_micros + d.reserved_micros + ? <= lim.micros)
RETURNING d.spent_micros, d.reserved_micros, lim.micros
```

- A row comes back --> we **hold** the money (reserve). No row --> blocked.
- After the call, `settle` moves the real cost into `spent_micros` and gives the reservation back.
- Crash between reserve and settle? The money stays reserved for that day: the safe direction.
- Two limits: **soft** ($2/day) pauses background work (memory upkeep, proactive, photo, report);
  **hard** ($4/day) stops everything including chat. Hard may be empty = chat never stops.
- Days are UTC. A call that crosses midnight settles on the day it reserved.

`SpendGuardIT` runs 20 parallel reserves near the limit and checks the total is exact.

### READ COMMITTED vs REPEATABLE READ

Postgres isolation level = how much of other people's in-flight changes your transaction sees.

| Level | Behaviour for our UPDATE |
|---|---|
| **READ COMMITTED** | The second `UPDATE` of the same row **waits** for the first to commit, re-reads the new numbers, re-checks the limit, and matches nothing if it is now over. This is what we want. |
| **REPEATABLE READ** | The second one works on an old snapshot and Postgres aborts it with a *serialization error*. We would need retries. |

We measured in step S4 that **Exposed 1.6.1 already defaults to READ COMMITTED** on Postgres. We still set it
explicitly with the helper `readCommitted { }` (`server/core/.../db/ReadCommitted.kt`), so that a library
upgrade can never silently change money code. (Sync pull and catalog reads set REPEATABLE READ explicitly, on purpose.)

The pool has only 5 connections, so we **never hold a transaction while waiting for the model**: reserve (short
tx) -> HTTP call (no tx) -> settle (short tx).

## 6. Money is whole "micros"

1 micro = one millionth of a dollar. `$4` = `4_000_000` micros, stored as `bigint`.
Floats make `0.1 + 0.2 != 0.3`; integers never drift. OpenRouter sends `usage.cost` as a float, so
`CostMath.kt` converts it with `BigDecimal` and rounds **up**. Our cost includes OpenRouter's ~5.5% credit fee
(`ai.feeBasisPoints = 550`; 550 basis points = 5.5%). Prices per million tokens sit in `ai.model_prices`.

## 7. The idempotency fencing-token fix

M09 also fixed an old bug in `server/core/.../http/Idempotency.kt` (used by `DELETE /v1/me`).
An idempotency key makes a retried request run once. A claim expires after a 2-minute **lease**, so a crashed
server does not block the user forever. The bug, as a race story:

- **A** claims key K, then is very slow (GC pause, slow DB).
- Lease runs out. **B** retries, takes over K and starts working.
- **A** wakes up and calls `complete(K)` / `release(K)`. Both only filtered on `(user_id, key)`, so A **deleted or
  overwrote B's row**. Then **C** (another retry) sees no claim and runs the work a third time.

Fix = a **fencing token**: each claim writes a fresh random `claim_token` (migration `V010`). `complete` and
`release` only touch the row while it still carries *their* token. A's late call matches nothing.
Think of a coat-check ticket: only the ticket holder can collect or dump the coat.

## 8. Privacy rules: numbers only, no text

`ai.ai_calls` holds one row per attempt: task, model, tokens, cost, latency, status. **Never** the prompt or reply.

- The DB itself refuses text: `error_code` has a CHECK `~ '^[a-z0-9_]{1,40}$'` (a short code, not a message).
  A tiny check like this beats "remember not to".
- `ai_calls` is append-only (triggers block UPDATE, DELETE and TRUNCATE).
- Provider error bodies often **echo the prompt**, so we never log them. Only status codes and our own codes.
- Every request asks OpenRouter for `provider: {zdr: true, data_collection: "deny"}` (see glossary).
- The demo checked it: 0 hits of the prompt or reply text in the API log.

## 9. Dev-only AccessPolicy, proven absent from the image

`AccessPolicy` answers "may this user spend?". Real rules (subscription, credits) arrive in **M08**. Until then
the dev source set `server/api/src/dev/` has `DevAllowAllAccessPolicy` (everyone, guests too) and the route
`POST /v1/dev/ai/ping`. The production default is `DenyAllAccessPolicy`.

How does the api find dev code without importing it? **ServiceLoader**: Java reads a text file
`META-INF/services/app.yeahbuddy.server.ai.DevAiExtension` listing implementation class names. If the class
is on the classpath it is used, if not, nothing happens. In the container image (Jib) the dev source set is not
on the classpath. Two guards:

1. `AiWiring` stops the server if the extension shows up outside local/dev.
2. `DevCodeAbsentFromImageTest` loads **only Jib's exact classpath** with a fresh class loader and asserts the
   dev class and service file are missing. It is like unzipping the release APK to check no dev-flavor class is inside.

Staging and prod also refuse to start with a blank `OPENROUTER_API_KEY`; local/dev with a blank key uses the fake model.

## 10. The seam for M08 (credits)

```kotlin
interface AccessPolicy { suspend fun reserve(request: AccessRequest): AccessDecision }   // Granted(ticket) | Denied(reason)
interface AccessTicket { fun creditsFor(costMicros): Int
                         suspend fun settle(costMicros: Long, aiCallId: UUID)   // AFTER the ai_calls insert
                         suspend fun release() }                                // nothing delivered
```

Order matters: the `ai_calls` row is written **first**, then `ticket.settle(..., aiCallId)`, so the M08 credit
ledger can point at that row with a foreign key. `userId` always comes from the verified token, never the body.
M08 only has to write a real `AccessPolicy`; the gateway does not change.

## 11. Koog vs OpenRouter (you asked)

| | What it is | Role |
|---|---|---|
| **Koog** (JetBrains) | An **agent library**: prompts, tools, conversation loops in Kotlin | Used in **M10** (chat). Not in M09. |
| **OpenRouter** | A **model provider**: one API and one key for hundreds of models, one bill | Used **now**, behind `AiProvider`. |

Koog is not a provider: it still needs a model API behind it, and it will call **through this gateway**
(its `LLMClientAPI` maps 1:1 to our interface). So you need both.

**Now (M09 to the closed test): OpenRouter only.** Same list prices as the model makers plus ~5.5% fee
One key, ZDR per request, models switched in admin, cost returned per call.

**Later:** the gateway only knows `AiProvider`. A direct provider is one new class (`GoogleProvider`,
`AnthropicProvider`) plus a small `RoutingProvider` that picks by model-id prefix (`google/...`). Our fallback
then works across companies. Switch when AI spend grows large or when EU data residency
is needed (decision item in M19).

## 12. Admin pages

At `http://localhost:8081` (super-admin writes, any admin reads):

- **Models & switches** (`/ai/models`): prices, routes (task -> primary + fallback + max tokens + max cost), a price refresh from OpenRouter.
  Editing a stale route returns 409 (someone else changed it first).
  The same page has the kill switches and the spend limits (soft/hard).
- **AI usage** (`/ai/usage`): today's spend, calls by task/model, status, from `ai.ai_calls`.

Every change writes an audit row in the same transaction (`adminAction { }`).

## 13. Run it locally

Each step says what it does.

```sh
./scripts/dev-up.sh        # starts Postgres, Firebase emulator, API (:8080) and admin (:8081)
```

1. **Add a route.** Open admin -> **AI models**, or use SQL (no seed routes exist). Example that fails on purpose:

   ```sql
   -- psql into the local DB first (see run-the-apps.md); model ids must look like vendor/name
   INSERT INTO ai.model_prices (model, input_micros_per_mtok, output_micros_per_mtok, source) VALUES
     ('local/fail-primary', 100000, 400000, 'manual'), ('demo/local-fallback', 100000, 400000, 'manual');
   INSERT INTO ai.model_routes (task, primary_model, fallback_model, max_output_tokens, max_cost_micros)
     VALUES ('chat', 'local/fail-primary', 'demo/local-fallback', 500, 10000);
   ```
   (Check column names in `V011__ai_gateway.sql`; the admin form is the safer way.)
2. **Ping:**

   ```sh
   ./scripts/ai-ping.sh                  # chat: signs in a fresh emulator user, POST /v1/dev/ai/ping
   ./scripts/ai-ping.sh memory_upkeep    # a system-billed task
   ```
3. Model ids starting with **`local/fail`** make the **fake** provider fail on purpose. So the example route
   shows the fallback: the answer says `"model": "demo/local-fallback", "attempt": 2`, and `ai.ai_calls` has
   two rows (attempt 1 `error provider_5xx`, attempt 2 `ok`).
4. **Kill switch:** in admin turn **Companion** off, ping `chat` -> `503 companion_paused`; `memory_upkeep` still works.
5. **Spend guard:** set the hard limit to 1 micro -> chat blocked; soft = 1 micro and hard empty -> memory_upkeep blocked, chat allowed.

**Real key (only when you want a real model):** create the key at openrouter.ai (set a **$5 credit limit**), then
put it in `infra/local/.env`:

```
OPENROUTER_API_KEY=sk-or-...
```

That file is **git-ignored: never commit it, never paste the key in chat or in `application.conf`**. Restart
`./scripts/dev-up.sh`. With the key blank the server uses the fake model.

Peek at the rows:

```sql
SELECT task, model, attempt, status, error_code, cost_micros, cost_source FROM ai.ai_calls ORDER BY created_at DESC LIMIT 5;
```

### Prompt caching and a local Ollama model (M10)

**Prompt caching** = the provider remembers the start of a prompt it saw a moment ago, and bills a second read of
it at a big discount. Android analogy: an HTTP cache for the first half of a request body. The coach's system block
(rules + persona + facts) is the same on every turn, so `ContextBuilder` marks it `AiMessage.System(text, cache =
true)`. `OpenRouterProvider` then sends it as a text part with `"cache_control": {"type": "ephemeral"}` — **only**
for `anthropic/…` and `google/…` models (OpenAI-style models cache on their own). The usage chunk's
`prompt_tokens_details.cached_tokens` / `cache_write_tokens` land in `ai.ai_calls.cached_input_tokens` /
`cache_write_tokens` (V013), and the admin usage page shows a **Cached** % column.

Expected: a prompt **below the model's minimum (about 1,024–4,096 tokens) is never cached**, so short chats show
`0 %`. That is not a bug.

**Ollama** (optional, dev only) runs a small model on your Mac: `ollama serve`, `ollama pull qwen3:4b`, set
`OLLAMA_BASE_URL=http://localhost:11434/v1` in `infra/local/.env`, then point a route at `ollama/qwen3:4b` (add a
manual price row 0/0 first). `PrefixRoutingProvider` sends `ollama/…` ids to `OpenAiCompatibleProvider`; every
other id still goes to OpenRouter or the fake. With `OLLAMA_BASE_URL` set and `APP_ENV` staging/prod, **the server
refuses to start** (`AiWiringTest`).

## 14. Tests you can read

| Test | Proves |
|---|---|
| `SpendGuardIT` | reserve/settle SQL, 20 parallel calls near the limit stay exact |
| `AiGatewayIT` | route, fallback only before first word, kill switches, cancel, no text in rows/logs |
| `OpenRouterProviderTest` | SSE parsing and error mapping against fixtures with `MockEngine`; `cache_control` only on anthropic/google |
| `OpenAiCompatibleProviderTest` | the Ollama request (no auth, prefix stripped) and prefix routing, with `MockEngine` |
| `AiGatewayMigrationsIT` | V011 CHECKs and triggers (error_code, append-only) |
| `IdempotencyStoreIT` | fencing token: a stale holder cannot complete or release |
| `DevCodeAbsentFromImageTest` | dev code is not in the image classpath |
| `AdminAiIT`, `e2e/web/tests/admin-ai.spec.ts` | admin pages |

## 15. Glossary

| Term | Meaning |
|---|---|
| **SSE** | Server-Sent Events: a long HTTP response of `data: ...` lines, how models stream words. |
| **ZDR** | Zero Data Retention: the model host promises not to store prompts. We request it per call. |
| **READ COMMITTED** | Postgres isolation level: each statement sees the latest committed data; row-update conflicts wait. |
| **micros** | Millionths of a dollar as an integer, so money never has float errors. |
| **ServiceLoader** | Java's plug-in finder: reads `META-INF/services/<interface>` and creates the listed classes if present. |
| **Fencing token** | A random ticket stored with a claim; only the current holder's ticket may finish or free it. |
| **Reserve / settle** | Hold the worst-case cost first, then replace the hold with the real cost. |
| **Basis points** | 1/100 of a percent: 550 bp = 5.5%. |
| **Kill switch** | An admin-controlled OFF flag read on every call. |

## 16. Quiz yourself

1. Why can the spend guard not be `if (spent + cost <= limit)` in Kotlin?
2. Why do we not fall back after the first word was sent?
3. What stops a prompt from ending up in `ai_calls`?
4. How do we know dev-only code is not in the production image?
5. Why do you need both Koog and OpenRouter?
