# M10 — interfaces contract

## 1. REST endpoints (all under `authenticatedUser {}`; guest → `403 account_required`)

| Method + path | Consent | Request | Response |
|---|---|---|---|
| `GET /v1/companion/personas` | no | — | `200 {"items":[PersonaPresetDto]}` |
| `GET /v1/companion` | yes | — | `200 CompanionDto` · `404 not_found` |
| `PUT /v1/companion` | yes | `CompanionDto` | `200 CompanionDto` · `400 validation_failed` |
| `GET /v1/companion/messages?cursor=&limit=` (≤50, default 30, newest first) | no | — | `200 {"items":[ChatMessageDto],"nextCursor":string\|null}` |
| `POST /v1/companion/messages` | yes | `SendMessageRequest` | `200 text/event-stream` (§2) · errors §4 |
| `GET /v1/companion/messages/{id}` | no | — | `200 {"message":ChatMessageDto,"reply":ChatMessageDto\|null}` (reply `status:"streaming"` with partial `content` while the turn is live on this instance) · `404` |
| `POST /v1/companion/messages/{id}/report` | no | `{"reason":"unsafe\|wrong\|offensive\|not_helpful\|other","comment":string≤500\|null}` | `204` (repeat = 204) · `404` if not own assistant message |
| `POST /v1/companion/cards/{cardId}/confirm` | yes | `{"workoutId":"<uuid made on phone>"}` | `200 {"workoutId":"…"}` · same workoutId again = 200 · different = `409 conflict` · `404` |
| `POST /v1/companion/cards/{cardId}/dismiss` | yes | — | `204` · started card = `409 conflict` · `404` |

DTOs (`shared/.../model/companion/`):
```kotlin
@Serializable data class PersonaPresetDto(val id: String, val key: String, val name: String, val description: String,
    val sampleLines: List<String>)            // exactly 3: [gentle, balanced, tough]
// CompanionDto stays in model/account: name (1–24, ^[\p{L}\p{N} '’.-]+$ trimmed), emoji ∈ ALLOWED_FACES, personaPresetId, tone 0..100
object CompanionRules { val ALLOWED_FACES = listOf("🦖","🐺","🦁","🐻","🦅","🐙"); const val NAME_MAX = 24
    fun toneBucket(tone: Int): Int /* 0 gentle (0–33), 1 balanced (34–66), 2 tough (67–100) */ }
@Serializable data class SendMessageRequest(val id: String, val kind: String = "chat", val content: String,
    val photoId: String? = null, val context: JsonObject? = null)   // M10: kind must be "chat", photoId/context null (400 otherwise)
@Serializable data class ChatMessageDto(val id: String, val role: String, val kind: String, val content: String,
    val cards: List<CardDto> = emptyList(), val replyToId: String? = null, val status: String,
    val creditsCharged: Int = 0, val createdAt: Instant)          // status: streaming|complete|failed|blocked
@Serializable sealed interface CardDto  // decoded from JsonElement by "type"; unknown type -> CardDto.Unknown (skipped)
@Serializable data class PlanCardDto(val id: String, val title: String, val status: String /* proposed|started|dismissed */,
    val estimatedMinutes: Int?, val exercises: List<PlanExerciseDto>, val workoutId: String? = null) : CardDto
@Serializable data class PlanExerciseDto(val exerciseId: String, val name: String, val sets: Int, val repMin: Int,
    val repMax: Int, val restSeconds: Int?, val note: String? = null, val caution: String? = null,
    val alternativeExerciseId: String? = null)
```

## 2. SSE stream (`POST /v1/companion/messages`)
- Format: `event: <name>\ndata: <one-line JSON>\n\n`. A comment `: ping\n\n` every 15 s once started.
- **Silence before the first event.** The server answers only once the turn has its first event ("lazy commit", so
  a turn that fails first is a plain 402/403/503), and the `: ping` heartbeat can't start before that: no headers
  are sent yet. The phone's stream has no overall time limit, only a **60 s silence timeout** (`ApiClient`
  `STREAM_SILENCE_TIMEOUT_MS`), and it then falls back as follows:
  - silence **after** the 200 (headers received) → `stream_lost` → the chat store polls
    `GET /v1/companion/messages/{id}` (1, 2, 4… s, ≤ 30 s apart, 150 s in all) and shows the reply when it is final;
  - silence **before** the 200 (no first event within 60 s) → `offline` banner with Retry; Retry sends the same id,
    which attaches to the running turn here (or answers 409 `turn_in_progress` from another instance → the phone
    polls the same way). The turn itself keeps running on the server either way, and its reply is saved.
- Order: `delta*` and `card*` interleaved → optional `credits` (**not sent in M10**) → exactly one terminal `done` **or** `error`.

| event | data | notes |
|---|---|---|
| `delta` | `{"text":"…"}` | append in order |
| `card` | `{"card":PlanCardDto}` (with `"type":"plan"`) | after the card is saved |
| `credits` | `{"remainingToday":Int,"resetsAt":"ISO-8601"}` | defined for M08; M10 never sends it |
| `done` | `{"messageId":"<assistant msg id>","creditsCharged":0,"status":"complete\|blocked"}` | `blocked` = moderation notice |
| `error` | `{"code":"model_unavailable\|companion_paused\|credits_exhausted\|subscription_required\|turn_timeout\|internal","message":"…","resetsAt":"…"?}` | the user message is marked `failed`; the same id may be retried |

Resend rules for the same `id`:
- `complete` → 200 replay (one `delta` with the full text, current cards, `done`), no model call.
- live on this instance → attach (buffer replay + live).
- `streaming` elsewhere and <180 s old → `409 turn_in_progress`.
- `failed` or stale → run again.
- different content or another user's id → `409 conflict`.

## 3. Shared stream model
```kotlin
sealed interface CompanionStreamEvent {
  data class Delta(val text: String) : CompanionStreamEvent
  data class Card(val card: CardDto) : CompanionStreamEvent
  data class Credits(val remainingToday: Int, val resetsAt: Instant) : CompanionStreamEvent
  data class Done(val messageId: String, val creditsCharged: Int, val status: String) : CompanionStreamEvent
  data class Error(val code: String, val message: String, val resetsAt: Instant?) : CompanionStreamEvent
}
object SseEventCodec { fun encode(e: CompanionStreamEvent): String; fun decode(name: String, data: String): CompanionStreamEvent? }
```
Built in S0 (`shared/.../model/companion/StreamEvents.kt`):
- `encode` returns the **whole frame** (`event: …\ndata: …\n\n`), ready to write and flush; `SseEventCodec.PING` is the heartbeat comment.
- `decode` returns `null` for an unknown event name **and** for data it can't read (skip it); a stream that ends without `done`/`error` is the reader's error. New fields are ignored.
- `Error.resetsAt` defaults to `null` and is left out of the JSON when null.
- `CardDto.Unknown(json: JsonObject)` keeps the raw object; cards are read and written by `CardDtoSerializer` (adds `"type":"plan"`).
- Extra constants: `MessageRole`, `MessageKind`, `MessageStatus`, `CardStatus`, `ReportReason` (+ `COMMENT_MAX`), `ChatLimits.CONTENT_MAX`, `StreamErrorCode`; bodies `PersonaListResponse`, `MessagePage`, `MessageWithReply`, `ReportRequest`, `CardConfirmRequest`.
- Keyed test ids are functions: `TestIds.companionFace(i)`, `companionPersona(key)`, `chatSuggestion(i)`, `reportReason(reason)`.

## 4. Errors before streaming (`{"error":{"code","message","requestId"}}`)

| HTTP | code | When |
|---|---|---|
| 400 | `validation_failed` | bad uuid, empty or >2000 chars, kind ≠ chat |
| 402 | `subscription_required` / `credits_exhausted` | access policy (staging/prod until M08) |
| 403 | `account_required` | guest |
| 403 | `consent_required` | `health_ai` not current |
| 409 | `companion_required` | no companion yet |
| 409 | `turn_in_progress` / `conflict` | see §2 |
| 429 | `rate_limited` + `Retry-After` | >`messages_per_minute` (10) in the last 60 s |
| 503 | `companion_paused` + `Retry-After: 60` / `model_unavailable` | kill switch, spend guard, models down |

## 5. Tools (JSON Schema given to the model; results are compact JSON)
- `search_exercises` — `{"query":string≤60?, "pplTag":"push|pull|legs|core|cardio|full_body"?, "bodyPart":…?, "equipment":string≤40?, "limit":1..10 (default 8)}` → `{"exercises":[{"id","name","equipment","primaryMuscles":[…],"contraindications":[…]}]}` (published only).
- `get_history` — `{"exerciseId":uuid?, "days":1..28 (default 7)}` → `{"unit":"kg|lb","sessions":[{"date":"Mon 23 Nov","title","exercises":[{"name","sets":[{"weight":Number|null,"reps":Int|null}]}]}]}` (≤ 1,500 chars, trimmed oldest first).
- `propose_workout` — `{"title":string≤60, "exercises":[{"exerciseId":uuid,"sets":1..10,"repMin":1..50,"repMax":repMin..50,"restSeconds":0..600|null,"note":string≤120|null}] (1..12)}` → ok: `{"cardId":"…","shown":true,"cautions":[…]}`; invalid: `{"error":"exerciseId 0192… is not in the library; search again"}`. `estimatedMinutes` = Σ sets × (avgReps × 4 s + rest) / 60, rounded (our code).

## 6. Shared store APIs (Kotlin, consumed by Android ViewModels and iOS wrappers)
```kotlin
class CompanionRepository(api: ApiClient, settings: Settings, session: SessionStore) {
  suspend fun personas(): ApiResult<List<PersonaPresetDto>>
  suspend fun companion(): ApiResult<CompanionDto?>            // cached in Settings for the offline header
  suspend fun saveCompanion(c: CompanionDto): ApiResult<CompanionDto>
  fun send(request: SendMessageRequest): Flow<CompanionStreamEvent>   // throws nothing; maps HTTP errors to Error events
  suspend fun message(id: String): ApiResult<MessageWithReply>
  suspend fun history(cursor: String?): ApiResult<MessagePage>
  suspend fun report(id: String, reason: String, comment: String?): ApiResult<Unit>
  suspend fun confirmCard(cardId: String, workoutId: String): ApiResult<Unit>
  suspend fun dismissCard(cardId: String): ApiResult<Unit>
}
sealed interface CompanionGate { data object Guest; data object NeedsConsent; data object NeedsSetup; data object Paused
  data object Unavailable /* 402 or 404 */; data object Ready; data object Loading }
class CompanionGateStore(...) { val state: StateFlow<CompanionGate>; fun refresh(); fun close() }
data class CompanionSetupUiState(val personas: List<PersonaPresetDto>, val name: String, val emoji: String,
  val personaId: String?, val tone: Int, val previewLine: String, val canSave: Boolean, val busy: Boolean, val error: String?)
class CompanionSetupStore(...) { fun onName(s: String); fun onEmoji(e: String); fun onPersona(id: String); fun onTone(t: Int)
  fun save(); val events: Flow<SetupEvent /* Saved */>; fun close() }
data class ChatUiState(val header: ChatHeader /* emoji, name, personaName, showCredits=false */, val messages: List<ChatItem>,
  val input: String, val canSend: Boolean, val sending: Boolean, val typing: Boolean, val banner: ChatBanner?,
  val suggestions: List<String>, val inputCounter: String? /* shown from 1,800 chars */)
sealed interface ChatItem { data class User(val id: String, val text: String, val failed: Boolean)
  data class Assistant(val id: String, val text: String, val streaming: Boolean, val blocked: Boolean, val reported: Boolean)
  data class Plan(val card: PlanCardUi /* rows with optional weightText from nextTarget */) }
enum class ChatBannerKind { OFFLINE, PAUSED, RATE_LIMITED, RECONNECTING, OTHER_DEVICE, FAILED, UNAVAILABLE }
class CompanionChatStore(...) { fun onInput(s: String); fun onSend(); fun onSuggestion(i: Int); fun onRetry(messageId: String)
  fun onStartPlan(cardId: String); fun onDismissPlan(cardId: String); fun onReport(messageId: String, reason: String, comment: String?)
  fun onLoadOlder(); val events: Flow<ChatEvent /* OpenWorkout(id) | AskDiscard | ReportSent | OpenConsent */>; fun close() }
// ActiveWorkoutStore
fun startCompanionPlan(plan: CompanionPlan)   // CompanionPlan(cardId, title, exercises: List<CompanionPlanExercise>)
// On-device
enum class OnDeviceAvailability { AVAILABLE, DOWNLOADABLE, DOWNLOADING, UNAVAILABLE }
interface OnDeviceEngine { suspend fun availability(): OnDeviceAvailability; suspend fun generateText(instructions: String, prompt: String): String? }
class OnDeviceModel(engine: OnDeviceEngine) { suspend fun availability(); suspend fun <T> generate(task: OnDeviceTask<T>): OnDeviceResult<T> }
class AiRouter(onDevice: OnDeviceModel) { suspend fun workoutSummaryLine(s: SummarySnapshot): String? /* null = hide */ }
// iOS Swift implements: protocol IosOnDeviceBridge { availability(done:(Int32)->Void); generate(instructions:prompt:done:(String?)->Void) }
```

## 7. Copy (exact; Android `strings.xml` and iOS `Localizable.xcstrings` use the same text)

**Consent and setup**
- Consent extra line: "Your coach sends your messages and health details (like injuries) to our AI provider to answer. The provider keeps nothing and never trains on them."
- Consent declined: title "Your coach needs your OK" · body "To plan around injuries, the coach uses your health details. Logging works without it." · button "Review consent"
- Setup: "Create your companion" · "Name" (placeholder "e.g. Rex") · "Face" · "Persona" · "Tone" · "Gentle" / "Tough" · preview "{emoji} {name}: {sampleLine}" (name blank → "Your coach") · button "Save companion" · edit title "Edit companion"

**Chat**
- Placeholder "Message {name}" · typing "{name} is thinking…"
- Chips: "What should I train today?" · "Plan a 30-minute workout" · "How did my last week go?"
- Header menu: "Edit companion"
- Plan card: "{n} exercises · about {m} min" · row "{sets} × {repMin}–{repMax}" (same numbers: "{sets} × {reps}") + " · {weight} {unit}" when known · caution "Careful: {text}" · buttons "Start" (accent), "Dismiss" · started state "Started"
- Banners:
  - offline "You're offline. {name} needs a connection."
  - paused "{name} is taking a short break. Try again in a minute."
  - rate-limited "That's a lot of messages — wait {s} s."
  - reconnecting "Reconnecting…"
  - other device "Your coach is still answering on another device."
  - failed "{name} couldn't answer just now." + "Retry"
  - unavailable "The coach isn't available on this build yet."
- No exercises on phone: "These exercises aren't on this phone yet. Refresh the library."

**Report**
- "Report this reply" · reasons "Unsafe" / "Wrong" / "Offensive" / "Not helpful" / "Other" · "Add a comment (optional)" · "Send report" · toast "Thanks — we'll review it." · caption "Reported"

**Other**
- Self-harm notice (DECIDED, legal review in M19): "I can't help with that here. If you're thinking about hurting yourself, please reach out now — call 112 in the EU or your local emergency number, or contact a crisis line."
- Content-filter notice: "I can't answer that one. Let's get back to training."
- Summary line caption: "Written on your phone"

## 8. Test ids (add to `shared/.../testing/TestIds.kt`)
`companion_screen, companion_consent_gate, companion_consent_review, companion_setup_screen, companion_name, companion_face_0..5, companion_persona_<key>, companion_tone, companion_preview, companion_save, chat_screen, chat_input, chat_send, chat_suggestion_0..2, chat_message_user, chat_message_assistant, chat_typing, chat_banner, chat_retry, chat_menu, chat_edit_companion, plan_card, plan_card_title, plan_card_exercise, plan_card_start, plan_card_dismiss, report_sheet, report_reason_<reason>, report_comment, report_send, summary_ai_line`

## 9. OpenAPI deltas (the original `6-openapi.yaml` is not edited)
- `PlanCard.exercises[].name` added
- `PlanCard.workoutId` added
- `CardConfirmRequest = {workoutId}`; the server does not create the workout
- New codes `account_required`, `companion_required`, `turn_in_progress`
- `StreamDone.status` added
- `credits` event not sent in M10
- `: ping` heartbeat
- `GET /messages/{id}` may return a partial streaming reply
- `PersonaPreset.sampleLines` = 3 ordered by tone
- Cards are stored in `companion.cards` (DB design said jsonb)

## 10. Scripted fake (`FakeAiProvider`, local/dev and tests only)
- **No tools in the request** → unchanged: "Hi from the local fake model." (M09 tests stay green).
- **Last message is User and matches `/train|workout|plan|session|today/i`** → `ToolCalls[search_exercises {"pplTag": <push|pull|legs from the text, else "full_body">, "limit": 6}]`.
- **Last message is the ToolResult of `search_exercises`** → parse its JSON. Empty → text "I couldn't find exercises for that." Otherwise → `ToolCalls[propose_workout {"title":"<Tag> day","exercises": first 4 ids × {sets 3, repMin 8, repMax 12, restSeconds 90}}]`.
- **Last message is the ToolResult of `propose_workout`** → text deltas "Here's your plan. " / "Tap Start " / "when you're ready." A result with an `"error"` (plan refused by our checks) → text "I couldn't build that plan. Ask me again and I'll pick from the library." (S5)
- **User matches `/last week|history|did i/i`** → `get_history {"days":7}`, then the text "You trained {n} times in the last 7 days."
- **Otherwise** → "Got it. Ask me for today's workout any time."
- The existing `local/fail*` model ids still fail. Usage stays fixed (12/8 tokens). Dev seed: price `local/coach` (0/0, manual) + chat route primary `local/coach`, max_output 600, max_cost 10000 (`companion-e2e.sh`, idempotent upsert, local DB only).

## 11. DB (V012 companion, V013 ai)
- **`companion.persona_presets`**
  - `(id uuid pk, key text unique CHECK ^[a-z_]{1,40}$, name ≤40, description ≤120, system_prompt ≤2000, sample_lines jsonb CHECK array length 3, active bool, version int ≥1, updated_by uuid, created_at, updated_at)`
  - Seeds: `coach`, `hype_friend`, `calm_mentor`, `drill_sergeant`
- **`companion.companions`** `(user_id text pk → identity.users ON DELETE CASCADE, name, emoji, persona_preset_id → persona_presets, tone smallint 0..100, created_at, updated_at)`
- **`companion.chat_messages`**
  - `(id uuid pk, user_id → users CASCADE, role CHECK user|assistant|system_notice, kind CHECK chat|proactive|voice_log|photo, content text CHECK length ≤ 8000, content_hash text, reply_to_id → chat_messages SET NULL, status CHECK streaming|complete|failed|blocked, error_code CHECK ^[a-z0-9_]{1,40}$ or null, credits_charged int ≥0, persona_version int, created_at, updated_at)`
  - Index `ix_chat_messages_user_created (user_id, created_at DESC, id DESC)`
- **`companion.cards`**
  - `(id uuid pk, user_id → users CASCADE, message_id → chat_messages CASCADE, type CHECK plan, payload jsonb, status CHECK proposed|started|dismissed, workout_id uuid, created_at, updated_at)`
  - Index `(user_id, message_id)`
- **`companion.message_reports`**
  - `(id, message_id → CASCADE, user_id → CASCADE, reason CHECK 5 values, comment ≤500, review_status CHECK open|reviewed|actioned, reviewed_by uuid, reviewed_at, created_at, updated_at, UNIQUE(message_id, user_id))`
  - Index `ix_message_reports_open` WHERE open
- **`companion.conversation_summaries`** (as in the DB design; empty in M10)
- **`companion.settings`** singleton `(id bool pk CHECK id, messages_per_minute 1..60 = 10, max_model_calls 1..6 = 4, history_messages 0..50 = 20, updated_by, created_at, updated_at)`
- **`companion.reported_reply(report_id uuid)`** SECURITY DEFINER, `search_path` pinned → `(content, created_at, persona_version)` only for a reported **assistant** message
- **Grants:**
  - `app_api`: SELECT presets/settings; SELECT/INSERT/UPDATE companions, chat_messages, cards; INSERT/SELECT reports
  - `app_admin`: SELECT/INSERT/UPDATE presets and settings; SELECT/UPDATE(review_status, reviewed_by, reviewed_at, updated_at) reports; EXECUTE `reported_reply`; **no** SELECT on chat_messages or cards
  - `app_privacy`: SELECT/DELETE all
  - `app_readonly`: presets only
- **V013:** `ALTER TABLE ai.ai_calls ADD COLUMN cached_input_tokens int NOT NULL DEFAULT 0 CHECK (cached_input_tokens >= 0), ADD COLUMN cache_write_tokens int NOT NULL DEFAULT 0 CHECK (cache_write_tokens >= 0);`
- **Config (`application.conf`):** `companion { turnDeadlineMs = 150000, staleStreamingMs = 180000, heartbeatMs = 15000 }`, `ai.ollama.baseUrl = ${?OLLAMA_BASE_URL}` (blank = off; local/dev only).
