# M09 — AI gateway: plan (approved 2026-11-25)

Approved by the owner ("as per plan you can do it … take the good step and complete it and push"). Decisions D1–D4 = the recommended defaults below.

## Goal
Every server-side cloud AI call goes through ONE gateway: route from `model_routes` + one fallback, kill switches, atomic global daily spend guard, one `ai_calls` row per attempt with NO prompt/reply text, admin pages to manage it. M10 (chat on Koog) and M08 (credits) plug in without reshaping it.

## Decisions
| # | Decision |
|---|---|
| D1 | Two spend tiers: **soft** limit pauses non-essential tasks (memory upkeep, proactive, photo, report) + WARN log; **hard** limit stops everything incl. chat ("The companion is taking a short break"). Hard can be empty = chat never stops (PRD behaviour). |
| D2 | Start limits: soft $2/day, hard $4/day (V011 seed). OpenRouter key credit limit $5 (total). |
| D3 | Closed testers (release plan B, after M11) get AI via an admin **allowlist** `AllowlistAccessPolicy` — built just before the closed test, NOT in M09 (M19/M11 follow-up item). |
| D4 | First chat models: primary `google/gemini-3-flash`, fallback `anthropic/claude-haiku-4.5`, $0.01 max/call — entered in admin at the demo, changeable. |
| Defaults | UTC days; cost includes 5.5% OpenRouter fee (`ai.feeBasisPoints=550`); kill switch + spend guard → 503 `companion_paused` + `Retry-After: 60`; both models failed → 503 `model_unavailable`; new switch key `all`; AI admin writes super-admin only, reads any admin; no seed routes/prices; blank key → fake provider in local/dev, staging/prod refuse to start; spend reservation per attempt = min(route.max_cost_micros, priced estimate). |
| Approach | A1 claim_token column · B1 own two attempts · C1 reserve/settle in one SQL row · D1 `dev` source set + env guard · E streaming core now · F no Koog in M09 (M10 adapter maps 1:1). |

The owner actions (not code): create OpenRouter key ($5 limit); OpenRouter Settings → Privacy: prompt logging off, paid-model training off; put key in `infra/local/.env` as `OPENROUTER_API_KEY=…`.

## Facts the plan rests on (checked)
- `server/core/src/main/kotlin/app/yeahbuddy/server/core/http/Idempotency.kt`: `claim()` 151–193 takes over after `IN_PROGRESS_LEASE` 2 min; `complete()`/`release()` (195–206) filter only `(user_id, key)` = the bug. Caller: `DELETE /v1/me` (`IdentityRoutes.kt:40`). Table `V004__ops_idempotency.sql`; fake `server/core/src/test/.../InMemoryIdempotencyStore.kt`; tests `IdempotencyStoreIT.kt`.
- Migrations end at V009. Exposed 1.6.1 defaults to READ COMMITTED on Postgres (measured in S4); money/idempotency code still sets it explicitly; sync pull + catalog set REPEATABLE READ explicitly.
- API wiring `server/api/.../Application.kt` (`module()` lazy deps, `configureApi()`); dev-only route precedent `routes/MediaRoutes.kt:29-35` with `DeployEnv` (`server/core/.../auth/FirebaseConfig.kt:13`).
- Config HOCON `server/api/src/main/resources/application.conf` with `${?ENV}`; `infra/local/.env` git-ignored, exported by `scripts/dev-up.sh:36-41` to API + admin.
- `/v1/config` (`routes/ConfigRoutes.kt`) never fills `killSwitches`; shared `ConfigResponse.KillSwitches(companion, photo)` exists.
- Admin: `server/admin/.../Application.kt:41-58` `requireAdmin(ctx[, SUPER_ADMIN])`; `AdminAction.kt` `adminAction{}` (change + audit row in one tx), `nextStamp()`; rail from `enum Area` (`AdminTables.kt:75`). Design screens `docs/design/admin.html` `s-ai`, `s-usage`.
- Design DDL `docs/text/3-Database-Design.txt:924-990`; flow `docs/text/2-System-Design.txt` "Model routing", "Global spend guard".
- DB pool `server/core/.../db/Database.kt:28` MAX_POOL_SIZE = 5.
- `ktor-client-cio`, `ktor-client-mock` in `gradle/libs.versions.toml` (Ktor 3.6.1).
- OpenRouter: usage incl. `usage.cost` always sent in the final SSE event; `provider:{zdr:true, data_collection:"deny"}`; keep-alive lines start with `:`.
- Koog 1.3.0 `LLMClientAPI`: `execute(prompt, model, tools)` / `executeStreaming(...): Flow<StreamFrame>`.

## Brief for every executor
- Read `config/detekt/detekt.yml` first (LongMethod 60, CyclomaticComplexMethod 15, ReturnCount 2, LongParameterList 6/7, TooManyFunctions 11, MaxLineLength 120, MagicNumber in main). Small functions.
- `./gradlew spotlessApply && ./scripts/lint.sh kotlin` BEFORE the first build.
- Only the step's tests. Don't stop the shared Gradle daemon. Check real exit codes.
- Mutation checks ONLY where marked (S1, S4, S5, S6). NO other mutation checks.
- Commits `feat(M09): …` / `fix(M09): …`, author `<your-email>`, NO Claude/co-author lines.

## Steps
| Step | Files | Tests | Done when | Wave/lane |
|---|---|---|---|---|
| S1 Idempotency ownership | `V010__ops_idempotency_claim_token.sql`, `core/http/Idempotency.kt`, `core/ops/IdempotencyKeys.kt`, `InMemoryIdempotencyStore.kt`, `IdempotencyStoreIT.kt` (+ callers) | 3 new ITs; mutation check | `:server:core:test --tests '*Idempotency*'` green | wave 1 lane A |
| S2 V011 AI schema | `V011__ai_gateway.sql`, `server/core/src/test/.../db/AiGatewayMigrationsIT.kt` | grants, trigger, CHECKs | `:server:core:test --tests '*AiGatewayMigrationsIT'` | wave 1 lane B |
| S3 `:server:modules:ai` skeleton + types + providers | `settings.gradle.kts`, root `build.gradle.kts` (kover), `server/modules/ai/build.gradle.kts`, `…/ai/{AiTypes,AiProvider,OpenRouterProvider,SseLines,FakeAiProvider,CostMath}.kt` | `OpenRouterProviderTest` (MockEngine), `CostMathTest`, `FakeAiProviderTest` | `:server:modules:ai:test` | wave 1 lane C |
| S4 Persistence, spend guard, kill switches | `…/ai/{AiTables,AiRepository,SpendGuard,KillSwitches}.kt` + ITs | `SpendGuardIT` (concurrency), `KillSwitchesTest`, `AiRepositoryIT`; mutation check | `:server:modules:ai:test` | wave 2 (after S2+S3) |
| S5 Gateway + AccessPolicy seam | `…/ai/{AiGateway,DefaultAiGateway,AccessPolicy,DenyAllAccessPolicy,AiErrors}.kt`, `AiGatewayIT.kt` | fallback, kill switch, spend guard, cancel, no-text, access; mutation check | `:server:modules:ai:test` | wave 3 lane A |
| S6 API wiring + dev source set + config | `server/api/build.gradle.kts`, `server/api/src/dev/kotlin/…/DevAi.kt` + `src/dev/resources/META-INF/services/…`, `Application.kt`, `routes/ConfigRoutes.kt`, `application.conf`, `…/ai/AiWiring.kt`, `infra/local/.env.example`, `scripts/dev-up.sh`, `scripts/ai-ping.sh`, tests | `DevCodeAbsentFromImageTest`, `AiWiringTest`, `DevAiPingIT`, `ConfigKillSwitchesTest`; mutation check | `:server:api:test` | wave 4 |
| S7 Admin pages + Playwright | `server/admin/{AiPages,AiService,PriceRefresh}.kt`, `AdminTables.kt` (Area), admin `Application.kt`, `admin.css` (if needed), admin `application.conf`, `AdminAiIT.kt`, `e2e/web/tests/admin-ai.spec.ts` | IT + Playwright | `:server:admin:test` + `npx playwright test -c playwright.admin.config.ts admin-ai` | wave 3 lane C (∥ S5) |
| S8 Demo, docs, full gate | status, `docs/learn/ai-gateway.md`, `BUILD-JOURNAL.md`, `handbook.html`, `HANDOVER.md`, `M19-launch.md`, `M08-*.md` | full gate + CI command | evidence `~/Desktop/QA-findings/M09/` | main session |

### S1 — Idempotency ownership
Race: A claims K, runs >120 s; retry B takes over the stale claim; A fails → `release()` deletes B's live claim → retry C runs concurrently with B (double run; in M08 a double charge). Or A succeeds → `complete()` overwrites B's in-progress row; C replays while B still runs.
Fix:
- `V010`: `ALTER TABLE ops.idempotency_keys ADD COLUMN claim_token uuid;` (nullable; old rows finished/expire within 24 h).
- `IdempotencyClaim.Claimed` → `data class Claimed(val token: UUID)`; insert and takeover both set `claim_token = UUID.randomUUID()`.
- `complete(userId, key, token, response): Boolean`, `release(userId, key, token): Boolean` filter `user_id=? AND key=? AND claim_token=? AND status_code=0`.
- Lost claim → WARN `idempotency_claim_lost route=…` (no body); still answer client A.
- Store transactions use `transactionIsolation = Connection.TRANSACTION_READ_COMMITTED`.
- KDoc: lease must exceed slowest route; AI gateway caps itself at 100 s.
Tests (IT, fixed clocks): `staleOwnerRelease_afterTakeover_keepsNewClaim`; `staleOwnerComplete_afterTakeover_doesNotOverwrite` (after B completes, C gets Replay(B)); `concurrentTakeovers_exactlyOneClaims` (10 parallel after lease → exactly 1 Claimed, no exceptions); existing tests updated.
Mutation check: drop `claim_token` from release WHERE → test 1 red; from complete → test 2 red; revert.

### S2 — V011 DDL (exact)
```sql
-- V011__ai_gateway.sql — M09 AI gateway (Database Design "AI gateway" + changes in docs/plans/M09-ai-gateway.md)
CREATE SCHEMA IF NOT EXISTS ai;

CREATE TABLE ai.model_prices (
    model                  text PRIMARY KEY
        CHECK (length(model) <= 200 AND model ~ '^[a-z0-9~][a-z0-9._~-]*/[A-Za-z0-9._:~-]+$'),
    input_micros_per_mtok  bigint NOT NULL CHECK (input_micros_per_mtok >= 0),
    output_micros_per_mtok bigint NOT NULL CHECK (output_micros_per_mtok >= 0),
    image_micros           bigint NOT NULL DEFAULT 0 CHECK (image_micros >= 0),
    source                 text NOT NULL CHECK (source IN ('openrouter_sync', 'manual')),
    created_at             timestamptz NOT NULL DEFAULT now(),
    updated_at             timestamptz NOT NULL DEFAULT now()
);

CREATE TABLE ai.model_routes (
    task              text PRIMARY KEY
        CHECK (task IN ('chat', 'photo', 'memory_upkeep', 'proactive', 'report_summary')),
    primary_model     text NOT NULL REFERENCES ai.model_prices (model),
    fallback_model    text REFERENCES ai.model_prices (model),
    max_output_tokens int NOT NULL CHECK (max_output_tokens BETWEEN 1 AND 32000),
    max_cost_micros   bigint NOT NULL CHECK (max_cost_micros BETWEEN 1 AND 1000000), -- ≤ $1 per call
    enabled           boolean NOT NULL DEFAULT true,
    updated_by        uuid,
    created_at        timestamptz NOT NULL DEFAULT now(),
    updated_at        timestamptz NOT NULL DEFAULT now(),
    CHECK (fallback_model IS NULL OR fallback_model <> primary_model)
);

-- One row per model ATTEMPT (attempt 2 = fallback). Never prompt or reply text.
CREATE TABLE ai.ai_calls (
    id              uuid PRIMARY KEY,
    user_id         text,
    task            text NOT NULL CHECK (task IN ('chat', 'photo', 'memory_upkeep', 'proactive', 'report_summary')),
    model           text NOT NULL,
    attempt         smallint NOT NULL DEFAULT 1 CHECK (attempt IN (1, 2)),
    provider        text CHECK (provider IS NULL OR length(provider) <= 100),
    generation_id   text CHECK (generation_id IS NULL OR length(generation_id) <= 100),
    request_id      text CHECK (request_id IS NULL OR length(request_id) <= 100),
    message_id      uuid,
    input_tokens    int NOT NULL DEFAULT 0 CHECK (input_tokens >= 0),
    output_tokens   int NOT NULL DEFAULT 0 CHECK (output_tokens >= 0),
    image_count     smallint NOT NULL DEFAULT 0 CHECK (image_count >= 0),
    cost_micros     bigint NOT NULL DEFAULT 0 CHECK (cost_micros >= 0),
    cost_source     text NOT NULL DEFAULT 'none' CHECK (cost_source IN ('provider', 'estimated', 'none')),
    credits_charged int NOT NULL DEFAULT 0 CHECK (credits_charged >= 0),
    billed_to       text NOT NULL CHECK (billed_to IN ('user', 'system')),
    latency_ms      int CHECK (latency_ms >= 0),
    first_token_ms  int CHECK (first_token_ms >= 0),
    finish_reason   text CHECK (finish_reason IN ('stop', 'length', 'tool_calls', 'content_filter', 'error')),
    status          text NOT NULL CHECK (status IN ('ok', 'error', 'timeout', 'blocked', 'cancelled')),
    error_code      text CHECK (error_code ~ '^[a-z0-9_]{1,40}$'),
    created_at      timestamptz NOT NULL DEFAULT now(),
    CHECK (billed_to = 'system' OR user_id IS NOT NULL),
    CHECK ((status = 'ok') = (error_code IS NULL))
);
CREATE INDEX ix_ai_calls_created ON ai.ai_calls (created_at);
CREATE INDEX ix_ai_calls_user_created ON ai.ai_calls (user_id, created_at DESC);

CREATE FUNCTION ai.reject_ai_call_change() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF TG_OP = 'UPDATE' AND current_setting('app.privacy_job', true) = 'on'
       AND (to_jsonb(NEW) - 'user_id') = (to_jsonb(OLD) - 'user_id') THEN
        RETURN NEW;
    END IF;
    RAISE EXCEPTION 'ai.ai_calls is append-only (% is not allowed)', TG_OP;
END $$;
CREATE TRIGGER ai_calls_append_only BEFORE UPDATE OR DELETE ON ai.ai_calls
    FOR EACH ROW EXECUTE FUNCTION ai.reject_ai_call_change();
CREATE TRIGGER ai_calls_no_truncate BEFORE TRUNCATE ON ai.ai_calls
    FOR EACH STATEMENT EXECUTE FUNCTION ai.reject_ai_call_change();

-- is_off = true means switched OFF.
CREATE TABLE ai.kill_switches (
    key        text PRIMARY KEY CHECK (key ~
        '^(all|companion|task:(chat|photo|memory_upkeep|proactive|report_summary)|model:[a-z0-9~][a-z0-9._~-]*/[A-Za-z0-9._:~-]+)$'),
    is_off     boolean NOT NULL DEFAULT false,
    reason     text CHECK (reason IS NULL OR length(reason) BETWEEN 1 AND 300),
    updated_by uuid,
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now()
);
INSERT INTO ai.kill_switches (key) VALUES
    ('all'), ('companion'), ('task:chat'), ('task:photo'), ('task:memory_upkeep'), ('task:proactive'), ('task:report_summary');

CREATE TABLE ai.spend_settings (
    id                boolean PRIMARY KEY DEFAULT true CHECK (id),
    soft_limit_micros bigint NOT NULL CHECK (soft_limit_micros > 0),
    hard_limit_micros bigint CHECK (hard_limit_micros IS NULL OR hard_limit_micros >= soft_limit_micros),
    updated_by        uuid,
    created_at        timestamptz NOT NULL DEFAULT now(),
    updated_at        timestamptz NOT NULL DEFAULT now()
);
INSERT INTO ai.spend_settings (soft_limit_micros, hard_limit_micros) VALUES (2000000, 4000000); -- D2

CREATE TABLE ai.spend_days (
    day             date PRIMARY KEY,
    spent_micros    bigint NOT NULL DEFAULT 0 CHECK (spent_micros >= 0),
    reserved_micros bigint NOT NULL DEFAULT 0 CHECK (reserved_micros >= 0),
    created_at      timestamptz NOT NULL DEFAULT now(),
    updated_at      timestamptz NOT NULL DEFAULT now()
);

GRANT USAGE ON SCHEMA ai TO app_api, app_admin, app_worker, app_privacy, app_readonly;
GRANT SELECT ON ai.model_prices, ai.model_routes, ai.kill_switches, ai.spend_settings TO app_api, app_worker, app_readonly;
GRANT SELECT, INSERT, UPDATE ON ai.spend_days TO app_api, app_worker;
GRANT SELECT ON ai.spend_days TO app_admin, app_readonly;
GRANT SELECT, INSERT ON ai.ai_calls TO app_api, app_worker;
GRANT SELECT ON ai.ai_calls TO app_admin;
GRANT SELECT, UPDATE (user_id) ON ai.ai_calls TO app_privacy;
GRANT SELECT, INSERT, UPDATE, DELETE ON ai.model_prices TO app_admin;
GRANT SELECT, INSERT, UPDATE ON ai.model_routes, ai.kill_switches, ai.spend_settings TO app_admin;
```
(Check role names exist in earlier migrations / CLAUDE.md conventions; adapt if a role is named differently.)
Tests `AiGatewayMigrationsIT`: app_api can't UPDATE/DELETE ai_calls nor write routes/switches/settings; app_admin can't INSERT ai_calls; owner UPDATE rejected; privacy-job user_id-only UPDATE ok, other column rejected; CHECKs (`error_code='Prompt was: hi'`, user-billed null user, primary=fallback, bad switch key, soft>hard) rejected; 7 seed switches + settings row present. Tests use unique ids — never TRUNCATE ai_calls.

### S3 — module, types, providers
`server/modules/ai/build.gradle.kts`: `yb.jvm-library`, serialization plugin, `implementation(project(":server:core"))`, ktor-client-core, ktor-client-cio, kotlinx-serialization-json, exposed-*; tests ktor-client-mock, Testcontainers, `testFixtures(:server:core)` (follow `server/modules/training`). Root build: `kover(project(":server:modules:ai"))`.
```kotlin
package app.yeahbuddy.server.ai

enum class AiTask(val wire: String, val essential: Boolean, val userFacing: Boolean) {
    CHAT("chat", true, true), PHOTO("photo", false, true), MEMORY_UPKEEP("memory_upkeep", false, false),
    PROACTIVE("proactive", false, false), REPORT_SUMMARY("report_summary", false, false)
}
enum class BilledTo(val wire: String) { USER("user"), SYSTEM("system") }

/** userId ALWAYS from call.user.uid, never from a request body or the model. */
data class AiCallContext(
    val task: AiTask, val billedTo: BilledTo, val userId: String?,
    val messageId: UUID? = null, val requestId: String? = null,
) { init { require(billedTo == BilledTo.SYSTEM || userId != null) } }

sealed interface AiMessage {
    data class System(val text: String) : AiMessage
    data class User(val text: String) : AiMessage
    data class Assistant(val text: String?, val toolCalls: List<AiToolCall> = emptyList()) : AiMessage
    data class ToolResult(val toolCallId: String, val text: String) : AiMessage
}
data class AiTool(val name: String, val description: String, val parameters: JsonObject)
data class AiToolCall(val id: String, val name: String, val argumentsJson: String)

data class AiRequest(
    val messages: List<AiMessage>, val tools: List<AiTool> = emptyList(),
    val maxOutputTokens: Int? = null, val temperature: Double? = null, val jsonSchema: JsonObject? = null,
)
enum class FinishReason { STOP, LENGTH, TOOL_CALLS, CONTENT_FILTER, ERROR }
data class AiUsage(val inputTokens: Int, val outputTokens: Int, val costMicros: Long, val estimated: Boolean)
data class AiResult(
    val text: String, val toolCalls: List<AiToolCall>, val finishReason: FinishReason,
    val model: String, val attempt: Int, val usage: AiUsage, val callId: UUID, val creditsCharged: Int,
)
sealed interface AiStreamEvent {
    data class TextDelta(val text: String) : AiStreamEvent
    data class ToolCall(val call: AiToolCall) : AiStreamEvent
    data class Finished(val result: AiResult) : AiStreamEvent
}
interface AiProvider { fun stream(model: String, request: AiRequest, maxOutputTokens: Int): Flow<ProviderEvent> }
sealed interface ProviderEvent {
    data class Text(val text: String) : ProviderEvent
    data class ToolCalls(val calls: List<AiToolCall>) : ProviderEvent
    data class Done(val finish: FinishReason, val inputTokens: Int?, val outputTokens: Int?,
                    val costUsd: BigDecimal?, val provider: String?, val generationId: String?) : ProviderEvent
}
class ProviderException(val code: ProviderError) : Exception(code.wire) // message = code ONLY
enum class ProviderError(val wire: String, val fallback: Boolean) {
    TIMEOUT("timeout", true), NETWORK("network", true), RATE_LIMITED("rate_limited", true),
    SERVER("provider_5xx", true), MODEL_NOT_FOUND("model_not_found", true), BAD_REQUEST("bad_request", true),
    NO_ENDPOINT("no_endpoint", true), STREAM_ERROR("stream_error", true), INVALID_RESPONSE("invalid_response", true),
    UNAUTHORIZED("provider_unauthorized", false), NO_CREDITS("provider_credits", false),
    MODERATION("moderation", false),
}
```
`OpenRouterProvider(client, apiKey, baseUrl, appTitle, referer)`: `POST {baseUrl}/chat/completions`, headers `Authorization: Bearer`, `X-Title`, `HTTP-Referer`; body model, messages (OpenAI shape incl. tool_calls/tool_call_id), tools, `stream:true`, `max_tokens`, temperature, `response_format` only with schema, `provider:{zdr:true, data_collection:"deny"}`; NO `user` field. Hand-parsed SSE: skip blank + `:` lines, stop at `data: [DONE]`, assemble tool-call fragments by index, final usage (`prompt_tokens`, `completion_tokens`, `cost` → BigDecimal), `error` object in a chunk → STREAM_ERROR. Status map: 400 BAD_REQUEST (or MODEL_NOT_FOUND by `error.code`; never log body), 401 UNAUTHORIZED, 402 NO_CREDITS, 403 MODERATION, 404 NO_ENDPOINT, 408/timeout TIMEOUT, 429, 5xx. `SerializationException` → INVALID_RESPONSE without original message. No Ktor `Logging` plugin.
`FakeAiProvider`: "Hi from the local fake model." in 3 deltas, usage 12 in / 8 out, costUsd null, provider "fake"; configurable failure.
`CostMath`: `estimateMicros = ceil((inTok*in + outTok*out)/1_000_000)`; `withFee = ceil(micros*(10_000+bps)/10_000)`; `usdToMicros(BigDecimal)` round up; `inputTokenEstimate(chars) = ceil(chars/3.0)`.
Tests: exact request JSON incl. provider prefs + no `user`; auth header; SSE with comments/[DONE]/text/split tool calls/usage; every status; mid-stream error chunk; malformed JSON → INVALID_RESPONSE whose message contains no marker from the body.

### S4 — persistence, spend guard, kill switches
Exposed objects in `AiTables.kt` (shared with admin): ModelPrices, ModelRoutes, AiCalls, KillSwitches, SpendSettings, SpendDays.
Spend guard, own READ COMMITTED transaction, day = injected Clock UTC LocalDate:
```sql
INSERT INTO ai.spend_days (day) VALUES (:day) ON CONFLICT (day) DO NOTHING;
WITH lim AS (SELECT CASE WHEN :essential THEN hard_limit_micros ELSE soft_limit_micros END AS micros FROM ai.spend_settings)
UPDATE ai.spend_days d SET reserved_micros = d.reserved_micros + :est, updated_at = now()
FROM lim
WHERE d.day = :day AND (lim.micros IS NULL OR d.spent_micros + d.reserved_micros + :est <= lim.micros)
RETURNING d.spent_micros, d.reserved_micros, lim.micros;   -- no row = blocked
-- settle (always, NonCancellable, on the RESERVED day):
UPDATE ai.spend_days SET spent_micros = spent_micros + :actual,
    reserved_micros = GREATEST(reserved_micros - :est, 0), updated_at = now() WHERE day = :reservedDay;
```
Non-essential tasks are checked against the soft limit; essential tasks (chat) only against the hard limit.
```kotlin
class SpendGuard(db: Database, clock: Clock) {
    suspend fun reserve(estMicros: Long, essential: Boolean): SpendReservation?
    suspend fun settle(r: SpendReservation, actualMicros: Long)
}
data class SpendReservation(val day: LocalDate, val estMicros: Long)
class KillSwitches(db: Database) { suspend fun snapshot(): KillSwitchState }  // no cache
data class KillSwitchState(val off: Set<String>) {
    fun blocksTask(t: AiTask) = "all" in off || "task:${t.wire}" in off || (t.userFacing && "companion" in off)
    fun blocksModel(m: String) = "model:$m" in off
    // configSwitches(): companion = blocksTask(CHAT), photo = blocksTask(PHOTO)
}
```
First block of a tier per instance per day → WARN `ai_spend_guard_engaged tier=soft|hard day=…`.
Tests: `SpendGuardIT` 20 parallel reserves of 1,000 vs limit 5,000 → exactly 5, no exceptions; settle moves reserved→spent; tiers; hard=null never blocks; previous-day settle; lowering limit blocks at once. `KillSwitchesTest` all rules.
Mutation checks: remove the `<= limit` condition → concurrency test red; remove READ COMMITTED → concurrency test red (serialization errors).

### S5 — gateway + AccessPolicy seam
```kotlin
interface AiGateway {
    /** Callers putting HEALTH data in a prompt must check HealthAiConsent.isCurrent first (M10/M11).
     *  On-device calls (PRD addendum §3) never come here. */
    fun stream(ctx: AiCallContext, request: AiRequest): Flow<AiStreamEvent>
    suspend fun complete(ctx: AiCallContext, request: AiRequest): AiResult
}
interface AccessPolicy { suspend fun reserve(request: AccessRequest): AccessDecision }
data class AccessRequest(val userId: String, val task: AiTask, val estimatedCostMicros: Long, val messageId: UUID?)
sealed interface AccessDecision {
    data class Granted(val ticket: AccessTicket, val maxCostMicros: Long? = null) : AccessDecision
    data class Denied(val reason: DenyReason, val resetsAt: Instant? = null) : AccessDecision
}
enum class DenyReason(val apiCode: String) { SUBSCRIPTION_REQUIRED("subscription_required"), CREDITS_EXHAUSTED("credits_exhausted") }
interface AccessTicket {
    fun creditsFor(costMicros: Long): Int
    suspend fun settle(costMicros: Long, aiCallId: UUID)   // AFTER the ai_calls insert (M08 ledger FK)
    suspend fun release()
}
object DenyAllAccessPolicy : AccessPolicy   // staging/prod until M08 → 402 subscription_required
sealed class AiGatewayException(val code: String) : Exception(code)
class AiBlocked(val why: String /* kill_switch|spend_guard|task_disabled|over_max */) : AiGatewayException("companion_paused")
class AiAccessDenied(val reason: DenyReason, val resetsAt: Instant?) : AiGatewayException(reason.apiCode)
class AiModelUnavailable : AiGatewayException("model_unavailable")
fun AiGatewayException.toApiException(): ApiException  // 503 + Retry-After: 60 | 402 (+resetsAt) | 503
```
`DefaultAiGateway(repo, killSwitches, spendGuard, access, provider, clock, config)`:
1. kill-switch snapshot; task blocked → `blocked` row + throw.
2. route; missing/disabled → blocked `task_disabled`.
3. estimate cost, cap max_tokens; not even 1 output token fits → blocked `over_max`.
4. billed to user → `access.reserve`; Denied → throw.
5. per attempt (primary, fallback): model switched off → blocked row, skip; `spendGuard.reserve` null → blocked `spend_guard`; provider call with NO DB transaction open, `withTimeout(firstTokenMs)` to first event, `attemptMs` whole; NonCancellable finally: settle spend, insert ai_calls with `credits_charged = ticket.creditsFor(cost)`; fallback only if error allows AND no TextDelta emitted yet (`complete()` may always fall back).
6. success → `ticket.settle(cost, callId)`; all failed/blocked/cancelled → `ticket.release()`.
7. whole call `withTimeout(totalMs = 100 s)`.
8. one INFO per attempt `ai_call task= model= attempt= status= in= out= cost_micros= latency_ms= request_id=` — no text.
Tests `AiGatewayIT` (Postgres + MockEngine OpenRouterProvider): happy path (1 ok row, cost = provider + fee, spend settled); fallback (primary 500 → 2 rows error/provider_5xx + ok; first-token timeout → fallback; both fail → AiModelUnavailable, 2 rows, ticket released; no fallback → 1 row; 401 → no second request); kill switches (`all`, `companion` blocks chat not memory_upkeep, `task:chat`, `model:primary` → fallback, both models off → blocked; MockEngine 0 requests where expected + blocked row); spend guard (blocks before HTTP; allows primary, blocks fallback); cancel mid-stream → cancelled row, estimated cost, settled, released; no-text (marker in prompt, reply, 403 body absent from captured logs and `SELECT to_jsonb(c) FROM ai.ai_calls c`); over_max; recording AccessPolicy sees reserve→settle(callId) or release.
Mutation check: remove `blocksTask` check → kill-switch tests red.

### S6 — API wiring, dev-only source set, config
`server/api/build.gradle.kts`:
```kotlin
val dev by sourceSets.creating {          // server/api/src/dev — like androidApp/src/dev: never in the image
    compileClasspath += sourceSets.main.get().output + sourceSets.main.get().compileClasspath
    runtimeClasspath += output + compileClasspath
}
tasks.named<JavaExec>("run") { classpath += dev.output }
sourceSets.test { runtimeClasspath += dev.output }
tasks.test {
    environment("OPENROUTER_API_KEY", ""); environment("AI_PROVIDER", "fake")
    jvmArgumentProviders += CommandLineArgumentProvider { listOf("-Dyb.imageClasspath=" + imageClasspath.asPath) }
}
```
- `server/api/src/dev/kotlin/app/yeahbuddy/server/dev/DevAi.kt` implements `DevAiExtension` (interface in modules/ai: `fun accessPolicy(): AccessPolicy`, `fun Route.devRoutes(gateway: AiGateway)`): `DevAllowAllAccessPolicy` → `Granted(NoChargeTicket)`, creditsFor 0; `POST /v1/dev/ai/ping` authenticated, body `{"task":"chat"|"memory_upkeep"}` (memory_upkeep billed to system), fixed prompt `[System("Reply with one short friendly sentence."), User("Say hello to someone at the gym.")]`, 200 `{"text","model","attempt","inputTokens","outputTokens","costMicros","callId"}`, errors via `toApiException()`. Registered in `src/dev/resources/META-INF/services/app.yeahbuddy.server.ai.DevAiExtension`.
- `AiWiring.create(config, db, env, extensions = ServiceLoader…)`: local/dev + extension → dev policy + routes; staging/prod/unknown + extension → `error(...)` (server stops); no extension → DenyAllAccessPolicy; `AI_PROVIDER=fake` (or auto + blank key) in local/dev → fake; blank key in staging/prod → startup fails; key set → OpenRouterProvider (CIO, HttpTimeout connect 10 s). Startup log `ai: provider=openrouter|fake, key=set|not set`.
- `application.conf`:
```hocon
ai {
  provider = "auto"                       # auto | openrouter | fake  (fake: local/dev only)
  provider = ${?AI_PROVIDER}
  openrouter {
    apiKey = ""                           # NEVER here — set OPENROUTER_API_KEY in infra/local/.env
    apiKey = ${?OPENROUTER_API_KEY}
    baseUrl = "https://openrouter.ai/api/v1"
    baseUrl = ${?OPENROUTER_BASE_URL}
    appTitle = "YeahBuddy"
    referer = "https://yeahbuddy.invalid"
  }
  feeBasisPoints = 550
  feeBasisPoints = ${?AI_FEE_BPS}
  timeouts { firstTokenMs = 15000, attemptMs = 45000, totalMs = 100000 }
}
```
- `Application.kt`: `ai: Lazy<AiApi>?` into `configureApi`; dev routes inside `authenticatedUser {}` only when present.
- `ConfigRoutes`: takes `killSwitches: suspend () -> KillSwitches`; on failure return default (false).
- `.env.example`: `OPENROUTER_API_KEY=` "real key, $5 limit, never commit; empty = local fake model". `dev-up.sh`: start admin with `env -u OPENROUTER_API_KEY`. `scripts/ai-ping.sh`: anonymous emulator user (`accounts:signUp?key=demo-api-key` on :9099), call ping, print JSON.
Tests: `DevCodeAbsentFromImageTest` (URLClassLoader from exactly `yb.imageClasspath`, parent = platform loader; ServiceLoader empty; `Class.forName("…DevAllowAllAccessPolicy", false, it)` throws; control: test classpath finds it); `AiWiringTest` (table above); `DevAiPingIT` (200 + ai_calls row with fake; 404 when env=prod); `ConfigKillSwitchesTest`.
Mutation checks: add `src/dev/kotlin` to main → red; delete env guard → red.

### S7 — admin pages (design `s-ai`, `s-usage`)
New `Area` entries (group "AI", between Content and Team): `AI_MODELS("Models & switches", "/ai/models", "M", "AI")`, `AI_USAGE("AI usage", "/ai/usage", "U", "AI")`. Reads any admin; writes `requireAdmin(ctx, SUPER_ADMIN)` + `adminAction{}`.
| Route | Role | Behaviour | Audit |
|---|---|---|---|
| GET /ai/models | admin | Routes table (Task · Primary · Fallback · Max $/call · State, lock "Super admin to change"); Prices (Model mono · Input $/M · Output $/M · Source · Updated · Used by); Kill switches (all, Whole companion, Chat reply, Gym photo, Memory upkeep, Proactive, Report summary + `model:` row per used model, today's calls per task); Spend panel "$X.XX of $soft today · chat stops at $hard", reserved; footer "Fallback retries once on error or timeout; both attempts are logged." | — |
| POST /ai/routes/{task} | super | primary_model (select), fallback_model (select/None), max_output_tokens 1–32000, max_cost_usd 0.000001–1.00 → micros, enabled, updated_at stale → 409, reason opt.; upsert; 422 invalid | ai.route.update |
| POST /ai/prices | super | model (regex), input/output usd per Mtok ≥0 → micros, source manual; upsert | ai.price.upsert |
| POST /ai/prices/{model}/delete | super | only if unused (409) | ai.price.delete |
| POST /ai/prices/refresh | super | GET `ai.openrouterModelsUrl` (public, no key; 2 MB cap, 10 s); updates ONLY models already in table (source openrouter_sync); `pricing.prompt/completion` USD/token strings → BigDecimal × 1e12 → micros/Mtok | ai.price.refresh (count) |
| POST /ai/switches/{key} | super | `off=true|false` target state, reason required when turning off (1–300); confirm dialog "Users see 'The companion is taking a short break'"; upsert for model: keys | ai.kill_switch.set |
| POST /ai/spend | super | soft_limit_usd, hard_limit_usd (empty = none; ≥ soft), reason | ai.spend_limit.update |
| GET /ai/usage | admin | Note "Prompt and reply text are never stored here."; today UTC stats: calls by task, cost incl. fee, chat p50/p95 latency (percentile_cont), fallback rate; filters task/model/result/from/to; table Time UTC · User masked `u_xxxx…yyyy` / "system" · Task · Model · In · Out · Cost · Latency ms · Result (ok / fallback / `error · <code>` / `refused · over max` / `blocked · kill switch` / `blocked · spend guard`); keyset "Load older" 50 rows; credits column hidden until M08 | — |
Admin config `ai.openrouterModelsUrl = "https://openrouter.ai/api/v1/models"`; injectable HttpClient for MockEngine.
Tests `AdminAiIT`: non-super 403 on every POST, 200 on GETs; route edit audit row; stale 409; switch w/o reason 422; double off stays off; refresh only known models, bad/huge data skipped; usage masks ids + empty state; `<` in model id rejected. Playwright `admin-ai.spec.ts` (follow `admin-edit-publish.spec.ts`; `npm ci` in `e2e/web` first): add price, set chat route, turn companion off with reason, see state, usage page loads.

### S8 — demo, docs, gate
Demo with real key (when the owner adds it): `git check-ignore infra/local/.env`; `./scripts/dev-up.sh`; admin: add D4 models + refresh prices, manual price `yeahbuddy/does-not-exist`, chat primary = fake model, fallback = real; `./scripts/ai-ping.sh` → 200 attempt 2; SQL check rows (error then ok), `\d ai.ai_calls` no text columns, grep prompt in API log = 0; companion off → 503 companion_paused + blocked row; hard limit $0.000001 → 503 blocked/spend_guard; restore D2. Evidence `~/Desktop/QA-findings/M09/`. Without the key: same demo with the fake provider + MockEngine-backed ITs; real call left as the one open Done-when item.
Docs: `docs/learn/ai-gateway.md`, journal, `build-handbook.py`, status ticks + Log via `status.py`, HANDOVER (idempotency resolved; next migration **V012**; D3 follow-up; M19 cloud items: key per env in Secret Manager, OpenRouter privacy settings, prod limits, log-based spend alert; M08 note: AccessPolicy seam + ledger after ai_calls).

## Provider choice: OpenRouter vs direct providers (the owner asked, 2026-11-25)
- Koog is NOT a provider: it is the agent library (M10) and still needs a model API; it will call through this gateway.
- **Now (M09–M11 + closed test): OpenRouter only.** Same per-token list prices + ~5.5% credit fee; one key, one bill, `zdr:true` per request, models switched in admin, cost returned per call.
- **Ready to switch at no extra M09 cost:** the gateway only knows the `AiProvider` interface. A direct provider = one new class (e.g. `GoogleProvider`, `AnthropicProvider`) + a small `RoutingProvider` choosing by model-id prefix (`google/…`); our own fallback works across companies.
- **Switch when:** AI spend grows past a threshold kept private, or EU data residency is needed (consent copy promises "EU servers": Vertex AI EU region is the likely first direct provider). Decision item in M19 › Cloud setup.

## Verification
- Per step: module tests only.
- Full gate once: `./scripts/lint.sh`; `./gradlew :server:api:test :server:admin:test :server:worker:test :server:modules:ai:test :server:core:test` (Docker on); CI command (Firebase emulator up, APP_ENV=local): `./gradlew :shared:jvmTest :shared:testAndroidHostTest :server:api:test :server:admin:test :server:worker:test koverXmlReport koverVerify :tools:catalog-import:test`. Kover 80% includes `:server:modules:ai`.
- Mobile E2E: none (no phone-visible change). API smoke `/healthz`, `/readyz`, `/v1/config`. Web: one Playwright admin spec + design-shot of `s-ai`/`s-usage`.
- R5: run `jibDockerBuild` once; image with APP_ENV=prod and no key fails to start for the right reason.

## Risks
R1 lease vs slow routes (100 s cap < 120 s lease, in both KDocs) · R2 Exposed default isolation → READ COMMITTED explicitly for check-and-update · R3 pool of 5 → never hold a transaction during HTTP · R4 OpenRouter API drift (fixtures carry source URL) · R5 ServiceLoader/source set vs Gradle config cache/Jib → class-loader test · R6 admin and API separate processes → no caches.

## Out of scope
Credits/ledger/paywall/`GET /v1/access` (M08) · Koog, chat routes, SSE to phone, OnDeviceModel/AiRouter, per-user AI rate limit (M10) · allowlist policy (D3) · ai_calls retention/partitions + log-based spend alert (M19) · anonymization job (M17) · usage CSV/live polling (M08/M18) · images (M13) · `ops.app_config` (M08).

## Edge cases (★ beginner would miss)
1★ SSE `: OPENROUTER PROCESSING` keep-alives · 2★ 200 stream fails mid-way → fallback only before first token · 3★ usage only in last event; cancelled → estimated · 4★ `usage.cost` float → BigDecimal, round up · 5★ provider error bodies echo the prompt → never log; error_code CHECK · 6★ no DB tx during the 45 s call (pool 5) · 7★ REPEATABLE READ serialization errors → READ COMMITTED · 8 client disconnect → NonCancellable settle + cancelled row + release · 9 midnight → settle on reserved day · 10 crash between reserve and settle leaks (safe direction, documented) · 11 20 concurrent near limit → exact · 12 guard allows primary, blocks fallback · 13 no fallback · 14 401/402 no fallback, ERROR log without key · 15 model switch off → fallback; both → companion_paused · 16 route missing/disabled → task_disabled · 17 over_max · 18 non-ZDR models → no_endpoint → fallback · 19★ kill-switch target state not toggle · 20 route stale edit 409 · 21 100 s total < 120 s lease · 22★ Exposed insert RETURNING needs SELECT grant · 23★ never TRUNCATE ai_calls in tests · 24★ real key in shell inherited by test JVMs → blank it · 25 empty usage page · 26 hostile price refresh data · 27 empty reply / length → ok + finish_reason · 28 guests allowed by dev policy.

## How it works (lesson)
Gateway = toll booth every AI call must pass: kill switch → route → AccessPolicy → spend guard (reserve $ in ONE SQL row) → OpenRouter primary → (fails before first word?) fallback → settle $ + `ai_calls` row (numbers only). Android analogies: gateway = Repository every ViewModel must use instead of Retrofit directly; kill switches = Remote Config flags checked on the server; provider interface = Retrofit service, faked with Ktor `MockEngine` (≈ MockWebServer); `src/dev/` = product-flavor source set, proven absent by loading the "release" classpath. Idempotency fix = fencing token (random ticket per claim; only the holder may finish/free the row). Takeaways: never read-decide-write for money; make the DB reject free text; prove "dev only" with the build.
