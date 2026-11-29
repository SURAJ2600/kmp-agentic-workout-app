# Cost reporting — rates and how to estimate

Source: platform.claude.com/docs/en/about-claude/pricing (checked 2026-11-05). Re-check when a model changes.

| Model | Input $/MTok | Output $/MTok | Cache read $/MTok | Cache write (5 min) $/MTok |
|---|---|---|---|---|
| Opus 5.5 | 4 | 20 | 0.20 | 5 |
| Fable 5.1 | 10 | 50 | 0.25 | 12.50 |
| Sonnet 5.5 | (look up) | | | |
| Haiku 4.5 | (look up) | | | |

## Where the numbers come from
- **Subagents:** the task notification each agent sends on finishing carries `<usage><subagent_tokens>…</subagent_tokens><tool_uses>…</tool_uses><duration_ms>…</duration_ms></usage>`. That is a single total — no input/output/cache split.
- **Main session:** not visible to Claude. The owner can type `/cost` (or `/usage`) in Claude Code for the session's own figure.

## Rough estimate (state it as rough)
Agent work is input-heavy (reading files, tool output). Assume **~90% input, ~10% output, no cache discount** — an upper-ish estimate:
- Opus 5.5 blended ≈ 0.9 × 4 + 0.1 × 20 = **$5.60 per million tokens**
- Fable 5.1 blended ≈ 0.9 × 10 + 0.1 × 50 = **$14 per million tokens**

Estimate = tokens ÷ 1,000,000 × blended rate. Real cost is usually lower (prompt caching). Round to cents and always say "≈".

## Report format
After each agent: `💰 <agent> (<model>) · <tokens> tokens · <tool calls> tool calls · <minutes> min · ≈ $<x>` + one line: **what cost the most → how to cut it next time**.
At the end of a ticket: a table of every agent run, the total, and the top 2–3 savings ideas.

## Levers that usually cut cost
- **Brief tighter:** give the agent exact `path:line`s and decisions so it reads less; point to the saved plan instead of re-explaining.
- **Batch steps** into one executor run (one context, no re-reading) — but split if the context would grow huge.
- **Scope the gate during iteration** (related test files), full gate once at the end — the executor's full jest/vitest runs are the biggest single tool output.
- **Model per job:** read-only planning/review on the cheaper capable model; check current rates (above) before assuming which is cheaper.
- **Don't re-run** what the main session will re-run anyway — or skip the main session's re-run when the agent's numbers are trustworthy for a low-risk change.
- **Reuse** seeds, flows and fixtures from the twin ticket instead of re-deriving them.
