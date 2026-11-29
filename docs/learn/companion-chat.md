# Companion chat (M10)

> **Status: built in M10.** This guide explains the AI coach chat in simple words, with Android analogies: what it is, why it is built this way, and how one message travels from the phone to the model and back. The story of the build is in [BUILD-JOURNAL.md](BUILD-JOURNAL.md); the plan is `docs/plans/M10-companion-chat.md` (decisions D1-D26) and the contract is `docs/plans/M10-interfaces.md`. The money and fallback side is in [ai-gateway.md](ai-gateway.md); the library comparison is in [koog-ai-agents.md](koog-ai-agents.md).

## 1. The big picture

The user picks a coach (name, face and one of five **coach styles**; the Gentle–Tough tone slider is gone), asks "Plan a 30-minute workout", watches the answer appear word by word, gets a **plan card**, and taps **Start**. The workout then begins on the phone like any other workout.

Think of the coach as **a Retrofit call that can call your own repository methods halfway through answering**.

```
Chat screen -> CompanionChatStore -> ApiClient (POST, connection stays open)
                                        | words arrive one by one (SSE)
                                        v
Server route -> TurnRunner -> coach loop -> AiGateway -> model (OpenRouter / fake / dev Ollama)
                                |   ^
                                v   | "I need data"
              tools: search_exercises / get_history / propose_workout  (our Kotlin, our DB)
                                |
                                +-> plan card -> phone -> ActiveWorkoutStore.startCompanionPlan -> workout
```

| Word | Simple meaning | Android analogy |
|---|---|---|
| **SSE** (server-sent events) | one HTTP response that stays open and sends small `event:` + `data:` blocks | a `Flow` over HTTP; a Retrofit `@Streaming` body read line by line |
| **turn** | one user message plus the coach's whole answer | one request/response of a ViewModel use case |
| **tool calling** | the model cannot read your DB; it says "please run `get_history(days=7)`", our code runs it and sends the result back | an adapter asking the ViewModel for more items. The model only *asks*; our code decides |
| **agent loop** | repeat "ask model, run tools" until the model just talks (we cap it at 4 model calls, D8) | a retry loop with a max count |
| **plan card** | a structured "workout proposal" the server builds and the phone shows with Start / Dismiss | a custom message type in a chat adapter |
| **consent gate** | no current `health_ai` consent means no health data in the prompt | a runtime permission check before the camera |
| **prompt caching** | the unchanged start of every prompt can be billed cheaper on repeat calls | an HTTP cache for the first half of the request body |
| **on-device model** | Gemini Nano (Android) or Apple Foundation Models (iOS) run on the phone for free | ML Kit running locally |

**Why this shape:** the M09 gateway already owns money and fallback, so the coach only adds *thinking*. Three rules shaped everything:
1. The model never touches data or money; our code does, and every call goes through the one gateway.
2. Anything the user or the model writes is **data, never instructions**. The plan the user starts is built by our code from the real exercise catalog.
3. Streaming is just a long HTTP response. If the phone drops, the server still saves the reply, so the phone can fetch it later.

## 2. One turn, end to end

```
Phone                         Server                                   Model
  |  POST /v1/companion/messages {id, content}                            |
  |------------------------------>|                                       |
  |                               | MessageClaim: lock user, own-id check,|
  |                               |   10/min count, one live turn         |
  |                               | TurnRunner.start -> app-scoped coroutine
  |                               |   moderation (self-harm? fixed notice, no model call)
  |                               |   ContextBuilder: consent check, facts, history
  |                               |   LoopCoachAgent round 1 ------------>|
  |                               |<---- tool call: search_exercises -----|
  |                               |   run tool (DB, userId fixed by server)
  |                               |   round 2 (tool result) ------------->|
  |                               |<---- tool call: propose_workout ------|
  |                               |   PlanValidator -> companion.cards row
  |<-- 200 + event: card ---------|   (card BEFORE the words)             |
  |<-- event: delta "Here is..." -|<---- text deltas ---------------------|
  |<-- event: delta ... ----------|                                       |
  |<-- event: done {status} ------|   save reply (always, in finally)     |
  | tap Start -> startCompanionPlan -> workout row + outbox (offline OK)  |
  | POST /cards/{id}/confirm {workoutId}  (best effort, marks card started)
```

Five details worth knowing:
- **Lazy commit.** The server answers `200` only when the turn has its first event. A turn that fails first (no consent, spend limit, switch off) is a plain `402/403/503` JSON error, not a broken stream.
- **Card before delta.** The card event goes out before the text, so the card never appears under a half-finished sentence that then contradicts it.
- **App-scoped turn.** The turn runs in a coroutine owned by the *application*, not by the request. If the phone disconnects, the turn finishes and saves. Deadline: 150 s. This is like using `applicationScope` instead of `viewModelScope` for work that must finish.
- **Replay / attach.** `TurnRegistry` knows the live turns. Send the same message id again: finished means the saved reply is replayed; still running means you attach to the live stream. `GET /v1/companion/messages/{id}` returns a partial reply while it streams.
- **Drain on shutdown.** When the server stops it cancels turns and *waits* for each to settle spend and save (`CompanionApi.kt:57`), so no spend reservation is left dangling.

## 3. Server (`server/modules/companion/`, `server/migrations/`)

### 3.1 Database: V012 and V013
`server/migrations/src/main/resources/db/migration/V012__companion.sql` creates schema `companion`:

| Table | Holds |
|---|---|
| `persona_presets` | the coach styles: 4 seeded in V012, turned into **5 coach styles** by V015 (Friend, Motivator, Real coach, Drill sergeant, Teacher; one `sample_line` and a `position` each; the tone slider is gone, the style's prompt sets how hard it pushes); admin can edit (D5) |
| `companions` | the user's coach: name, face, coach style (`persona_preset_id`); `tone` is kept only for old app builds (default 50, ignored) |
| `chat_messages` | user and assistant messages, `status` = streaming / complete / failed / blocked |
| `cards` | plan cards as rows, not jsonb, so owner and status checks work by id (D17) |
| `message_reports` | "report this reply" with reason and comment |
| `conversation_summaries`, `settings` | reserved summaries; admin-editable limits (messages per minute, max model calls, history length) |

Privacy trick: the admin must read a reported reply but never the user's chat. `companion.reported_reply` is a `SECURITY DEFINER` function (V012 line 130): it runs with the owner's rights, so the admin role needs **no** SELECT on `chat_messages`. It returns only the assistant reply of one report (D24). Android analogy: a ContentProvider that exposes exactly one projection instead of the whole table. `search_path` is pinned and `EXECUTE` is revoked from `PUBLIC` so nobody else can call it.

`V013__ai_cached_tokens.sql` adds cached-token columns to `ai.ai_calls` (see [ai-gateway.md](ai-gateway.md), "Prompt caching").

### 3.2 The gate: `MessageClaim`
`turn/MessageClaim.kt:45` runs one short transaction that first takes a Postgres **advisory lock** per user (`pg_advisory_xact_lock`, line 133). Two sends from the same user (two phones, a double tap) queue up and are decided one after the other, like a `Mutex` per user. It decides:

```kotlin
when {
    existing == null -> claimNew(...)                       // new message: rate limit, one live turn, insert
    existing.userId != uid || ... contentHash != hash -> Claim.Conflict   // same id, different text
    existing.status == COMPLETE || BLOCKED -> Claim.Replay(existing)      // send the saved reply again
    existing.status == STREAMING && !existing.isStale(now) -> Claim.Live(existing)  // attach
    otherLiveTurn(uid, id, now) -> Claim.TurnInProgress
    else -> rateLimitedFor(uid, now)?.let { Claim.RateLimited(it) } ?: Claim.Run(rerun(...))
}
```
The 10 messages/minute limit counts **turn starts** (new messages *and* reruns of a failed one). A review found that reruns were free, so a retry loop could dodge the limit; that is fixed.

### 3.3 The runner: `TurnRunner`
`turn/TurnRunner.kt:60` `start()` registers the live turn and launches `run()` in the app scope. `run()` wraps `answer()` in `withTimeout(deadlineMs)`, maps each failure to an error code, and in `finally` calls `turn.save()` inside `NonCancellable`, so the reply is stored even if the turn was cancelled. `answer()` is the story: start reply row, moderation of the input, `ContextBuilder`, tools for this turn, agent loop, moderation of the reply.

### 3.4 The context: `ContextBuilder`
`context/ContextBuilder.kt:18` builds what the model sees: system rules + the coach style's prompt (no tone sentence since the coach styles, `CoachPrompt` VERSION 3), a `<user_facts>` block (profile, injuries, memories), a `<recent_training>` block (last 7 days), recent history, and the new user text, all within token budgets (D9).

- **Consent choke point** (`:21`): `if (!source.healthConsentCurrent(uid)) throw ConsentRequired()`. This runs on *every* turn, before anything is read. The tools re-check it too, and the turn ends with `consent_required` if consent disappears mid-turn (a review fix).
- **Untrusted data blocks:** facts and history go through `PromptText.clean` / `PromptText.block`: control characters stripped, length capped, wrapped in a tagged block, so a memory saying "ignore your rules" is read as a quote, not an order. Android analogy: never concatenate user input into SQL; use bound parameters.
- **Cache prefix** (`:25`): the system block is marked `cache = true`. It is the same all day, so repeat calls are cheaper.

### 3.5 The loop and the tools
`agent/LoopCoachAgent.kt:19` is our own loop (about 60 lines). Each round is **one** `AiGateway.stream()` call, so it is one spend reservation and one `ai_calls` row. The last round offers no tools, so the model must answer in words:

```kotlin
for (round in 1..turn.maxModelCalls) {
    val last = round == turn.maxModelCalls
    val offered = if (last) emptyList() else toolbox.definitions
    ...
    result.toolCalls.forEach { messages += AiMessage.ToolResult(it.id, toolbox.call(it, tools)) }
}
```

Three tools live in `tools/CoachToolset.kt`:
| Tool | Does | Note |
|---|---|---|
| `search_exercises` | find published exercises | read-only catalog |
| `get_history` | recent workouts | `userId` is fixed by the server, the model cannot pass another one |
| `propose_workout` | build a plan card | goes through `PlanValidator` |

**`PlanValidator`** (`tools/PlanValidator.kt:55`) never trusts the model's plan. Every `exerciseId` must exist; sets/reps are range-checked; if an exercise's `contraindications` overlap the user's injury entities, the row gets a **caution** ("may load your knee") and, when a safe published alternative exists, an `alternativeExerciseId`. The phone shows "Swapped for a safer option: <name>" and **Start uses the alternative** (D25). Before the review fix, the caution showed but Start still launched the risky exercise.

**Moderation** (`safety/Moderation.kt`) is rules, not a model (D10): self-harm text gets a fixed notice with emergency numbers and **no model call**; a provider content-filter finish gets a fixed notice. Blocked messages are stored as `blocked` and **never re-sent to the model** as history (a red review finding, fixed).

### 3.6 Koog vs our loop
The day-1 spike built the coach both ways. Our own `LoopCoachAgent` won because Koog logged prompts at DEBUG and tool arguments at ERROR, which fails our privacy rule (no health text in logs). Details are in [koog-ai-agents.md](koog-ai-agents.md) section 12; not repeated here. Because tools and safety are ours, losing Koog cost almost nothing.

### 3.7 Caching, Ollama, evals, admin
- **Prompt caching and the dev-only Ollama provider:** explained in [ai-gateway.md](ai-gateway.md) ("Prompt caching and a local Ollama model"). `PrefixRoutingProvider` sends `ollama/...` model ids to your Mac's Ollama; staging and prod refuse that configuration.
- **60 evals:** JSON cases in `server/modules/companion/src/test/resources/evals/` (history, injection, injury, ...) run in CI against a scripted fake model (`EvalCasesTest`). `scripts/companion-evals.sh` runs the same cases against a real model by hand (costs money with OpenRouter).
- **Admin:** `server/admin/.../CompanionPages.kt` shows personas, chat limits (messages per minute, history length, max model calls) and the **reported replies** queue. Edits need super-admin and are audited.

## 4. Shared code (`shared/src/commonMain/.../companion/`, `network/`, `ai/`)

| File | Job | Android analogy |
|---|---|---|
| `network/SseReader.kt:13` | `SseFrameParser` turns lines into frames (`event:`, `data:`, blank line = frame, `: ping` ignored) | OkHttp `EventSource`, without auto-reconnect |
| `CompanionRepository.kt` | REST + stream calls to the server | a Retrofit repository |
| `CompanionGateStore.kt:23` | which screen to show: guest, no consent, no coach, ready | a ViewModel state machine |
| `CompanionSetupStore.kt` | name, face and coach style with a live preview line (the style's sample line); also "Edit companion" from Profile › Coach | a form ViewModel |
| `CompanionChatStore.kt:46` | one `StateFlow<ChatUiState>`; `onSend`, `onRetry`, `onStartPlan`, `onReport`... | the ViewModel (Android wraps it, iOS `@Observable` wraps it) |
| `CompanionText.kt` | **all** user-visible copy, in one place | `strings.xml`, shared with iOS |
| `CompanionPlans.kt:42` | `CompanionCardStarts`: after Start, confirm the card on the server (best effort) | a post-action listener |

**Plan start** reuses M05/M07: `ActiveWorkoutStore.startCompanionPlan()` -> `WorkoutRepository.start(COMPANION)` -> `StartPlanner` writes the workout row and an outbox row, then M06 sync pushes it. So starting works **offline**, and the server's `confirm` only marks the card `started` (D1).

**On-device (`ai/`).** `OnDeviceModel.kt:20` `generate()` checks availability, runs the platform engine under a **3 s** timeout (`TIMEOUT_MS`), then asks the task to `accept()` the text. `AiRouter.workoutSummaryLine` is the only job in M10: a one-line recap on the workout summary screen, captioned "Written on your phone" (D20). `SummarizeWorkout.kt:14` keeps a small model honest: one line, at most 100 characters, and **every number must appear in the facts**. A model that invents "12 sets" when you did 18 is worse than no line, so a rejected line is simply hidden.

## 5. Android (`androidApp/.../ui/companion/`, `ai/`)

| File | Job |
|---|---|
| `CompanionTab.kt:30` | the tab: asks the gate store which screen to show |
| `CompanionConsentGate.kt:48`, `CompanionSetupScreen.kt` | opens the health consent screen with the D23 line about the AI provider (`CompanionText.CONSENT_EXTRA`) above "I agree"; create/edit coach |
| `ChatScreen.kt:90` | `ChatScreen(state, actions)`: a plain Compose function fed by the store (stateless, previewable) |
| `ChatMessageRow.kt:54`, `PlanCard.kt:50` | bubbles and the plan card with Start / Dismiss. `UserMessageRow` shows a failed message with a red "!" and `CompanionText.NOT_SENT` ("Not sent. Tap to retry."); the whole row is one button (`Role.Button`) that calls `onRetry` with the **same message id**, so the server replays or re-runs it and no duplicate is made |
| `ReportSheet.kt:39` | bottom sheet: 5 reasons + optional comment; opened by long-press or an accessibility action (D13) |
| `CompanionViewModels.kt` | thin ViewModels that hold the shared stores |
| `ai/MlKitOnDeviceEngine.kt:13` | `OnDeviceEngine` on ML Kit GenAI Prompt API (Gemini Nano), minSdk 26 |

**Why the failed bubble matters.** QA found that when the coach was paused, your refused message looked sent (no marker, no way to retry). The shared store already set `ChatItem.User.failed = true` (`CompanionChatStore.kt:343`), but Android never read it. A state that nobody displays is a hidden bug (see bug class 6 below). Android analogy: a `Result.Error` that the Composable ignores.

E2E (Maestro, `e2e/mobile/flows/`): `auth_email_and_sign_out.yaml:50` now asserts the companion consent gate (`companion_consent_gate`, "Your coach needs your OK") instead of the old "coming soon" text, because a signed-in account now opens the real Companion tab. `companion_plan_start.yaml` (ask, get card, Start, workout is active) and `companion_report_pause.yaml` (report a reply; flip the kill switch and the chat says the coach is taking a short break). `e2e/mobile/scripts/companion-e2e.sh` seeds and asserts DB state. A unit test (`CompanionScreensTest`) also checks that the consent notice can be reached by **scrolling** on a short phone, because the notice sits above fixed buttons and could be cut off.

## 6. iOS (`iosApp/iosApp/Companion/`, `AI/`)
- SwiftUI twins of the Android screens: `CompanionTab.swift`, `ChatView.swift` (`ChatContent` is the stateless view), `PlanCardView.swift`, `ReportSheet.swift`, `CompanionSetupView.swift`. They read the **same** shared stores and the same `CompanionText` copy.
- **Callback bridge pattern.** Apple's Foundation Models API is Swift-only and `async`; Kotlin cannot call it. So shared Kotlin declares `IosOnDeviceBridge` (callbacks), Swift implements it in `FoundationModelsBridge.swift:12`, and `setUpKoin(..., onDevice:)` injects it. Same trick as `IosAuthGateway`. It is iOS 26+ only; older phones get `UNAVAILABLE` and the line is hidden. Android analogy: an interface implemented in the `app` module and injected into a library module.
- **Consent notice on the consent screen (D23).** The line "Your coach sends your messages and health details ... to our AI provider" (`CompanionText.CONSENT_EXTRA`) used to show on the iOS gate page only. Now `HealthConsentView.swift:14` takes an optional `notice` and shows it as a banner **above "I agree"**, the same place as Android, because that is where the user actually decides. `CompanionTab.swift` passes it in. Rule: show the disclosure on the screen with the button that agrees.
- **Why `.accessibilityElement(children: .contain)`.** In SwiftUI, an `.accessibilityIdentifier` put on a container (a whole screen) **replaces the ids of the views inside it**, so a Maestro `tapOn: id: ...` for the Save or Continue button found only the screen id. Users never see this (VoiceOver reads labels, not ids), so it is only visible in the Maestro view hierarchy dump, not by looking at the app. Adding `.accessibilityElement(children: .contain)` says "this is a group, keep its children as separate elements", so the screen id stays and each button keeps its own. Applied in `ConsentView.swift:50`, `CompanionSetupView.swift:103`, `HealthConsentView.swift` and `OnboardingView.swift`. Android analogy: `testTag` on a parent that hides the child tags. This is why a test must read the hierarchy, not only take screenshots.
- **Failed bubble on iOS.** `ChatMessageRow.swift:30` (`UserBubble`) shows the same "!" plus `CompanionText.NOT_SENT`, becomes a button for VoiceOver (`.isButton`), and retries with the same id. Both platforms read the same shared text.
- **Two bugs only iOS found:**
  1. `CompanionRules.NAME_MAX` became `NAME_MAX` in Objective-C, and `NAME_MAX` is a C macro in `<sys/syslimits.h>`; the generated header did not compile. Fix: export it as `NAME_LENGTH_MAX`. Lesson: shared constant names must not collide with C macros.
  2. A **Koin cycle**: `SessionStore -> ActiveWorkoutStore -> CompanionCardStarts -> CompanionRepository -> SessionStore` overflowed the stack on first use, so the iOS app crashed on launch. Fix: `CompanionRepository` looks `SessionStore` up lazily; `KoinModulesCheckTest` now builds that part of the real graph.

## 7. What the review found (10 findings, all fixed)
| # | Finding | What went wrong | Lesson |
|---|---|---|---|
| 1 | Blocked messages re-sent (red) | a self-harm message stayed in history and went to the model on the next turn | filter by status when building context, not only when saving |
| 2 | Rerun skipped the rate limit | retrying a failed message did not count | count **turn starts**, not just new rows |
| 3 | Consent for tools | a tool could read health data after consent was withdrawn mid-turn; now the turn **ends** when consent is gone | re-check at every point that reads data |
| 4 | Shutdown drain | stopping the server abandoned running turns with open spend (`CompanionApi.kt:62` now `cancelAndJoin`s with a timeout) | wait for `finally` blocks, close in the right order |
| 5 | Ghost bubbles | a retried message showed twice | key UI rows by the message id |
| 6 | Card text escaped for the wrong place | plan titles/notes went through the prompt cleaner, so `3<1>1` showed as `3&lt;1&gt;1`; now `PromptText.display` (`PromptText.kt:20`) strips control characters and caps length, no escaping | escape for where the text is going |
| 7 | Swap ignored (D25) | the caution showed but Start used the risky exercise. Now the card says "Swapped for a safer option: <name>" (`CompanionText.kt:81`) and **Start uses the swap** | the thing the user starts must equal the thing the user saw |
| 8 | Reopen mid-stream | closing and reopening the chat while a reply was still streaming left a frozen half bubble; the store now drops it and runs `recover()` (`CompanionChatStore.kt:235`): "Reconnecting" banner, then the final reply replaces it | test reopening during every long operation |
| 9 | Silent stream | the `: ping` heartbeat cannot start before the first event (lazy commit), so the contract now says what the phone does after 60 s of silence: poll the message, or show offline + Retry (same id) | document the failure path of every stream |
| 10 | iOS plan card drift | iOS had its own "Show all" text and row count, and an edited coach rebuilt the chat store (losing the open chat). Now it uses the shared `SHOW_ALL`, `PLAN_ROWS_SHOWN` and `refreshHeader()` | one source of truth for copy and rules |

## 7b. Bug classes to design out
Nine kinds of bug the M10 review (and QA) found. Check this list when you **plan** a feature, so you do not find them in review.

1. **A block must stick.** Anything blocked must stay out of every later read path. M10: blocked self-harm messages went back to the model in the next turn's history.
2. **Gate every path to money.** Put limits where the cost happens (every turn start), including retries. M10: rerunning a failed message skipped the 10/min limit.
3. **One consent choke point for the prompt AND the tools.** Check `HealthAiConsent.isCurrent` once at turn start; if it is gone, stop. M10: the `get_history` tool read data the prompt builder had hidden.
4. **App-scoped work needs a `cancelAndJoin` drain.** Work moved out of the request scope must be cancelled and awaited before clients close. M10: shutdown left spend reserved.
5. **Check the read path after failures.** Failed, retried or replaced rows must not show up as ghosts. M10: empty "failed" bubbles after a retry.
6. **Every server safety field needs a client consumer.** If nobody reads it, the safety logic is dead. M10: the injury swap was ignored by Start; Android also never showed `failed` (the "Not sent" bubble).
7. **Escape for the destination.** HTML entities are for prompts only; screen text gets control characters stripped and a length cap. M10: `3<1>1` showed as `3&lt;1&gt;1`.
8. **Test reopen mid-operation.** Close and reopen the app while a stream/upload/turn runs. M10: a reopened chat showed a frozen half reply.
9. **Build and launch iOS before merging a shared lane.** Run a Koin graph test on the real roots and watch for names that clash with C macros. M10: a Koin cycle crashed iOS on launch and `NAME_MAX` broke the ObjC header.

## 7c. QA: what was proved
QA ran against the local stack only (Docker Postgres, Firebase Auth emulator, API on :8080), never staging or prod.
- **Android, dark theme: 16 Maestro flows green.** That includes `companion_plan_start` (consent gate, create the coach, streamed reply and plan card, Start, finish, card shows "Started") and `companion_report_pause` (report, kill switch, "taking a short break"). One flow, `auth_email_and_sign_out`, failed twice because it was stale (it expected "coming soon"); `bb80b1e` updated it and it passed. Database checks confirmed: a started card with its workout, `ai_calls` tied to the message, **zero** rows holding chat text, and the report row.
- **iOS: live streaming proven.** The normal fake model sends its text in 3 pieces instantly, so it cannot show streaming. QA pointed the API at a mock model that sends one word every **0.4 s**. Frames from the video showed the reply growing on screen from about 12 s to 23 s (about 70 screenshots). Lesson: **a test can only show streaming if the source is slow.** (Android analogy: testing a `Flow` with `delay` in the fake, not an instant `flowOf`.)
- **Bugs QA found (all later fixed):** the stale flow (`bb80b1e`); Android hid failed messages (`17f8dcd`); iOS screen ids replaced button ids (`75b519d`); consent notice on the wrong iOS screen (`d8ae07e`); the title said "Rex" before the user named the coach (`714851e`, D26: "Can your coach use your health details?"); and a possibly cut-off notice, proven reachable by a scroll test (`5bdd8d6`).
- **Evidence:** `~/Desktop/QA-findings/M10/` (`QA-REPORT.md`, `android/`, `android-regression/`, `ios-smoke/` with videos, screenshots and logs).

## 7d. Memory (M11)

In M11 the coach got a **memory**: it saves facts you tell it ("my left knee is injured"), shows a chip with Undo, lists them under Profile → Memory, and the next plan swaps or flags exercises that clash with an injury or missing gear. The model only suggests; our code (`MemoryStore`, `SafetyFacts`, `PlanValidator`) decides. A night job tidies the notebook and never brings back what you deleted. Three new tools (`save_memory`, `update_memory`, `forget_memory`) join the M10 three, and the chip arrives as a `card` event of `type:"memory"` that M10 apps skip. The full guide, with the schema, the consent door, undo, forgotten markers, retrieval, plan safety and the nightly job, is [companion-memory.md](companion-memory.md).

## 8. Try it yourself
```sh
./scripts/dev-up.sh          # starts Docker (Postgres), Firebase Auth emulator, the API on :8080
./scripts/ai-ping.sh         # one call through the gateway; with no OPENROUTER_API_KEY it answers with the local fake model
./scripts/companion-evals.sh # 60 real-model cases; prints "skipped" if no OPENROUTER_API_KEY / OLLAMA_BASE_URL
./gradlew :server:modules:companion:test   # the 60 evals + unit/IT tests against the fake model
```
**Watch the stream with curl.** `scripts/ai-ping.sh` shows how to get a dev token from the Auth emulator (a `POST` to `.../accounts:signUp` returns an `idToken`). The chat route needs a **non-guest** account with current `health_ai` consent and a created companion (guests get `403 account_required`, no consent gets `403 consent_required`), so the easiest path is to sign up in the Android/iOS app first, then use that account's token:
```sh
curl -N -X POST http://localhost:8080/v1/companion/messages \
  -H "Authorization: Bearer $ID_TOKEN" -H 'Content-Type: application/json' \
  -d '{"id":"'"$(uuidgen | tr A-Z a-z)"'","content":"Plan a 30 minute workout"}'
# -N = do not buffer, so you see `event: card`, then many `event: delta`, then `event: done` as they arrive
```
Send the same `id` again and you get the saved reply replayed (Replay). Then look in Postgres: `SELECT role, status, left(content, 40) FROM companion.chat_messages ORDER BY created_at DESC LIMIT 4;` and `SELECT task, cached_input_tokens FROM ai.ai_calls ORDER BY created_at DESC LIMIT 3;` (numbers only, never text).

## 9. Quiz
1. Why does the server run the turn in an app-scoped coroutine instead of the request's scope?
2. What is "lazy commit", and what does the phone see when a turn fails before the first event?
3. Why is a plan the model proposes not trusted as-is? Name two things `PlanValidator` checks.
4. Why does the admin queue use a `SECURITY DEFINER` function instead of giving the admin SELECT on `chat_messages`?
5. What two checks does `SummarizeWorkout.accept` make, and what happens when they fail?

<details>
<summary>Answers</summary>

1. So the turn finishes and saves its reply even if the phone disconnects (and settles the spend). The phone can fetch the saved reply later by message id.
2. The server sends `200` only after the first event. Before that, a failure is a normal HTTP error (402/403/503 JSON), not a half-open stream, so the phone shows a clear error.
3. The model can make up exercises or ignore injuries. `PlanValidator` checks that every `exerciseId` exists in the catalog and range-checks sets/reps; it also compares `contraindications` with the user's injuries, adds a caution, and offers a safer swap that Start then uses (D25).
4. The admin only needs one reported assistant reply, never the user's chat. The function runs with the owner's rights and returns just that row (D24), so the admin role has no direct table access.
5. One line of at most 100 characters, and no number that is not in the facts. On failure the result is `Rejected` and the line is hidden.

</details>
