# M11 — Companion memory

**Status:** 🟢 Done · **Launch?** Yes · **Started:** 2026-11-26 · **Done:** 2026-11-27

**Done when:** You tell the coach about a knee injury, it's saved, and the next plan swaps or flags every unsafe exercise (Q2 b).

**Evidence:** `~/Desktop/QA-findings/M11/` — recordings `M11-memory_knee_plan-android-dark.mp4`, `fixed-memory_knee_plan-android-dark.mp4`, `fixed-memory_undo_edit-android-dark.mp4`; screenshots `fixed-*.png`, `fixed2-*.png`; iOS `ios-memory-launch.png`.

See `../MILESTONES.md` for scope. Design detail: `../text/*.txt`.

## Checklist

### Backend / DB
- [x] Memory tables: memories, memory_events
- [x] Tools save/update/forget_memory (Koog tools); injury **and equipment** checks in code
- [x] `/v1/memories` list/patch/delete + undo
- [x] Nightly consolidation job (Cloud Tasks per user): add / update / deactivate / merge; never re-adds a user-deleted memory
- [x] Retrieval: always INJURY, GOAL, EQUIPMENT, PREFERENCE + entity matches normalized through the catalog; token budget; memory text treated as untrusted data

### Android
- [x] Memory-saved chip with Undo, memory viewer (edit, delete, clear all)

### iOS
- [x] Same in SwiftUI

### Tests
- [x] Injury-check tests, undo tests
- [x] Memory eval cases (injury → no deep squats; healed → squats allowed; no barbell → none; hates long workouts → short plan; deleted stays deleted; "remember I'm vegetarian" → saved); pgvector / Graphiti only if they show misses

## Learn (try `/explain <topic>`)
- Long-term memory for LLMs
- Cloud Tasks fan-out

## Log
- 2026-11-26 — 🟡 In progress: Started 2026-11-26 via orchestrate; branched from m10/companion-chat (M10 not merged yet)
- 2026-11-27 — 🟢 Done: merged 2026-11-27; live evals need the OpenRouter key
