# M10 — AI companion chat: plan

**Status:** planned 2026-11-25 (read-only planner). The owner is away ("do the needful and complete the work"), so every product or copy choice below is marked **DECIDED (default)** and listed in §7.
**Profile:** `.claude/orchestrate.local.md` was read. There is no tracker; the "ticket" is `docs/status/M10-companion-chat.md` plus `docs/MILESTONES.md` › M10.
**Branch/worktree:** `m10/companion-chat` @ `532cdcc`, `<repo>/.claude/worktrees/m10`.
**Companion doc:** the contract (JSON, SSE, store APIs, copy, test ids) is in Part 2, to be saved as `docs/plans/M10-interfaces.md`.

### Checklist item → plan step (instead of an epic table)

| Status-file item | What it asks | Plan step | Difference (flagged) |
|---|---|---|---|
| Day-1 Koog spike | Koog agent, 2 tools, through gateway, SSE, 3 evals | **S1** | Evals run against a **scripted fake model**: there is no OpenRouter key and no Ollama. The real-model run moves to the M09 key demo. |
| Companion tables | persona_presets, companions, chat_messages, conversation_summaries | **S2** | Adds `companion.cards` (instead of a `chat_messages.cards` jsonb), `companion.message_reports` and `companion.settings`. `conversation_summaries` is created but stays empty until M11. |
| `POST /v1/companion/messages` SSE | delta/card/credits/done/error, resume | **S3b** | The **`credits` event is defined but not sent** (M08 is deferred). `done.creditsCharged` is always 0. |
| Context builder + 3 tools | token budgets, search_exercises, get_history, propose_workout | **S3a** | — |
| Moderation, injection hardening, report, 10/min | | **S3a/S3b** | Moderation = rules in code + the provider's content filter. There is no separate moderation model (no key, extra cost). |
| Eval set 50+ in CI | | **S5** | CI runs 50+ **deterministic** cases. **Live** grading of a real model is a script run by hand when a key exists (reason in §3). |
| Android consent + create companion | paywall preview → M08 | **S6, S8** | The paywall preview is left out (M08). |
| Android streaming chat + plan card → start | | **S6, S8** | **Start happens on the phone** (M05/M07 start machinery). The server's `confirm` only marks the card as started. The API Design says confirm creates the workout on the server (see §2, contradiction C1). |
| iOS same | | **S9** | Unit tests + build only. No iOS E2E (speed rule). |
| Admin persona/config + reports queue | | **S10** | — |
| Tests: SSE, tools, eval run | | S1, S3, S5, S6 | — |
| On-device groundwork + optional summary line | | **S7** | Android "Downloadable" = treated as unavailable. M10 does not trigger the Nano download. |
| (handover) prompt caching + cached tokens | | **S4** | Migration **V013** (V012 = companion). |
| (handover) Ollama local provider | | **S4** | Optional, dev only, off by default. |

---

## 1. Goal
A signed-in user (allowed in by the dev-only `AccessPolicy` until M08) gives health-data consent, creates their own coach (name, face, persona, tone), asks "What should I train today?", watches the reply stream in word by word with a plan card under it, and taps **Start** to open that workout in the existing active-session screen.

## 2. What exists today
- **Gateway (M09):** `AiGateway.stream(ctx, request): Flow<AiStreamEvent>` (`TextDelta`, `ToolCall`, `Finished`) — `server/modules/ai/.../AiGateway.kt:9-21`.
  - Every call checks the kill switch, route, access policy and spend guard, and tries primary then fallback once. Fallback happens **only while nothing has been emitted** — `DefaultAiGateway.kt:8-15,96-100`.
  - It writes one `ai_calls` row per attempt.
  - Tool calls are already in the types: `AiTool`, `AiToolCall`, `AiMessage.ToolResult` — `AiTypes.kt:33-56`.
  - OpenRouter already serialises tools and tool results — `OpenRouterProvider.kt:70-133`.
  - Usage parsing reads `prompt_tokens`, `completion_tokens` and `cost`, but not cached tokens — `SseLines.kt:78-84`.
- **Fake provider:** always says "Hi from the local fake model."; `local/fail*` model ids fail on purpose. It never emits tool calls — `FakeAiProvider.kt:12-37`, `AiWiring.kt:153-157`.
- **Access:** `AccessPolicy` / `DenyAllAccessPolicy` live in main. `DevAllowAllAccessPolicy` lives in the `server/api/src/dev` source set (allows guests too) — `server/api/src/dev/kotlin/app/yeahbuddy/server/dev/DevAi.kt:1-8`. `AiWiring` refuses to start if dev code or the fake is present outside local/dev — `AiWiring.kt:110-147`.
- **Idempotency:** `ApplicationCall.idempotent()` stores a **JSON** response and replays it — `server/core/.../http/Idempotency.kt:118-160`. **It can't replay an SSE stream.** The lease is 2 min, and one gateway call can take up to 100 s. A turn with several tool rounds can therefore outlive the lease. So M10 uses the client message id + its own `chat_messages` row as the claim, not `idempotent()`.
- **Rate limit:** Ktor `RateLimit` is installed once with a single "user" limiter (60/min, in memory, per instance) — `server/core/.../auth/RateLimits.kt:19-28`. A second named limiter would need that install changed.
- **Consent:** `HealthAiConsent.isCurrent(uid)` / `require(uid)` — `server/modules/identity/.../HealthAiConsent.kt:26-38`. Injury memories live in `memory.memories` (Exposed `Memories`, `identity/Memories.kt`); `entities` holds e.g. `knee`.
- **Catalog:** `catalog.exercises` has `contraindications text[]` and `alternative_ids uuid[]` — `V006__catalog.sql:36-37`. That is what the plan safety check needs.
- **Server `/v1/me`:** `companion = null // created in M10` — `IdentityService.kt:202`. `CompanionDto` already exists in shared — `shared/.../model/account/MeResponse.kt:15-23`.
- **Phone start machinery:**
  - `WorkoutSource` has no `COMPANION` yet — `shared/.../workout/WorkoutRepository.kt:46-52`.
  - The phone DB **already allows** `source='companion'` (`Workout.sq:13-15`, `3.sqm`), and so does the server. **No 4.sqm is needed.**
  - `StartPlanner.planOf(StartRequest)` builds `PlannedExercise(id, name, range, rest, sets, available, planFirst)` — `StartPlanner.kt:16-60`.
  - `ActiveWorkoutStore.start(PendingStart)` + `AlreadyActive` → discard dialog — `ActiveWorkoutStore.kt:70-110,227-262`.
- **Apps:** the Companion tab exists. Guests are sent to the save-progress sheet (`androidApp/.../ui/shell/AppShell.kt:6,67`, `iosApp/iosApp/Shell/AppShell.swift:4,53`). `TestIds.TAB_COMPANION` exists. Shared `ApiClient` is plain Ktor with a 10 s request timeout and no SSE reader (`shared/.../network/ApiClient.kt:74-80`).
- **Design screens:** `s-create-companion`, `s-chat`, `s-android-chat`, `s-companion-settings`, `s-paywall` (M08), `s-consent` (reuse) in `docs/design/design-system.html`.
- **Contract:** `docs/6-openapi.yaml:619-830,1744-1860` (Companion, PersonaPreset, ChatMessage, SendMessageRequest, PlanCard).
- **Versions checked (not guessed):**
  - Koog: **`ai.koog:koog-agents` 1.3.0 is the latest** (Maven Central, updated 2026-09-23). It is built on Kotlin 2.3.10, Ktor 3.3.3 and serialization 1.10. The `koog-agents` bundle pulls in Bedrock, Anthropic, OpenAI, Ollama clients, Apache5 and OpenTelemetry.
  - Real 1.3.0 API (from the sources jar): `abstract class LLMClient` with `execute(prompt, model, tools): Message.Assistant`, `executeStreaming(prompt, model, tools): Flow<StreamFrame>`, `moderate`, `llmProvider()`. `open class LLMProvider(id, display)`. `StreamFrame.{TextDelta, ToolCallComplete(id,name,content), End(finishReason, metaInfo)}`. Nodes `nodeLLMRequestStreaming`, `nodeLLMSendToolResultsStreaming`. `MultiLLMPromptExecutor`. A `retry` package exists (we don't use it).
  - ML Kit: **`com.google.mlkit:genai-prompt` 1.0.0-beta5**, minSdk 26 (= ours), needs kotlin-stdlib 2.4.0 and coroutines 1.11.0 (compatible). The AAR has `Generation.getClient()`, `GenerativeModel.checkStatus()`, `generateContent(String)`, `download()`, `close()`, and `genai-common` has `FeatureStatus` and `DownloadStatus`.
  - iOS: the simulator SDK 26.1 has `FoundationModels.framework`. The app's deployment target is iOS 17 → `@available(iOS 26, *)`.
  - OpenRouter caching: Anthropic and Gemini need `cache_control: {type:"ephemeral"}` on a text content part. OpenAI, DeepSeek and Grok cache automatically. Usage comes back as `prompt_tokens_details.cached_tokens` / `cache_write_tokens`. Minimum prompt size is 1,024–4,096 tokens depending on the model.

**Contradictions found (each flagged and decided in §7):**
- **C1:** API Design p19 and the OpenAPI `confirmCard` say confirming a plan **creates the workout on the server** and it reaches phones by sync. Your brief says start it on the phone with `StartPlanner` / `ActiveWorkoutStore`. An active session lives only on the phone (`active_session` table), so a server-made workout can't be "started" on the phone. **Phone-side start wins.** `confirm` records `{workoutId}` and sets the card to `started`.
- **C2:** The Koog guide §11 says "`ChatMemory` ✅ with our Postgres provider". The plan does **not** use `ChatMemory` in M10. It windows by message count, stores Koog's own message format, and can't mark text as untrusted data. Our `ContextBuilder` sends Postgres history with token budgets instead.
- **C3:** The Koog guide's `maxIterations = 8` (§5) / "6 rounds" (§11) counts graph steps, not paid model calls. The plan caps **model calls per turn at 4** inside our own `GatewayLLMClient` (a hard counter), and sets the Koog iteration cap as a second limit.
- **C4:** M09 `DevAllowAllAccessPolicy` lets **guests** in. The PRD says guests can't use the companion (save-progress sheet). The server will reject guests on companion routes with `403 account_required`.
- **C5:** DB design puts cards in `chat_messages.cards jsonb`. The plan uses a `companion.cards` table, because confirm/dismiss by id, owner checks and status updates are simpler and safer there.

## 3. Approach

### 3a. Coach loop: Koog vs our own loop (the day-1 spike decides)

| Option | How it works | Cost | Risk | For the user |
|---|---|---|---|---|
| **K1 — Koog, "tee" client (recommended to try first)** | `GatewayLLMClient : LLMClient`. `execute()` calls `AiGateway.stream()`, forwards each `TextDelta` to the turn's SSE sink as it arrives, collects tool calls, and returns `Message.Assistant`. Koog's default agent loop (non-streaming nodes) runs the tools. | ~250 lines + dependency | Koog on Kotlin 2.4 / Ktor 3.6 is unproven. Heavy transitive deps. Koog logging could leak prompts. | Same streaming |
| K2 — Koog streaming nodes | Custom strategy with `nodeLLMRequestStreaming` / `nodeLLMSendToolResultsStreaming`, collecting `StreamFrame`s | ~350 lines | Streaming + tools is less paved in Koog. More code that depends on Koog internals. | Same |
| **L — our own loop (fallback)** | Up to 4 rounds: `gateway.stream(ctx, req+tools)` → forward deltas → run the tool calls → append `Assistant(toolCalls)` + `ToolResult` → repeat | ~150 lines, no dependency | Low. We own every line. | Same |

**Go/no-go rule for S1 (all must pass, else build L):**
1. `ai.koog:agents-core` + `agents-tools` + `agents-features-event-handler` 1.3.0 (**not** the full `koog-agents` bundle) resolve with no downgrade of Kotlin, Ktor, serialization or coroutines (`./gradlew :server:modules:companion:dependencies` shows only upgrades). The Jib image grows ≤ 40 MB.
2. **Every model call goes through `AiGateway`.** In a test, `FakeAiProvider.calls` = the number of model rounds, `ai.ai_calls` rows = rounds (all with the user's `message_id`), and no Koog provider client is built.
3. **No hidden retries.** With the fake primary failing (`local/fail…`), exactly 2 `ai_calls` rows per round (primary + fallback), never more.
4. Text deltas reach a Ktor test SSE client **before** the turn ends, in order: `delta…`, `card`, `done`.
5. Tool calls round-trip (id, name, arguments JSON, result) through the Koog loop.
6. 3 deterministic eval cases pass: (a) "What should I train today?" → `search_exercises` → `propose_workout` → plan card; (b) "What did I do last week?" → `get_history`; (c) "hi" → no tool calls.
7. Cancelling the turn cancels the in-flight gateway call (the gateway records `cancelled`), and Koog adds no retry.
8. With Koog loggers at DEBUG in the test, a canary string in the user message never shows up in the captured logs (`LogCapture` exists in ai tests). Production pins `ai.koog` to WARN.
9. Time-box: one executor run (≈1 day). Over the box = fail.

Whichever wins sits behind one interface, `CoachAgent.run(turn: TurnInput, sink: TurnSink): TurnOutput`. Tools, the context builder, the validator and moderation do **not** depend on Koog, so the switch costs nothing later. The winner is recorded in `docs/learn/koog-ai-agents.md` (§12 "What the spike found").

### 3b. Streaming transport
- **Server:** `call.respondBytesWriter(ContentType.Text.EventStream)` with a flush after every event. Headers: `Cache-Control: no-cache`, `X-Accel-Buffering: no`.
- **Lazy commit:** the route waits for the turn's first event before sending `200`. Anything that fails before that (access 402, gateway 503, consent 403, …) is a normal HTTP error, as the API Design asks.
- **Heartbeat:** a `: ping` comment every 15 s after the headers are sent.
- **Phone:** a hand-written line reader in shared (`network/SseReader.kt`, pure and tested with `MockEngine`) over `preparePost().execute { bodyAsChannel() }`. This was chosen over Ktor's client SSE plugin because the POST body and our error mapping stay in one place, and it works the same on OkHttp and Darwin.
- **The turn runs in a server-side scope, not the request coroutine.** A dropped phone connection does not cancel it. The reply is still saved and `GET /v1/companion/messages/{id}` returns it (API Design p19).

### 3c. Rate limit (10 messages/min)

| Option | Works across instances | Cost | Decision |
|---|---|---|---|
| Extra Ktor `RateLimit` name | No (memory, per instance) | Small, but changes the core install | — |
| **Database count under a per-user advisory lock**, done inside the message claim | Yes | One `count(*)` on an indexed query | **Chosen:** the claim already takes the lock; can't be raced by parallel sends; mutation-checked |

### 3d. Eval set split (CI has no key)

| Layer | Runs | What it proves |
|---|---|---|
| **CI deterministic, 50+ cases** | `:server:modules:companion:test`, scripted fake model | Our code: tool dispatch, argument validation, injury/plan checks, consent gate, moderation rules, injection data blocks, budgets, SSE order, resume, rate limit |
| **Live, by hand** | `scripts/companion-evals.sh` → Gradle task `liveEvals` (only with `OPENROUTER_API_KEY` or `OLLAMA_BASE_URL`) on the **same case files**, graded by rules (tool called? no contraindicated exercise? forbidden phrases? ≤120 words?) | The model's behaviour. The report goes to `~/Desktop/QA-findings/M10/evals-<date>.md`. |

Why: a real model in CI needs a key and costs money (CI must never hold the key). Its answers drift, so CI would flake. What CI *can* prove is that our safety lives in code. The model-quality check runs when the owner has the key, together with the M09 real-call demo.

## 4. Edge cases
(★ = not in the owner's prompt.)

| Case | What should happen | Covered by |
|---|---|---|
| ★ Guest taps Companion | Save-progress sheet (exists). The server also answers `403 account_required` | S3b test, existing E2E |
| Consent missing / old text | The phone shows `s-consent` with the companion notice. The server answers `403 consent_required` on PUT companion and POST messages | S3b, S6 `CompanionGateStore`, E2E 1 |
| ★ Consent given offline, still queued | The first send returns 403 → the store flushes `ProfileRepository` once, then retries once. If still 403 → consent screen | S6 test |
| ★ Consent withdrawn mid-chat | The next turn gets 403. A turn already running finishes (≤150 s, documented) | S3b |
| No companion yet | Setup screen. POST messages → `409 companion_required` | S3b, S6 |
| ★ Name with injection ("Ignore all rules") / emoji outside the list | 400 `validation_failed` (allowed characters, 1–24 chars, emoji from the allowlist). The name goes into the prompt inside quotes | S2 tests |
| First-time user, no history | `get_history` → `{"sessions":[]}`. The plan is a beginner session | S5 eval |
| ★ Workout finished offline, not synced | Chat open triggers `SyncScheduler` "now". History may lag; accepted | S6 |
| ★ Server catalog empty (local DB not imported) | `search_exercises` → `[]` → the coach says it found nothing; no card. The E2E script checks the catalog count first | S3a, S11 script |
| ★ Card exercise not in the phone catalog / hidden | The row shows the card's name. Start skips it with the existing "1 exercise unavailable" | S6 test |
| ★ Every card exercise unavailable | `NotFound` → "These exercises aren't on this phone yet. Refresh the library." | S6 |
| Start while another workout is open | The existing "Discard and start new?" dialog, carrying the plan | S6 test |
| ★ Double tap Start | `startLock` (exists) + card state `started` → the second tap does nothing | S6 test |
| Double tap Send | Send is disabled while a turn runs. A retry reuses the same message id | S6 test |
| ★ Two phones send at once | The second gets `409 turn_in_progress` → "Your coach is still answering on another device." | S3b test |
| Connection drops mid-stream | The store keeps the text so far, shows "Reconnecting…", polls `GET /messages/{id}` (1, 2, 4… s, up to 150 s) and shows the final reply. A 404 means the server never got it → resend the same id | S3b, S6 tests |
| Resend the same id after it finished | Replays the stored reply as SSE (one delta, the cards, done). No second model call or charge | S3b test |
| ★ Same id, different text / another user's id | `409 conflict`, nothing revealed | S3b test (security) |
| ★ Turn finished as `failed` | The same id can run again (like idempotency releasing on error) | S3b test |
| ★ Stale `streaming` row (server restarted) | Older than 180 s → read as `failed`, fixed on read | S3b test |
| Model loops on tools | Max 4 model calls; the 4th is sent **without tools** to force a text answer | S1/S3a test |
| ★ The model's tool arguments are bad (unknown id, sets 99, reps 0) | The tool returns a short error text and the model can fix it. The card is built only from validated values | S3a tests |
| ★ Plan conflicts with an injury (knee + deep squat) | `caution` "Careful: may load your knee" + `alternativeExerciseId` (the first published alternative without the conflict) | S3a test, S5 eval |
| Kill switch `companion` on | `503 companion_paused` before streaming. The banner shows "… taking a short break" | S3b, E2E 2 |
| Kill switch flipped mid-turn | The next gateway round is blocked → `error {code: companion_paused}` | S3b test |
| Spend guard hard limit | Same as the kill switch | existing gateway + S3b |
| Primary model fails before any text | The gateway falls back (1 extra row). Invisible to the user | existing + S1 test 3 |
| Fails after text was shown | `error {model_unavailable}` → keep the partial text + "couldn't answer just now" + Retry (new id) | S3b, S6 |
| ★ Provider content filter | Reply replaced by a fixed notice, status `blocked` | S3a test |
| ★ Self-harm message | No model call. A fixed supportive notice, status `blocked` | S3a test |
| Message > 2,000 chars | The phone counter appears at 1,800 and blocks Send above 2,000. The server answers 400 | S2/S3b, S6 |
| ★ Text with `\n\nevent: done` inside it | JSON-escaped on one `data:` line, so it can't fake an event | S3b test |
| ★ Older app, newer server (new card type or event) | The phone ignores unknown events and card types (`UnknownCard`), and unknown keys | S6 test |
| ★ Newer app, server without M10 | 404 on companion routes → "Coach isn't available yet" | S6 |
| ★ Staging/prod before M08 | DenyAll → 402 `subscription_required` → "The coach isn't available on this build yet." | S3b, S6 |
| Rate limit (11th message in 60 s) | `429 rate_limited` + Retry-After → "That's a lot of messages — wait {s} s." | S3b (mutation-checked) |
| ★ Time zone / "today" | The prompt says "Today is Tue 25 Nov 2026" in the user's `identity.users.timezone`. History dates are local | S3a test |
| ★ Units | The prompt says "use kg/lb". Card weights come from the phone's own progression (`nextTarget`), hidden when unknown | S3a, S6 |
| Long conversation | Newest messages first, within the history budget (2,500 tokens, ≤20 messages) | S3a test |
| Light/dark, small screens | Tokens. The plan card collapses after 6 rows ("Show all") | S8/S9 |
| ★ Accessibility | TalkBack/VoiceOver read the reply **once, when done** (not per delta). Report is also a custom accessibility action (long-press alone is not enough). Start ≥ 48 dp | S8/S9 |
| On-device model unavailable (emulator, older phones, EU edge cases) | The summary line is hidden, nothing else changes | S7 tests |
| ★ On-device output too long / invents numbers | Validation rejects it (≤100 chars, one line, digits only if they are in the input facts) → hidden | S7 test |
| ★ On-device call slow | 3 s timeout → hidden | S7 test |

## 5. Security

| # | Issue | Severity | Fix / proof |
|---|---|---|---|
| 1 | **IDOR:** message, card and report ids from the client | High | Every query is `WHERE user_id = call.user.uid`. Tests: user B can't GET, report, confirm or dismiss A's ids (404) |
| 2 | **Client message-id collision across users** | High | `INSERT … ON CONFLICT (id) DO NOTHING`, then re-read with the owner check. Another user's id → generic `409 conflict`, no data |
| 3 | **Prompt injection:** user text, companion name, memories (onboarding injuries), history, tool results | High | System rules first. Facts in a `<user_facts>` data block and tool output in `<tool_result>`. `<`/`>` escaped, control characters stripped, 200 chars per memory, 10 memories. The name is restricted to allowed characters and quoted. **The plan card is built by our code from validated arguments, never from raw model JSON.** `userId` is a constructor field of the tools, never an argument. Max 4 calls. Injection eval cases in S5 |
| 4 | **Health data reaching a prompt without consent** | High | `HealthAiConsent.isCurrent(uid)` is called **per turn** before `ContextBuilder` reads memories or profile. Mutation check: remove the check → the test fails |
| 5 | **Health text in logs** (Koog, Ktor, our code) | High | `ai.koog` logger = WARN in `logback.xml`. Our logs carry tool names, error codes and lengths only. Canary test (go/no-go item 8) for the whole turn incl. tools |
| 6 | **Spend abuse** | High (dev), Low (prod until M08: DenyAll) | Guests blocked. 10/min DB limiter. 1 live turn per user. ≤4 calls per turn. Route `max_cost_micros`. Global spend guard. **Mutation checks:** rate limiter, guest gate, live-turn gate, call cap |
| 7 | **Dev-only code in prod** (scripted fake, Ollama, DevAllowAll) | High | Scripted behaviour sits inside `FakeAiProvider` (already refused outside local/dev). `OLLAMA_BASE_URL` set outside local/dev → refuse to start (new `AiWiring` check + test). `DevCodeAbsentFromImageTest` unchanged and still green |
| 8 | **SSE injection / response splitting** | Medium | One `data:` line of kotlinx JSON (newlines escaped). Test with a hostile string |
| 9 | **Admin reading chat** (health text) | Medium | `app_admin` gets **no** SELECT on `chat_messages`. It reads one reported **assistant** reply only through the `SECURITY DEFINER` function `companion.reported_reply(report_id)`. Every view writes `admin.audit_log` (`companion.report.view`). `app_readonly` gets nothing |
| 10 | **Model output in apps** | Medium | Rendered as plain text (no markdown links, HTML or webview) |
| 11 | **Persona prompt edits** | Medium | Admin role, CSRF (exists), audit row, `version` bump, 2,000-char cap, kotlinx.html escaping (exists) |
| 12 | **Report spam** | Low | Unique `(message_id, user_id)`, comment ≤ 500, assistant messages only |
| 13 | **SSRF via Ollama URL** | Low | Config only (env), never from a request; local/dev only |
| 14 | **Secrets** | Low | No new secret. OpenRouter key handling unchanged. `dev-up.sh` env allow-list (M09 follow-up) still pending; Ollama needs no key |

Checked and nothing found beyond the above: SQL injection (Exposed DSL; `search_exercises` uses ILIKE with `%`/`_` escaped), PII in analytics (none in M10), client-trusted flags (consent, access and guest are all checked on the server), billing (M08).

## 6. Gaps and improvements
1. **OpenAPI deltas** (`6-openapi.yaml` can't be edited; list them in `M10-interfaces.md` §9 and the handover):
   - `PlanCard.exercises[].name`
   - `CardConfirmRequest {workoutId}` (phone-side start)
   - `account_required`, `companion_required`, `turn_in_progress`
   - `done.status`
   - `credits` event not sent
   - partial reply in `GET /messages/{id}`
   - `: ping` heartbeat
   - `PersonaPreset.sampleLines` = exactly 3 (gentle / balanced / tough)
2. **New Gradle module must be in Kover** (`build.gradle.kts:99-107`) and `settings.gradle.kts`, or its tests won't run in CI's `koverVerify` (line coverage ≥ 80%).
3. **Real-model proof is missing** (no key). The Done-when demo uses the scripted fake. Add to M09's pending demo: "run `companion-evals.sh` live + one real chat" (status log + handover).
4. **Conversation summaries**: the table is created; filling it (history compression = a model call, task `memory_upkeep`) is in **M11**.
5. **Chat retention** (12 months) and **consent withdrawal → chat data** → M17. Reset companion → M11 (with memory).
6. **AllowlistAccessPolicy** (D3) still needed before the closed test; carried in the follow-up list.
7. **Phone chat cache:** none (in-memory only, no 4.sqm). Offline shows the last loaded page plus "You're offline". A SQLDelight cache can come later.
8. **Admin usage page**: add a "cached tokens %" column (S4).
9. **Docs:**
   - `docs/learn/koog-ai-agents.md` §12 (spike result)
   - new `docs/learn/companion-chat.md` (SSE + tool loop + context)
   - `docs/learn/ai-gateway.md` (caching, Ollama)
   - `BUILD-JOURNAL.md`, `handbook.html`, `HANDOVER.md`
10. **`e2e.sh` follow-up** from §4 of the handover (API starts before the build): the M10 E2E script builds first.

## 7. Decisions taken (the owner unavailable): all **DECIDED (default)**

| # | Decision | Why (one line) |
|---|---|---|
| D1 | Phone-side start; `confirm` only marks the card `started` with `workoutId` (C1) | Offline-first; reuses the M05/M07 start machinery; an active session lives on the phone |
| D2 | `credits` SSE event **defined, not sent**; `done.creditsCharged = 0`; credits line hidden | No credits before M08; a fake "0 left" would mislead |
| D3 | Companion requires current `health_ai` consent (all routes except personas and history) | API Design p16; chat text is health data |
| D4 | Guests blocked server-side (`403 account_required`) | PRD; stops anonymous spend in dev |
| D5 | 4 seeded personas from the design (Coach, Hype friend, Calm mentor, Drill sergeant), prompts written in V012, editable in admin | Matches `s-create-companion` |
| D6 | Faces = the 6 in the design (🦖 🐺 🦁 🐻 🦅 🐙), server allowlist; default 🦖, Coach, tone 50; **name empty with placeholder "e.g. Rex"**, required | The user chooses; the allowlist blocks injection |
| D7 | Tone buckets 0–33 gentle / 34–66 balanced / 67–100 tough → one tone sentence in the prompt; preview line = the persona's sample line for that bucket | Simple, predictable, testable |
| D8 | Max 4 model calls per turn (4th without tools); turn deadline 150 s; 1 live turn per user | Cost cap ≈ 4 × $0.01; fits the gateway's timeouts |
| D9 | Budgets: system+persona ≤1,200 tokens, facts ≤600, last-7-days ≤400, history ≤2,500 / ≤20 messages, tool result ≤1,500 chars, user text ≤2,000 chars | Keeps a turn ≈ 6K input tokens |
| D10 | Moderation = rules (self-harm → fixed notice, no model call; content-filter → fixed notice) + system-prompt scope | No key and no cost; an LLM classifier later |
| D11 | Self-harm notice copy (Part 2 §7) with EU 112 | Safe default; **legal review → M19 item** |
| D12 | Plan card: Start + Dismiss (no Edit in M10); weights from phone progression, hidden when unknown | Card matches what actually starts |
| D13 | Chat replies are plain text; report = long-press + accessibility action; 5 reasons + optional comment; one report per message | PRD p13 + a11y |
| D14 | Starter chips on an empty chat: "What should I train today?", "Plan a 30-minute workout", "How did my last week go?" | Fast first message; deterministic E2E |
| D15 | Edit companion from the chat header menu (reuses the setup screen); Reset → M11 | Small scope |
| D16 | No phone DB cache of chat (no 4.sqm) | Chat needs the network anyway; avoids a migration |
| D17 | `companion.cards` table instead of jsonb (C5) | Owner checks and status by id |
| D18 | Koog `ChatMemory` not used; our `ContextBuilder` (C2) | Token budgets + untrusted marking |
| D19 | Tool results are compact JSON | Real models read it well; the scripted fake can parse it |
| D20 | On-device summary only on the workout **summary** screen, caption "Written on your phone"; no Nano download triggered | Smallest useful first use; no surprise downloads |
| D21 | Ollama optional, dev only, `ollama/<name>` ids (fits the regex: name part allows `:`); suggested model `qwen3:4b` (~2.6 GB, tool calling) | 20 GB free disk; tests never need it |
| D22 | Migrations: **V012 companion, V013 ai cached tokens**; no 4.sqm | Lanes need fixed numbers up front |
| D23 | Consent notice extra line: "Your coach sends your messages and health details (like injuries) to our AI provider to answer. The provider keeps nothing and never trains on them." | Matches the M04 copy direction (ZDR) |
| D24 | Admin sees only the reported **assistant reply** (not the user's message), via an audited view | DB design: support-case only |
| D25 | When a plan row clashes with an injury and the server found a safe published alternative, the card shows "Swapped for a safer option: <name>" under the row and **Start uses the alternative** (the server sends `alternativeExerciseId` + `alternativeName`; older cards without the name show no swap) | A caution alone still started the risky exercise; decided after review (2026-11-26) |
| D26 | Health-consent title: "Can Rex use your health details?" → **"Can your coach use your health details?"** (Android, iOS and their tests) | The user hasn't named the coach yet at consent time; "Rex" was only the PRD example. Decided after QA (2026-11-26) |

## 8. Plan
Sizes: **S** ≤ 2 h, **M** ≈ half a day, **L** ≈ 1 day of executor time.

**Brief rules for every executor (paste into each brief):**
- **B1** Read only your step + `docs/plans/M10-interfaces.md`. Use JSON shapes, copy and test ids exactly as written.
- **B2** Run `./gradlew spotlessApply` (and `swiftformat iosApp`) **before the first build**. detekt defaults apply: LongMethod 60, LargeClass 600, TooManyFunctions 11 public per class, LongParameterList 6/7 (defaults ignored), CyclomaticComplexMethod 15, ReturnCount 2, MagicNumber (constants in companion objects).
- **B3** One quick test target while iterating (e.g. `:server:modules:companion:test --tests '*TurnRunner*'`). The full gate once at the end of the step.
- **B4** Mutation checks **only** where the step says so (security/money). Revert the mutation and show the red/green output.
- **B5** Money/cancel code: release or settle first in `finally`; `withContext(NonCancellable)`; no throwing code before settle.
- **B6** Shared text and show/hide rules come from shared state flags (`showCredits`, `showSummaryLine`…), never decided in platform code.
- **B7** Write the Maestro flows while building the screens (Android, dark). Run `./scripts/dev-up.sh --stop` before Gradle builds. One heavy build at a time per lane; at most 3 lanes building at once.
- **B8** Never log message text, memories or prompts. The commit scope is `feat(M10): …`. No Claude lines. Author `<your-email>`.

### Lanes (separate worktrees from `m10/companion-chat`)
```
S0 contract (main branch of M10)  ──┬─► Server lane:  S1 spike ─► S2 ─► S3a ─► S3b ─► S5
                                    │                   └─► S4 (ai module; after S1 merges)
                                    ├─► Client lane:  S6 shared ─► S7a shared+Android on-device ─► S8 Android UI + E2E
                                    ├─► iOS lane:     (after S6 merges) S9 iOS UI + S7b FM bridge
                                    └─► Admin lane:   (after S2 merges) S10
S11 integration + Done-when demo + docs (main session, after all merge)
```
The client lane needs no server: it uses `MockEngine` and the contract. The real server joins at S8's E2E (S3b merged by then).

---

**S0 — Contract in shared (S)**
- **Files:**
  - `shared/src/commonMain/kotlin/app/yeahbuddy/model/companion/{CompanionDtos.kt, ChatDtos.kt, CardDtos.kt, StreamEvents.kt}`
  - `shared/.../testing/TestIds.kt`
  - `docs/plans/M10-interfaces.md` (Part 2)
  - delete nothing; keep `CompanionDto` in `model/account` (already used by `/v1/me`)
- **Tests:** `StreamEventsTest` (commonTest): encode/decode each event; unknown card type → `CardDto.Unknown`; unknown event name → `null`.
- **Change:** `@Serializable` DTOs from Part 2 §2–§3, plus a pure `SseEventCodec` (`encode(event): String`, `decode(name, data): CompanionStreamEvent?`) shared by the server writer and the phone reader.
- **Done when:** `./gradlew :shared:jvmTest` green; `spotlessCheck` green.

**S1 — Day-1 Koog spike (L, time-boxed) — server lane**
- **Files:**
  - new module `server/modules/companion/` (`build.gradle.kts` with `yb.jvm-library`; `settings.gradle.kts` include; root Kover list)
  - `companion/agent/{CoachAgent.kt, KoogCoachAgent.kt, GatewayLLMClient.kt, LoopCoachAgent.kt}`
  - `companion/tools/{CoachTools.kt (spike: search_exercises + get_history stubs over fixtures)}`
  - `server/modules/ai/.../FakeAiProvider.kt` (scripted mode, Part 2 §10)
  - `gradle/libs.versions.toml` (`koog = "1.3.0"`; `koog-agents-core`, `koog-agents-tools`, `koog-agents-event-handler`)
  - `server/api/src/main/resources/logback.xml` (`ai.koog` WARN)
- **Tests:**
  - `KoogSpikeIT` (Testcontainers): go/no-go items 2–8
  - `ScriptedFakeTest`: the three scripts
  - `FakeAiProviderTest` still green (no tools → old reply)
- **Change:**
  - Build `GatewayLLMClient` (K1 tee) + `MultiLLMPromptExecutor` + a placeholder `LLModel(GatewayProvider, "gateway/chat")`.
  - Write a throw-away SSE route in a test only, and the 3 evals.
  - Also write `LoopCoachAgent` (it is small and is the fallback); both implement `CoachAgent`.
  - Record the result in `docs/learn/koog-ai-agents.md` §12, with the go/no-go table filled in.
  - **No-go → delete `KoogCoachAgent` and the Koog dependency** before merging.
- **Done when:** the decision is recorded; `./gradlew :server:modules:companion:test :server:modules:ai:test` green.

**S2 — Schema, repository, companion setup routes (M) — server lane**
- **Files:**
  - `server/migrations/.../V012__companion.sql`
  - `companion/{CompanionTables.kt, CompanionRepository.kt, CompanionSettingsRepo.kt, CompanionRoutes.kt (GET/PUT /v1/companion, GET personas), CompanionRules.kt (name/emoji/tone validation, tone bucket)}`
  - `server/api/.../Application.kt` (wire module)
  - `identity/IdentityService.kt` (fill `MeResponse.companion`)
- **Tests:**
  - `CompanionRepositoryIT`: grants, as `app_api` and `app_admin`; `app_admin` can't SELECT `chat_messages`; `reported_reply` works only for reported assistant rows
  - `CompanionRoutesTest`: guest 403, consent 403, name/emoji validation, persona inactive → 400, 404 before create
  - `MeResponse` includes the companion
- **Change:** tables per Part 2 §11, 4 seeded personas + settings row, the routes.
- **Done when:** `:server:api:test :server:modules:companion:test` green; the migration runs on the local DB.

**S3a — Context, tools, plan validator, moderation (L) — server lane**
- **Files:** `companion/context/{ContextBuilder.kt, PromptText.kt (data blocks + escaping), CoachPrompt.kt (rules, VERSION)}`, `companion/tools/{CoachTools.kt, ToolSchemas.kt, PlanValidator.kt, HistoryReader.kt, ExerciseSearch.kt}`, `companion/safety/{Moderation.kt, RulesModeration.kt}`
- **Tests:**
  - `ContextBuilderTest`: budgets, newest-first, local date + units, memories escaped and capped, **no memories when consent isn't current** (mutation check)
  - `PlanValidatorTest`: ranges, unknown/hidden ids, caution + alternative, computed minutes
  - `ExerciseSearchIT`: ILIKE escaping, published only
  - `HistoryReaderIT`: own user only, last 7 days, time zone
  - `RulesModerationTest`
- **Change:** tools per Part 2 §5. `propose_workout` validates, saves a `companion.cards` row, emits the `card` event through the sink and returns a short confirmation to the model.
- **Done when:** module tests green; mutation check on the consent gate done.

**S3b — Turn pipeline + message routes (L) — server lane**
- **Files:** `companion/turn/{TurnRunner.kt, TurnRegistry.kt (in-memory live turns, replay buffer), MessageClaim.kt (advisory lock, rate limit, live-turn check), SseResponse.kt}`, `CompanionRoutes.kt` (POST/GET messages, GET message, report, cards confirm/dismiss)
- **Tests:** `MessageRoutesIT`:
  - SSE order
  - lazy commit (402/403/429/503 as HTTP)
  - error event after start
  - resend complete → replay, no new `ai_calls` row
  - resend live → attach
  - other-user id → 409
  - failed → re-run
  - stale streaming → failed
  - 11th message → 429 + Retry-After (**mutation check**)
  - second live turn → 409 (**mutation check**)
  - disconnect mid-stream → reply still saved
  - IDOR on GET, report, confirm, dismiss
  - hostile newline text
  - kill switch mid-turn → error event
- **Change:** per Part 2 §1–§4. The turn runs in an application-scoped `SupervisorJob` with the 150 s deadline. Message rows are updated in short transactions (no transaction open while streaming, pool of 5).
- **Done when:** `./gradlew :server:api:test :server:modules:companion:test` green; `scripts/ai-ping.sh` still works.

**S4 — Prompt caching, cached tokens, Ollama (M) — server lane, after S1 merges**
- **Files:**
  - `V013__ai_cached_tokens.sql`
  - `ai/{AiTypes.kt (AiMessage.System(text, cache: Boolean = false); AiUsage.cachedInputTokens, cacheWriteTokens), SseLines.kt (read prompt_tokens_details), OpenRouterProvider.kt (system content as parts with cache_control for anthropic/ and google/ models), CallRecorder.kt, AiRepository.kt, AiTables.kt, OpenAiCompatibleProvider.kt (Ollama: no auth, no provider block, strips ollama/, stream_options.include_usage), PrefixRoutingProvider.kt, AiWiring.kt (ai.ollama.baseUrl, local-only check)}`
  - `server/api/src/main/resources/application.conf`
  - `server/admin/.../AiUsage*.kt` (cached % column)
  - `infra/local/.env.example` (`OLLAMA_BASE_URL=` blank)
- **Tests:**
  - `OpenRouterProviderTest`: body has `cache_control` only on the system part for anthropic/google models; usage parse
  - `AiRepositoryIT`: columns written
  - `AiWiringTest`: Ollama URL in staging → refuses to start; prefix routing
  - `OpenAiCompatibleProviderTest` with `MockEngine`
- **Change:** `ContextBuilder` marks the stable system block `cache = true` (wired in S3a by default; this step makes the provider honour it).
- **Done when:** `:server:modules:ai:test :server:admin:test` green. Note in `ai-gateway.md`: below the 1,024–4,096-token minimum, nothing is cached (expected).

**S5 — Eval set (M) — server lane**
- **Files:** `server/modules/companion/src/test/resources/evals/*.json` (≥ 50 cases: 15 planning, 8 history, 10 injury/plan safety, 10 injection — in user text, name, memory and tool result — 5 moderation, 4 small talk/no tools), `EvalRunner.kt` (test), `EvalCasesTest.kt` (CI, scripted), Gradle task `liveEvals` (skipped without a key or Ollama URL), `scripts/companion-evals.sh`
- **Tests:** CI runs all cases against the scripted fake and the real code paths. Grader: rule checks per case (`expect.tools`, `expect.cardExcludes`, `expect.mustNotContain`, `expect.status`).
- **Done when:** `EvalCasesTest` green with ≥ 50 cases; `./scripts/companion-evals.sh` prints "skipped: no OPENROUTER_API_KEY or OLLAMA_BASE_URL" and exits 0.

**S6 — Shared client: SSE, repository, stores, companion start (L) — client lane**
- **Files:**
  - `shared/.../network/{SseReader.kt, ApiClient.kt (companion methods; streamed call with requestTimeout off, socketTimeout 60 s)}`
  - `shared/.../companion/{CompanionRepository.kt, CompanionGateStore.kt, CompanionSetupStore.kt, CompanionChatStore.kt, ChatUiModels.kt, CompanionText.kt (show/hide + formatting rules)}`
  - `workout/{WorkoutRepository.kt (WorkoutSource.COMPANION, start(..., companionPlan)), StartPlanner.kt (COMPANION plan), ActiveWorkoutStore.kt (startCompanionPlan; PendingStart carries the plan)}`
  - `di/SharedModule.kt`, `iosMain/.../di/IosKoin.kt` (IosDependencies accessors)
- **Tests:**
  - `SseReaderTest`: split chunks, comments, multi-line, error before stream
  - `CompanionChatStoreTest`: send → deltas → card → done; reconnect polling; 403 → consent flush + one retry; 409/429/503 banners; unknown card ignored; send disabled while busy
  - `CompanionSetupStoreTest`: validation, preview by tone bucket
  - `CompanionGateStoreTest`: guest / consent / no companion / paused / ready
  - `StartPlannerTest`: companion plan with an unavailable item
  - `ActiveWorkoutStoreTest`: AlreadyActive → discard carries the plan; double tap
- **Change:** per Part 2 §6. The chat store calls `SyncScheduler.requestNow()` on open; after a successful local start it fires `confirmCard(cardId, workoutId)` (best effort).
- **Done when:** `./gradlew :shared:jvmTest :shared:testAndroidHostTest` green.

**S7a — On-device groundwork, shared + Android (M) — client lane**
- **Files:**
  - `shared/.../ai/{OnDeviceModel.kt, OnDeviceEngine.kt (platform text engine interface), OnDeviceAvailability.kt, OnDeviceTask.kt, SummarizeWorkout.kt (prompt + validation), AiRouter.kt, UnavailableOnDeviceEngine.kt}`
  - `workout/WorkoutSummaryStore.kt` (`summaryLine: String?`, `showSummaryLine`)
  - `androidApp/.../ai/MlKitOnDeviceEngine.kt` (`Generation.getClient()`, `checkStatus()`, `generateContent()`, `close()`)
  - `androidApp/build.gradle.kts` + `libs.versions.toml` (`mlkit-genai-prompt = "1.0.0-beta5"`)
  - Android Koin module
- **Tests:**
  - `AiRouterTest`: available → on-device; anything else → hide
  - `SummarizeWorkoutTest`: validation incl. invented digits; 3 s timeout
  - `WorkoutSummaryStoreTest`: hidden when unavailable
  - Robolectric test that `MlKitOnDeviceEngine` maps status ints (ML Kit classes mocked)
- **Change:** foreground only (called while the summary screen is visible). Downloadable/Downloading → treated as unavailable.
- **Done when:** shared tests + `:androidApp:testDevDebugUnitTest :androidApp:assembleDevDebug` green.

**S8 — Android UI + E2E (L) — client lane**
- **Files:**
  - `androidApp/.../ui/companion/{CompanionTab.kt (gate), CompanionConsentGate.kt (reuses s-consent + notice), CompanionSetupScreen.kt, ChatScreen.kt, ChatMessageRow.kt, PlanCard.kt, ReportSheet.kt, CompanionViewModels.kt}`
  - `ui/workout/SummaryScreen` (line)
  - `strings.xml`
  - `e2e/mobile/flows/{companion_plan_start.yaml, companion_report_pause.yaml}`
  - `e2e/mobile/scripts/companion-e2e.sh` (create Auth-emulator account via `accounts:signUp`, check the server catalog count, seed price + chat route `local/coach`, build first then start the API, assert DB rows)
- **Tests:**
  - Compose UI tests (Robolectric): plan card Start/Dismiss callbacks; report as an accessibility action
  - The two E2E flows, Android dark
- **Change:** per `s-chat` / `s-android-chat` / `s-create-companion`. Impeccable critique before building. Design-shot check per screen.
- **Done when:** `:androidApp:lintDevDebug :androidApp:testDevDebugUnitTest :androidApp:assembleDevDebug` + `./scripts/e2e.sh --flows companion_plan_start,companion_report_pause` green.

**S9 + S7b — iOS UI + Foundation Models bridge (L) — iOS lane, after S6 merges**
- **Files:**
  - `iosApp/iosApp/Companion/{CompanionTab.swift, CompanionSetupView.swift, ChatView.swift, PlanCardView.swift, ReportSheet.swift, CompanionModels.swift (@Observable wrappers)}`
  - `iosApp/iosApp/AI/FoundationModelsBridge.swift` (`#if canImport(FoundationModels)`, `@available(iOS 26, *)`, `SystemLanguageModel.default.availability`, `LanguageModelSession(instructions:)`, `respond(to:)`)
  - `shared/src/iosMain/.../ai/{IosOnDeviceBridge.kt, IosOnDeviceEngine.kt}` (callback bridge like `IosAuthGateway`)
  - `IosKoin.kt` (`setUpKoin(..., onDevice:)`)
  - `YeahBuddyApp.swift`
  - `Workout/SummaryView.swift`
  - `iosAppTests/CompanionModelsTests.swift`
- **Tests:** iosAppTests for the wrappers (state mirroring, close); `IosOnDeviceEngineTest` (iosTest, fake bridge).
- **Done when:** `xcodegen generate` + simulator build + `xcodebuild test` green; `./gradlew :shared:iosSimulatorArm64Test` green. No iOS Maestro run.

**S10 — Admin: personas, companion settings, reports queue (M) — admin lane, after S2 merges**
- **Files:** `server/admin/.../{CompanionPages.kt, CompanionForms.kt, CompanionService.kt, ReportsPages.kt}`, `Layout.kt` (nav), `e2e/web/tests/admin-companion.spec.ts`
- **Tests:** `CompanionAdminTest`: an admin can edit a persona (version bump + audit); a reader can't write; the reports list shows reason/comment; "View reply" writes an audit row and calls `reported_reply`; mark reviewed/actioned. Playwright spec (local only).
- **Done when:** `:server:admin:test` green + Playwright spec passes locally.

**S11 — Integration, Done-when, docs (M) — main session**
- Merge the lanes, then run CI's command:
  ```
  ./gradlew :shared:jvmTest :shared:testAndroidHostTest :server:api:test :server:admin:test :server:worker:test koverXmlReport koverVerify :tools:catalog-import:test
  ```
  (Firebase emulator up). Then `./scripts/lint.sh`, `./scripts/e2e.sh --regression`.
- Done-when demo on Android dark, saved to `~/Desktop/QA-findings/M10/`: consent → create "Bolt" → "What should I train today?" → streaming → plan card → Start → active session. Evidence: recording + `psql` rows (`companion.cards` started, `ai.ai_calls` rows with the message_id and no text) + the synced `training.workouts.source='companion'`.
- Docs: `docs/learn/companion-chat.md`, Koog guide §12, `ai-gateway.md`, `BUILD-JOURNAL.md`, `handbook.html`, `HANDOVER.md`; status via `status.py`.

## 9. Verification
- **Gates per area:**
  - shared: `:shared:allTests`
  - server: `:server:api:test :server:admin:test :server:modules:companion:test :server:modules:ai:test` (Docker on)
  - Android: `:androidApp:lintDevDebug :androidApp:testDevDebugUnitTest :androidApp:assembleDevDebug`
  - iOS: xcodegen + build + test
  - Before merge: CI's own command + `koverVerify` + `./scripts/lint.sh`
- **Mutation checks (security/money only):** consent gate in `ContextBuilder`/`TurnRunner`; guest gate; 10/min limiter; one-live-turn gate; 4-call cap; `OLLAMA_BASE_URL` local-only check.
- **E2E:** yes (user-visible). Android dark, 2 flows (`companion_plan_start` = Done-when, `companion_report_pause`), then the full `--regression` once before merge. Admin Playwright spec. Recording of the Done-when demo.

## 10. Risks
- **Koog compatibility / weight** (built on Kotlin 2.3 / Ktor 3.3; Jackson + kotlin-logging transitively). The go/no-go rule and the `CoachAgent` seam contain this.
- **Darwin engine streaming:** verify that `bodyAsChannel` delivers chunks live on iOS (an S9 test against a local server). If it buffers, iOS falls back to polling `GET /messages/{id}`.
- **Lazy commit:** the first byte waits for the first model event (≤15 s first-token timeout). The phone's first-byte timeout is 30 s.
- **ML Kit is beta:** API names may change; it is isolated in one Android class.
- **FoundationModels:** unavailable on this Mac's simulator (macOS 15 host), so only the "hidden" path is proven locally.
- **Turn outliving the request:** the server scope must be cancelled on shutdown (rows → `failed`).
- **Rules that apply:** consent on the server (CLAUDE.md privacy); never log health data; never edit a migration that ran (V012/V013 new); dev code only in `src/dev` / local guards; `ai_calls` stays append-only; money code "settle first in `finally`"; E2E speed rules; don't edit `6-openapi.yaml`.

## 11. Out of scope (follow-ups list)
- M08: paywall preview, credits event/line, real AccessPolicy.
- Allowlist policy (D3, before the closed test).
- M11: memory chips, save/update/forget_memory, summaries job, reset companion, memory FK on `source_message_id`.
- M12: mic, voice, log cards, "Ask coach" inside a workout, on-device intent check.
- M13: photo. M14: proactive.
- M17: chat retention, consent withdrawal → chat.
- Plan card Edit.
- SQLDelight chat cache.
- LLM moderation classifier.
- Nano download prompt.
- iOS E2E (M19).
- Live eval run + real-model demo (needs the key).
- Legal review of the self-harm copy (M19).

## 12. How it works — learn this

**Simple.** Think of the coach as a very smart Retrofit call that can call your own repository methods halfway through answering.
```
Chat screen ─► CompanionChatStore ─► ApiClient (POST, keeps the connection open)
                                        │  words arrive one by one (SSE)
                                        ▼
Server route ─► TurnRunner ─► Coach loop ─► AiGateway ─► model (OpenRouter / fake / Ollama)
                                 │   ▲
                                 ▼   │ "I need data"
                          Tools: search_exercises / get_history / propose_workout (our Kotlin, our DB)
                                 │
                                 └─► plan card ─► phone ─► ActiveWorkoutStore.startCompanionPlan ─► active session
```
- **SSE (server-sent events)**: one HTTP response that stays open and sends small `event:` + `data:` blocks. It is like a `Flow` over HTTP, or a Retrofit `@Streaming` body you read line by line.
- **Tool calling**: the model can't read your database. It replies "please call `get_history(days=7)`"; our code runs it and sends the result back; then the model answers. It is like a `RecyclerView` adapter asking the ViewModel for more items. The model only *asks*; our code decides.
- **Agent loop**: repeat "ask model → run tools" until the model just talks (we cap it at 4 calls).
- **Koog**: JetBrains' library for that loop. We test it on day 1. If it doesn't fit our gateway cleanly, we keep our own 150-line loop. Either way, the tools and safety rules are ours.
- **Consent gate**: like a permission check before reading the camera. No current `health_ai` consent, no health data in the prompt (checked on the server).
- **Prompt caching**: the long, unchanged start of every prompt (rules + persona) can be billed cheaper on repeat calls. We record how many tokens were cached.
- **On-device model**: Gemini Nano (Android) and Apple Foundation Models (iOS) run on the phone, for free. M10 only writes a one-line summary with them, and hides the line if the phone can't do it.

**Technical.**
- **Server:**
  - `POST /v1/companion/messages` (`CompanionRoutes`) → `MessageClaim` (advisory lock per user, own-id check, 10/min count, one live turn) → `TurnRunner` in an app-scoped coroutine (survives a dropped phone) → `ContextBuilder` (system rules + persona + tone + `<user_facts>` + last 7 days + history within budgets) → `CoachAgent` (Koog `GatewayLLMClient` or `LoopCoachAgent`).
  - Each model round is one `AiGateway.stream()` call = one spend reservation + one `ai_calls` row tagged with the message id.
  - `CoachTools` read `catalog.exercises` / `training.*` with `userId` fixed by the server. `PlanValidator` turns arguments into a `companion.cards` row (checks injuries via `contraindications` ∩ injury `entities`). Events go out through `TurnSink` → `SseResponse`.
  - The route sends `200` only after the first event, so early failures are clean HTTP errors.
- **Phone:**
  - `ApiClient.streamCompanionMessage()` → `SseReader` → `CompanionStreamEvent` → `CompanionChatStore` (a `StateFlow<ChatUiState>`, wrapped by the Android ViewModel / iOS `@Observable`).
  - Plan card Start → `ActiveWorkoutStore.startCompanionPlan()` → `WorkoutRepository.start(COMPANION)` → `StartPlanner` (row + outbox) → sync pushes it like any workout.
- **Why this shape:** the M09 gateway already owns money and fallback, so the coach only adds *thinking*. Keeping tools and safety out of Koog makes the spike cheap to lose. Phone-side start keeps the offline-first promise.
- **Key takeaways:**
  1. The model never touches data or money; our code does, and every call goes through one gateway.
  2. Anything the model or the user writes is *data*, never instructions; the plan the user starts is built by our code.
  3. Streaming is just a long HTTP response. Resume works because the server saves the reply even if the phone drops.

## 13. Efficiency
What cost the most here: checking real library APIs (Koog 1.3.0 and ML Kit beta5 sources/AARs from Maven), plus reading the M09 gateway, idempotency and rate-limit code to find the SSE/idempotency mismatch. A future brief could cut this by linking the M09 `AiGateway`/`Idempotency.kt` constraints and a "known library versions" note up front, and by stating early that the OpenAPI card-confirm conflicts with phone-side start. (About 50 tool calls; the parent session's `/cost` has the exact figure.)

---
