# M09 — AI gateway (credits moved to M08)

**Status:** 🔴 Blocked · **Launch?** Yes · **Started:** 2026-11-25 · **Done:** —

**Done when:** A real AI call goes through the gateway (route + fallback), is logged in `ai_calls` without prompt text, and the global daily spend guard and kill switch block calls. (Reordered by the owner 2026-11-25: credits + paywall are built last, in M08. Real OpenRouter key from M09, low spend cap, never committed.)

See `../MILESTONES.md` for scope. Design detail: `../text/*.txt`.

## Checklist

### Backend / DB
- [x] Migrations V010 (idempotency fencing token) + V011 ai tables: model_prices, model_routes, ai_calls, kill_switches, spend_settings, spend_days
- [x] Dev-only `AccessPolicy` stand-in (everyone allowed), absent from prod builds + test (`DevCodeAbsentFromImageTest`)
- [x] OpenRouter client with fallback model + global daily spend guard

### Web / Admin
- [x] AI models & routes, kill switches, AI usage log

### Tests
- [x] Kill-switch test, spend-guard test, fallback test

## Learn (try `/explain <topic>`)
- Guide: `docs/learn/ai-gateway.md`
- LLM APIs & OpenRouter
- Cost control
- Atomic SQL updates

## Log
- 2026-11-25 — Built: ai module (gateway, OpenRouter + fake providers, spend guard, kill switches), V010/V011, dev-only AccessPolicy + `/v1/dev/ai/ping`, admin pages (models, switches, usage). Demos with the local fake model, evidence `~/Desktop/QA-findings/M09/`: fallback (attempt 2 after `local/fail-primary`), `ai_calls` rows without text, companion switch off -> 503 `companion_paused`, hard/soft spend limit blocks. Real OpenRouter call still missing.
- 2026-11-25 — 🔴 Blocked: the owner: create the OpenRouter key ($5 limit), put it in infra/local/.env, then run the real-call demo (plan S8)
