# M10 — AI companion chat

**Status:** 🟢 Done · **Launch?** Yes · **Started:** 2026-11-25 · **Done:** 2026-11-27

**Done when:** A user (dev access stand-in until M08) asks for today's session, gets a plan card, and starts the workout from it.

See `../MILESTONES.md` for scope. Design detail: `../text/*.txt`.

## Checklist

### Day-1 spike — Koog (PRD addendum §6a)
- [x] Koog agent (`ai.koog:koog-agents`) with 2 tools calling the model **through our M09 gateway** (OpenRouter model id); SSE streaming to the app; 3 eval cases pass → build on Koog, else our own tool loop

### Backend / DB
- [x] Companion tables: persona_presets, companions, chat_messages, conversation_summaries
- [x] `POST /v1/companion/messages` SSE (delta/card/credits/done/error), resume by message id
- [x] Context builder with token budgets; tools search_exercises, get_history, propose_workout
- [x] Moderation, prompt-injection hardening, report-a-reply, 10 msgs/min
- [x] Eval set (50+ conversations) in CI

### Android
- [x] Health-data consent, create companion (paywall preview → M08) (name, emoji, persona, tone)
- [x] Streaming chat UI, plan card → start workout

### iOS
- [x] Same in SwiftUI

### Web / Admin
- [x] Persona / companion config, reported-replies queue

### Tests
- [x] SSE stream tests, tool-calling tests, eval run

### On-device AI groundwork (PRD addendum, the owner 2026-11-25)
- [x] Shared `OnDeviceModel` + `AiRouter` + availability; Android ML Kit GenAI Prompt API; iOS Foundation Models (Swift, injected)
- [x] Optional one-line workout summary on-device (hidden when unavailable)

## Learn (try `/explain <topic>`)
- Server-sent events
- LLM tool calling
- Prompt & context design
- AI safety

## Log
- 2026-11-25 — 🟡 In progress: Started 2026-11-25 via orchestrate; the owner away — recommended defaults taken, logged in plan
- 2026-11-26 — 🟢 Done: Built on branch m10/companion-chat; Done-when proven on Android dark (~/Desktop/QA-findings/M10/); awaiting the owner's review + merge
- 2026-11-27 — 🟢 Done: coach styles (friend/teacher/motivator, V015) merged to main
