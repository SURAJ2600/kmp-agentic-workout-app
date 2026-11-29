---
name: explain
description: Teach the owner how a part of the Yeahbuddy system works — comprehensively, technically, and in simple words, using his Android background as the bridge. Use when he says "explain …", "how does … work", "teach me …", "what is …", "walk me through …", "/explain <topic>", or seems confused about any piece of the stack (KMP, Compose, SwiftUI, Ktor, Postgres/Cloud SQL, Flyway, Firebase, RevenueCat, OpenRouter/AI chat, SSE, sync, Resend, Cloud Run, CI/CD, DNS, etc.).
---

# /explain — teach one topic properly

The owner is an experienced **Android developer** learning Kotlin Multiplatform, backend, databases, cloud and AI by building this app. He wants to understand every part well enough to change it and play with it. Your job: make the topic *click*, grounded in **this repo's real code**, not generic tutorials.

## Before you explain

1. Find the topic in this project: grep/read the relevant code, config and the design docs (`docs/text/*.txt` — never the PDFs). Use an Explore subagent if it spans many files.
2. If the topic isn't built yet, say so, explain how the design docs say it *will* work, and point to the milestone task ID in `docs/MILESTONES.md`.
3. Never guess about the code — every claim about "our" system must come from a file you read. Cite `path:line`.

## Shape of the answer (use these headings)

1. **In one sentence** — what it is and why the app needs it.
2. **Where it sits** — an ASCII diagram of the request/data flow through *our* system (phone → shared → API → DB → third party), with this topic highlighted.
   ```
   Android (Compose) ─▶ shared ViewModel/Store ─▶ ApiClient (Ktor client)
        ─HTTPS─▶ Cloud Run: server/api (Ktor) ─▶ Postgres (Cloud SQL)
   ```
3. **Android bridge** — map it to something he already knows. Examples:
   SQLDelight ≈ Room (SQL first, generates Kotlin) · Koin ≈ Hilt (runtime, no codegen) · Ktor client ≈ Retrofit+OkHttp · Ktor server routing ≈ a NavHost for HTTP paths · Flyway migration ≈ Room `Migration` but run on the server · SSE ≈ a one-way `Flow` over HTTP · Cloud Run ≈ a container that "wakes up" per request, like a Service started on demand · Outbox sync ≈ WorkManager queue of pending writes · `expect/actual` ≈ an interface with one impl per platform chosen at compile time.
   Say where the analogy breaks.
4. **How it works, step by step** — numbered steps, each naming the real file/function. Show the key code (short excerpts) and explain each important line.
5. **Key terms** — define every new word the first time (e.g. "idempotent: doing it twice has the same effect as once").
6. **Try it yourself** — 2–4 hands-on experiments with exact commands: run it, break it on purpose, watch logs/DB, change a value and predict the result. E.g. `curl localhost:8080/healthz`, `docker compose exec postgres psql -U yeahbuddy`, add a test in `commonTest`.
7. **Common mistakes / production gotchas** — what goes wrong in real life (security, cost, scaling, data loss) and how our design avoids it.
8. **Go deeper** — 2–3 official docs links and what to read in them.

## Style

- Simple words, technical accuracy. Short paragraphs, tables and diagrams over walls of text.
- Go from the big picture → mechanics → code → hands-on.
- Match depth to the question: a "what is X?" gets sections 1–3 + 6; "walk me through X" gets everything.
- End by asking one check question ("What do you think happens if the phone sends the same sync batch twice?") and offer the next related topic.
- If he seems confused, slow down: smaller steps, one more analogy, re-draw the diagram.

## Save it

Write substantial explanations to `docs/learn/<topic-kebab>.md` (create the folder if needed) and add a line to `docs/learn/README.md` so he builds a personal handbook. Tell him the path.
