# PRD addendum — on-device AI, AI routing, coach agent (Koog), memory and assistant integration

**Status:** approved by the owner, 2026-11-25. **Precedence:** where this addendum and `docs/1-PRD.pdf` / `docs/text/*.txt` / `docs/2-System-Design.pdf` differ, **this addendum wins**. The original design docs are not edited.
**Research behind it (2026-11-25):** see "Sources" at the end. Re-check the "Check later" list when starting M10, M12 and M20 — these platform features change fast.

## 1. Why
- **Cost:** every OpenRouter call costs money; small, structured jobs can run free on the phone.
- **Privacy:** on-device processing keeps health and workout data on the phone (GDPR special category) — no data sent, no provider involved.
- **Offline + speed:** on-device works in airplane mode and answers fast — fits the offline-first logger.
- **Reach:** letting the OS assistant (Siri / Shortcuts / Spotlight on iOS, Gemini on Android) call the app makes logging faster than opening it.

## 2. What the phones can do (Nov 2026)

| | Android — Gemini Nano (ML Kit GenAI) | iOS — Apple Foundation Models |
|---|---|---|
| Devices | AICore devices only: Pixel 9+, Galaxy S25+/Z, recent OnePlus, Motorola, Honor, Xiaomi/vivo… (not all phones) | Apple Intelligence devices (iPhone 15 Pro and newer), iOS 26+ |
| API / status | `com.google.mlkit:genai-prompt` — **beta**; `genai-agent` (tool loop) — **preview** | `FoundationModels` — stable |
| Context | ~4K tokens input, output ideally < 4K | 4,096 tokens shared input + output |
| Structured output | typed structured output | `@Generable` guided generation, tool calling |
| Limits | **foreground only**, per-app + daily battery quota (`BUSY`), output varies by Nano version | no model pinning (drift), background inference may be throttled |
| Cost / privacy | free, offline, nothing stored | free, offline |

**Consequence:** on-device models are for **small, structured, foreground** jobs. Long coaching chat with memory, multi-step tool use over history, vision on gym photos and background jobs stay in the cloud.

## 3. Routing rule — "phone first for small jobs, cloud for the coach"

| Feature (milestone) | Route | Fallback when the phone has no model / it fails |
|---|---|---|
| Parse typed or spoken sets — "bench 3 by 8 at 60" (M12) | **📱 on-device** → validate → confirm card | plain rules parser for common formats → cloud `propose_log` (needs health consent + AI access) |
| Simple commands inside Rex chat — "log 3×12 bench", "start my pull workout" (M12) | **📱 on-device intent check before the cloud call**; handled locally if confident | send to the cloud as a normal chat message |
| One-line workout summary / short tip (history detail, summary, Today) (M10) | **📱 on-device** | hide the line (no cloud call — nice-to-have) |
| Exercise-name matching for parsed text (M12) | **📱 on-device** + catalog search | catalog fuzzy search only |
| Rex coaching chat, plan cards, tools over history (M10) | **☁️ OpenRouter** via the M09 gateway | — (kill switch / spend guard show the existing error states) |
| Memory save/update/consolidation (M11) | **☁️ OpenRouter** (server) | — |
| Gym photo → equipment (M13) | **☁️ OpenRouter** vision | — |
| Proactive coach lines (M14) | **☁️ OpenRouter** (background, server-side) | — |

Rules:
1. **Never block a core flow on the on-device model.** Every on-device feature has a non-AI or cloud fallback, or is optional.
2. **Always confirm before writing.** Anything an AI parsed (on-device or cloud) is shown as a confirm card before it is saved.
3. **On-device = no health-data send.** On-device features need no `health_ai` consent for *sending* (nothing leaves the phone); the cloud fallback keeps the existing consent rule (`HealthAiConsent.isCurrent`).
4. **On-device calls never go through the gateway and never use AI access/credits** (M08 credits apply to cloud calls only).
5. **Keep prompts tiny** (fit in ~3K tokens with room for output); one shared output schema per task, validated in shared Kotlin.
6. **Foreground only** for on-device work; anything in the background goes to the cloud or waits.

## 4. Architecture (KMP)
- `commonMain`: `interface OnDeviceModel { suspend fun availability(): OnDeviceAvailability; suspend fun <T> generate(task: OnDeviceTask<T>): OnDeviceResult<T> }` + `OnDeviceAvailability` (Available / Downloadable / Downloading / Unavailable). Tasks (e.g. `ParseSets`, `SummarizeWorkout`, `DetectIntent`) own their prompt, their output schema and the **validation in shared Kotlin**.
- `AiRouter` (shared) decides per task: on-device if available and the task allows it → else the rules parser / cloud gateway / hide, per §3. One place to change routing.
- **Android:** implementation over ML Kit GenAI Prompt API (`checkStatus()`, structured output), bound in Koin.
- **iOS:** Swift class over `FoundationModels` (`SystemLanguageModel.availability`, `@Generable`), injected into Koin from the app target (Foundation Models is Swift-only; not callable from Kotlin/Native directly).
- No third-party KMP wrapper libraries (immature) — our own thin interface.
- **Quality:** a small eval set per task (inputs → expected structured output) run on both platforms' real models before a milestone ships; re-run after OS updates (no model pinning).
- **Measure:** count on-device vs cloud vs fallback per task locally and (after M18 analytics consent) as aggregate events — to prove the saving.

## 5. Assistant integration — new milestone M20 (after launch, after M12)
Expose a few app actions to the OS assistant; platform glue calls the existing shared stores/repositories.

| Action | Android (AppFunctions) | iOS (App Intents) | Order |
|---|---|---|---|
| "How many workouts this week?" | read function | intent + snippet | 1 (read-only) |
| "What did I lift last time on squat?" | read function | intent / value query | 1 |
| "Start my pull workout" | `startWorkout` | intent, opens the app | 2 |
| "Log 3 sets of bench at 60 kg" | `logSets` (write) | intent with `ExerciseEntity` | 3 — always with a confirmation step |

- **Android:** `androidx.appfunctions` (stable 1.0.0, Android 16), `@AppFunctionDeclaration` in an `AppFunctionService`. **Gemini calling third-party AppFunctions is a gated developer preview** (apply to the Connected Apps Platform early; listed testers only) → build it, test with `adb shell cmd app_function …`, **don't promise it to users** until Google opens it.
- **iOS:** App Intents + App Shortcuts + Spotlight work today (incl. the EU). **Siri AI natural-language calls are English-only and not available on EU iPhones (DMA delay, iOS 27)** → Shortcuts/Spotlight are the dependable path for EU users.
- Writes reuse the M12 parser + confirm card; every write is a normal local write (row + outbox), so sync works unchanged.

## 6. Milestone impact
- **M09 AI gateway:** unchanged; gateway handles cloud calls only. Note in the gateway docs that on-device calls bypass it.
- **M10 companion chat:** coach agent on **Koog** after a day-1 spike (§6a); add the shared `OnDeviceModel` + `AiRouter` + both platform implementations + availability; first on-device feature = one-line workout summary (optional, hidden when unavailable). Chat itself stays cloud.
- **M11 memory:** approach in §6b.
- **M12 log by chat & voice:** set parser **on-device first** → rules parser → cloud `propose_log`; on-device intent check before cloud chat calls; eval set for the parser.
- **M13 / M14:** cloud (vision; background) — unchanged.
- **M20 assistant & shortcuts (new, After launch, depends on M12):** §5.
- **M08 paywall + credits:** credits count cloud calls only; on-device features stay free for everyone.

## 6a. Coach agent framework — Koog (decided 2026-11-25)
- The cloud coach (M10) runs on **Koog** (`ai.koog:koog-agents`, JetBrains, Apache 2.0, 1.3.0 at decision time) on the **server** (Ktor/JVM): `AIAgent` + annotation-based `ToolSet` tools (`search_exercises`, `get_history`, `propose_workout`, `save/update/forget_memory`), `maxIterations` cap, event handlers for tool-call logging (tool **names** only, never health text), `ChatMemory` with our own Postgres `ChatHistoryProvider`, history compression for long chats, streaming.
- **Koog does not replace:** the M09 gateway (spend guard, kill switch, `ai_calls` log, fallback) — Koog's model calls **must go through the gateway** (custom client/executor over the gateway); our memory retrieval rules (§6b); safety checks in code; consent checks.
- **Day-1 spike in M10 before building on it:** (1) a Koog agent with 2 tools calling the model through our gateway with an OpenRouter model id; (2) streaming the reply to the app over SSE; (3) 3 eval cases pass. If any fails → fall back to our own small tool loop (tools, memory rules and safety checks stay identical).
- Not used: LangChain / LangChain4j / Spring AI; Koog `LongTermMemory` (beta) — our memories stay in Postgres.

## 6b. Companion memory approach (M11, decided 2026-11-25)
- Postgres `memory.memories` (text + category + entities + active/updated_at), **no Graphiti / Zep / Mem0** (extra service + second copy of health data).
- Capture: **live** (model calls `save_memory` during chat; Undo chip) + **nightly consolidation** (one cheap model call per user who chatted: add / update / deactivate, merge duplicates) + **manual** ("remember…", memory viewer).
- Retrieval: **always send INJURY, GOAL, EQUIPMENT and PREFERENCE** memories + memories whose entities match the exercises/muscles/joints in play; newest first within a token budget. Entities normalized through the catalog (muscles, joints, synonyms).
- Code checks, not trust: injury check **and equipment check** on every proposed plan.
- A memory the user deleted is **never re-added** by the nightly job (keep a "deleted by user" marker).
- Memory text is untrusted input (marked data block, length cap).
- **Memory eval cases** (injury → no deep squats; healed → squats allowed; no barbell → no barbell exercises; "hates long workouts" → short plan; deleted memory stays deleted; "remember I'm vegetarian" → saved).
- **Upgrade only on evidence:** misses on loose facts → turn on pgvector (column already reserved); misses on changing facts → consider a temporal graph (Graphiti) then.

## 7. Risks
Gemini Nano API is beta and device coverage is partial; output differs by phone (→ fallbacks, validation, confirm cards) · 4K context on both platforms (→ tiny prompts) · Android foreground-only + quotas (→ no background on-device work) · Apple model drift (→ eval set) · Siri AI unavailable in the EU · Gemini AppFunctions access gated.

## 8. Check later
- **iOS 27 Private Cloud Compute via Foundation Models** (~32K context; reportedly no API cost for Small Business Program apps < 2M downloads) — unverified; could replace OpenRouter for some non-health prompts. Re-check at M10.
- ML Kit GenAI Prompt API leaving beta; Agent API (on-device tool loop) leaving preview.
- Gemini → third-party AppFunctions general availability; Siri AI in the EU.

## Sources
Koog: docs.koog.ai (basic-agents, graph-based-agents, tools/annotation-based-tools, streaming-api, llm-providers, features/chat-memory, features/long-term-memory, history-compression, features/open-telemetry) · github.com/JetBrains/koog
developer.android.com/ai/gemini-nano · developers.google.com/ml-kit/genai · developers.google.com/ml-kit/genai/prompt/android · developers.google.com/ml-kit/genai/agent/android · developer.android.com/ai/appfunctions · developer.android.com/jetpack/androidx/releases/appfunctions · developer.android.com/ai/appfunctions/create-manage-connected-apps · developer.apple.com/documentation/foundationmodels/managing-the-context-window · developer.apple.com/videos/play/wwdc2026/343/ · developer.apple.com/apple-intelligence/ · apple.com/newsroom/2026/06/due-to-dma-siri-ai-delayed-in-eu-for-ios-27-and-ipados-27/
