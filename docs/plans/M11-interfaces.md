# M11 — interfaces contract


## 1. REST (`authenticatedUser {}`; guests allowed (Q12); errors `{"error":{"code","message","requestId"}}`)

| Method + path | Consent | Request | Response |
|---|---|---|---|
| `GET /v1/memories` | yes | — | `200 {"items":[MemoryDto],"count":Int}` (active only, newest first; ≤200, no paging) |
| `PATCH /v1/memories/{id}` | yes | `{"revision":Int,"text":string 1..300?,"category":Category?}` | `200 MemoryDto` · `400 validation_failed` · `404` · `409 conflict` (revision) |
| `DELETE /v1/memories/{id}` | **no** | — | `204` (unknown or someone else's id → `204`) |
| `DELETE /v1/memories` | **no** | — | `204` |
| `POST /v1/memories/{id}/undo` | yes (restore); no (undo of a create = delete) | `{"eventId":"uuid"}` | `200 {"undone":true,"memory":MemoryDto\|null}` · `404` · `409 undo_stale` |

```kotlin
object MemoryCategory { INJURY="injury"; GOAL="goal"; EQUIPMENT="equipment"; PREFERENCE="preference"; DIET="diet"
  SCHEDULE="schedule"; OTHER="other"; val ALL; val GROUP_ORDER = listOf(INJURY, GOAL, EQUIPMENT, PREFERENCE, DIET, OTHER) /* schedule → OTHER */ }
object MemorySource { ONBOARDING="onboarding"; CHAT="chat"; PHOTO="photo"; USER_EDIT="user_edit"; CONSOLIDATION="consolidation" }
object MemoryLimits { TEXT_MAX = 300; ACTIVE_MAX = 200; UNDO_DAYS = 7; EXPIRES_DAYS = 1..30 }
@Serializable data class MemoryDto(val id: String, val category: String, val text: String, val severity: String? = null,
  val source: String, val editedByUser: Boolean, val expiresAt: Instant? = null, val revision: Int,
  val createdAt: Instant, val updatedAt: Instant)
@Serializable data class MemoryListResponse(val items: List<MemoryDto>, val count: Int)
@Serializable data class MemoryPatchRequest(val revision: Int, val text: String? = null, val category: String? = null)
@Serializable data class MemoryUndoRequest(val eventId: String)
@Serializable data class MemoryUndoResponse(val undone: Boolean, val memory: MemoryDto? = null)
```
- PATCH re-computes entities from the new text on the server.
- PATCH sets `user_edited_at` (shown as `editedByUser`). It is never changed by the night job after that.

## 2. SSE addition (inside the existing `card` event, API Design p18)
```json
event: card
data: {"card":{"type":"memory","id":"<eventId>","memoryId":"…","action":"saved|updated|forgotten",
  "text":"Left knee injured","category":"injury","undone":false,"canUndo":true}}
```
```kotlin
@Serializable data class MemoryCardDto(val id: String, val memoryId: String, val action: String, val text: String,
  val category: String, val undone: Boolean = false, val canUndo: Boolean = true) : CardDto   // TYPE_MEMORY = "memory"
// PlanExerciseDto gains: val swapReason: String? = null   // "injury" | "equipment"; null on older cards = "injury"
```
- Memory cards come in the stream, in replay, and in `ChatMessageDto.cards` of the assistant reply. They are built from `memory_events` where actor = companion and `source_message_id` = the user message.
- A hard-deleted memory gives no card.
- `canUndo` = this event is still the memory's newest, it is ≤ 7 days old, and consent is current.
- M10 apps decode the card as `CardDto.Unknown` and skip it.

## 3. Tools (JSON Schema to the model; compact JSON results)
- **Facts block lines:** `- [m3] injury (knee, left): Left knee injured` (refs are valid for this turn only; a new save gets the next ref).
- **`save_memory`** `{"category":Category, "text":string 1..300, "entities":[string≤40] ≤8?, "severity":"low|medium|high"? (injury only), "expiresInDays":1..30?, "equipment":{"has":[Eq],"lacks":[Eq]}? (equipment only)}`
  → `{"ref":"m7","status":"saved|already_saved|blocked|limit_reached"}` (`blocked` = "the user removed this earlier; don't save it again unless they say it again").
- **`update_memory`** `{"ref":"m3", "text"?, "category"?, "severity"?, "expiresInDays"?}` → `{"ref","status":"updated|unchanged"}`.
- **`forget_memory`** `{"ref":"m3"}` → `{"ref","status":"forgotten"}` (archived; purged after 7 days).
- Errors: `{"error":"unknown ref m9"}`, `{"error":"no_consent"}`, `{"error":"at most 3 memory saves per message"}`.
- Entities are normalised through `EntityVocabulary`: body areas (`ProfileRules.bodyAreas`), sides, the 17 catalog muscles, equipment as `has:<eq>`/`lacks:<eq>` (Eq = the 12 catalog values), and `topic:nutrition|schedule`. Unknown entities are dropped.
- **`propose_workout` result** gains `"swapped":[{"from","to","reason"}]` and `"removed":[{"name","reason"}]`. `removed` holds **gear** clashes only (reason `equipment`). An injury clash with no safe alternative is **kept** with the existing M10 caution (`caution` field, "Careful: …") — Q2 = b.
- **`search_exercises`** items gain `"flags":["injury"|"no_equipment"]`, with safe ones first.

## 4. Consolidation (worker; `AiRequest.jsonSchema`)
- **Input** (system prompt + data blocks, escaped):
  - `<memories>` = `[m1] category (entities): text` (active, not user-edited ones marked `locked`);
  - `<messages>` = `[u1] <user text>` (user messages after the mark, ≤ 40 messages / 6,000 chars).
- **Output:**
  `{"ops":[{"op":"add","category","text","entities","severity"?,"expiresInDays"?,"from":["u3"]},{"op":"update","ref","text"},{"op":"deactivate","ref"},{"op":"merge","keep":"m1","drop":["m4"],"text"}]}`
- **Rules in code:**
  - ≤5 adds and ≤10 ops;
  - refs must exist; `locked` rows are left alone;
  - no deactivate/merge of an injury (Q7);
  - markers block adds (§3d);
  - dedupe by fingerprint;
  - re-check consent and `revision` at apply time;
  - event actor = `consolidation`.
- **Sweep (no model):** archive rows whose `expires_at` has passed; hard-delete archived rows older than 7 days.
- **Endpoints (worker, local-only until M19):** `POST /jobs/memory/nightly` → enqueue one task per user with chat after the mark and current consent. `POST /tasks/memory/consolidate {"userId"}`.

## 5. DB — V014
- `memory.memories` +
  - `revision int NOT NULL DEFAULT 1`, `user_edited_at timestamptz`, `archived_at timestamptz`, `fingerprint text`;
  - `CHECK (char_length(text) BETWEEN 1 AND 300)`, `CHECK (cardinality(entities) <= 16)`;
  - foreign key `source_message_id → companion.chat_messages ON DELETE SET NULL`;
  - index `(user_id, fingerprint) WHERE status='active'`.
- `memory.memory_events`:
  - `(id uuid pk, user_id text → users CASCADE, memory_id uuid → memories CASCADE, action CHECK (created, updated, forgotten, restored, merged, expired, undone), actor CHECK (companion, consolidation, user, onboarding, system), source_message_id uuid → chat_messages SET NULL, undoes uuid, before jsonb CHECK object|null, created_at)`;
  - indexes `(memory_id, created_at DESC)`, `(user_id, source_message_id)`.
- `memory.forgotten`: `(id uuid pk, user_id → users CASCADE, fingerprint text NOT NULL, topic text NOT NULL, reason CHECK (deleted, undone, cleared), created_at)`; indexes `(user_id, fingerprint)`, `(user_id, topic)`.
- `memory.consolidation_state`: `(user_id pk → users CASCADE, consolidated_until timestamptz NOT NULL, lease_until timestamptz, last_outcome text CHECK ^[a-z_]{1,40}$, created_at, updated_at)`.
- **Grants:**
  - `app_api`: memories SIDU; events SI (REVOKE UPDATE); forgotten SID; state SIU.
  - `app_worker`: memories SIUD; events SI; forgotten S; state SIU; SELECT on `companion.chat_messages`.
  - `app_privacy`: SELECT, DELETE on all.
  - `app_admin`/`app_readonly`: nothing.

## 6. Server and shared APIs
```kotlin
// server memory module
class MemoryStore(db: Database, clock: Clock) {
  suspend fun active(uid: String): MemoryRead            // Ok(list) | ConsentRequired
  suspend fun save(uid: String, draft: MemoryDraft, actor: Actor, sourceMessageId: UUID?): SaveOutcome // Saved|AlreadySaved|Blocked|LimitReached|ConsentRequired
  suspend fun update(uid: String, id: UUID, change: MemoryChange, actor: Actor, expectedRevision: Int?): UpdateOutcome
  suspend fun forget(uid: String, id: UUID, actor: Actor, sourceMessageId: UUID?): UpdateOutcome   // archive
  suspend fun delete(uid: String, id: UUID); suspend fun deleteAll(uid: String)                  // + markers, no consent needed
  suspend fun undo(uid: String, id: UUID, eventId: UUID): UndoOutcome
  suspend fun cardsFor(uid: String, userMessageIds: List<UUID>): Map<UUID, List<MemoryCardDto>>
}
class MemoryRetriever(store: MemoryStore, vocab: EntityVocabulary) { suspend fun forPrompt(uid: String, userText: String): PromptMemories /* lines + refs */ }
class SafetyFacts(...) { suspend fun of(uid: String): Safety? /* injuredAreas, EquipmentAccess; null = no consent */ }
// shared
class MemoryRepository(api: ApiClient) { suspend fun list(): ApiResult<MemoryListResponse>; suspend fun edit(id: String, r: MemoryPatchRequest): ApiResult<MemoryDto>
  suspend fun delete(id: String): ApiResult<Unit>; suspend fun clearAll(): ApiResult<Unit>; suspend fun undo(id: String, eventId: String): ApiResult<MemoryUndoResponse> }
data class MemoryUiState(val loading: Boolean, val gate: MemoryGate /* READY, NEEDS_CONSENT, OFFLINE, UNAVAILABLE, ERROR */,
  val intro: String, val countText: String?, val groups: List<MemoryGroupUi>, val emptyText: String?, val showClearAll: Boolean,
  val editing: MemoryEditUi?, val confirmClearAll: Boolean, val busy: Boolean)
data class MemoryGroupUi(val category: String, val title: String, val items: List<MemoryItemUi>)
data class MemoryItemUi(val id: String, val text: String, val sourceText: String, val untilText: String?, val editLabel: String, val deleteLabel: String)
data class MemoryEditUi(val id: String, val text: String, val category: String, val canSave: Boolean, val error: String?)
class MemoryStore(repo, companion: CompanionRepository, appScope) { fun refresh(); fun onEdit(id: String); fun onEditText(s: String)
  fun onEditCategory(c: String); fun onSaveEdit(); fun onCancelEdit(); fun onDelete(id: String); fun onClearAll(); fun onConfirmClearAll()
  fun onCancelClearAll(); val events: Flow<MemoryEvent /* Toast(text) | OpenConsent */>; fun close() }
// chat
data class MemoryChipUi(val cardId: String, val memoryId: String, val text: String /* "Saved: …" */, val state: ChipState /* IDLE, UNDOING, UNDONE */, val showUndo: Boolean)
sealed interface ChatItem { … data class Memory(val chip: MemoryChipUi) : ChatItem /* key "mem:"+cardId */ }
fun CompanionChatStore.onUndoMemory(cardId: String)
// profile
data class ProfileMemoryRow(val show: Boolean, val value: String? /* "8 items" */)
```

**Drift after the build (what the code really does):**
- `cardsFor` is an extension function in `MemoryCardsQuery.kt`, not a member of `MemoryStore`.
- `MemoryStore.save` also takes `sourceMessageAt`.
- `MemoryStore.delete` returns `Boolean` (was it found).
- `MemoryRetriever(store, clock)` (no `vocab` argument).
- Plan-card rows have a new optional field `cautionArea`. A swapped row shows the NEW exercise name plus the line "Safer swap for {old} ({area})" (injury) or "Swap for {old} (gear you have)" (equipment).

## 7. Copy (Android `strings.xml` and iOS `Localizable.xcstrings` use the same text; Q15)
- **Chip:** "Saved: {text}" · "Updated: {text}" · "Forgot: {text}" · button "Undo" · after undo "Undone" · a11y "Saved to memory: {text}"
- **Chip errors:** "This memory changed since. Open Memory to edit it." · "Couldn't undo. Try again."
- **Plan card:** "Swapped for one you have: {name}" (equipment) · existing "Swapped for a safer option: {name}" (injury)
- **Follow-up strings (added during QA):** "Couldn't load your memory." (viewer error) · "Until {d MMM}" when the end date is 7 or more days away (otherwise "Until {EEE}") · swap-row lines "Safer swap for {old} ({area})" and "Swap for {old} (gear you have)"
- **Profile row:** "Memory" · "{n} items" / "1 item"
- **Viewer:**
  - title "Memory" · intro "{name} plans with these. Edit or delete anything." (no coach: "Your coach plans with these. Edit or delete anything.")
  - groups "Injuries" "Goals" "Equipment" "Preferences" "Diet" "Other"
  - sources "From chat, {d MMM}" · "From setup, {d MMM}" · "From a gym photo, {d MMM}" · "Edited by you, {d MMM}" · "Tidied up by your coach, {d MMM}" · "Until {EEE}"
  - empty "Nothing saved yet. Tell your coach about injuries, gear or goals and they'll show up here."
- **Edit sheet:** "Edit memory" · "Category" · "Save" · "Delete" · a11y "Edit {text}" / "Delete {text}"
- **Errors:** "This memory was deleted." · "It changed on another device. Showing the latest."
- **Clear all:** "Delete all memory" → dialog "Delete everything your coach remembers?" · "Injuries, goals, equipment and preferences are removed on all your devices. Your workouts and chat stay." · "Delete all" · "Cancel"
- **Consent gate:** "Your coach's memory is hidden until you allow AI use of health details." · "Review consent" · "Delete all memory"
- **Offline:** "You're offline. Memory needs a connection." · "Retry" · unavailable "Memory isn't available on this build yet."
- **Withdrawal (replaces `privacy_withdraw_body`):** "Your height, weight, age and sex, and everything your coach remembers about you, are deleted from this phone and from our servers. Your workouts and other setup answers stay. You can turn this on again anytime."

## 8. Test ids (add to `TestIds.kt`)
`profile_memory_row, memory_screen, memory_intro, memory_group_<category>, memory_item, memory_item_edit, memory_item_delete, memory_empty, memory_consent_gate, memory_consent_review, memory_offline, memory_retry, memory_clear_all, memory_clear_confirm, memory_clear_cancel, memory_edit_sheet, memory_edit_text, memory_edit_category_<category>, memory_edit_save, memory_edit_delete, chat_memory_chip, chat_memory_undo`

## 9. OpenAPI deltas (the original `6-openapi.yaml` is not edited)
- Undo body `{eventId}` + `409 undo_stale`.
- DELETE one = 204 even when unknown.
- GET has no paging (≤200) and `count`.
- `MemoryDto.revision/editedByUser/expiresAt`.
- Memory card `action` is `saved|updated|forgotten` (design said `created`) + `canUndo`.
- `PlanExerciseDto.swapReason`.
- Guests may use `/v1/memories`.

## 10. Scripted fake additions (local/dev and tests only)
- **Coach** (`FakeCoachScript`, checked before the M10 rules):
  - `/(my )?(left |right )?(knee|back|shoulder|…) (is |hurts|injur)/i` → `save_memory{injury, text = the sentence (≤300), entities [area, side]}` → text "Saved. I'll keep your {area} safe."
  - `/remember (that )?(i'm|i am) (.+)/i` → `save_memory{diet if vegetarian|vegan|protein|eat, else preference, text}` → "Got it, I'll remember that."
  - `/no barbell|don't have a barbell/i` → `save_memory{equipment, equipment.lacks [barbell]}`.
  - `/(knee|back|shoulder).*(healed|fine now|better)/i` → `forget_memory{ref of the first injury line in <user_facts> with that area}` → "Great news. I've cleared that."
  - `/hate long workouts/i` → `save_memory{preference}`.
  - A plan request when facts contain "long workouts" → propose the first **3** (estimated ≤ 30 min).
- **Memory upkeep** (`FakeMemoryScript`, task `memory_upkeep`): for each `[uN]` matching "remember …" with no equal memory → `add` with `from:[uN]`; two memories with equal text → `merge`. Otherwise `{"ops":[]}`.
- **Dev seed:** price `local/memory` (0/0, manual) + route `memory_upkeep` → `local/memory`, max_output 800, max_cost 10000 (`scripts/memory-nightly.sh prep`, local DB only).

## 11. Config
- `memory { maxSavesPerTurn = 3, promptTokens = 450, undoDays = 7 }`
- worker `jobs.memory { enabled = ${?APP_ENV == local}, concurrency = 2, maxUsersPerRun = 500 }` (staging/prod refuse to start without the M19 OIDC check)

**Efficiency:** about 45 tool calls. The most time went into checking the catalog snapshot (no contraindications) and following the injury flow through ContextBuilder, TurnRunner and PlanValidator. A brief that states catalog data facts and the identity/memory module boundary up front would cut this.