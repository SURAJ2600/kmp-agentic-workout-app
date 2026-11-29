---
name: build-journal
description: Keep the owner's learning journal up to date. After ANY piece of work in yeahbuddy (a milestone step, feature, fix, setup, design, tooling change), append an entry to docs/learn/BUILD-JOURNAL.md explaining what was built layer by layer (shared/Android/iOS/server/web/infra), which libraries/tools were used and why, the commands run, gotchas, and how to do it manually — and update the matching topic guide in docs/learn/. Use when finishing work, when the user says "update the journal", "document what you did", "log this", "explain what we built", or together with every milestone-status update.
---

# build-journal

The owner is learning to build the whole app himself. Every piece of work must leave a trail he can follow **without help**. The journal is updated **in the same session as the work and the status update** — never "later".

## When
- At the end of every work piece (same moment as `milestone-status`), and at each layer switch in a long piece ("Android side done → now iOS").
- Night mode: one entry per milestone, written before the status is set to `done` / `blocked`.

## Where
- `docs/learn/BUILD-JOURNAL.md` — newest entry at the **bottom**, chronological story.
- **Then rebuild the HTML:** `python3 docs/learn/build-handbook.py` → `docs/learn/handbook.html` (one page with every guide; the owner reads this). Commit the `.md` files and `handbook.html` together.
- The matching topic guide in `docs/learn/` when something durable changed (new library → its guide's library table; new Docker service → `server-and-database.md`; new Mac tool → `mac-setup.md`; new UI pattern → `android-compose.md` / `ios-swiftui.md`; workflow change → `workflow-and-tools.md`). Keep `docs/learn/README.md` index current.

## Entry template (copy exactly, fill every section; write "—" if a layer was untouched)

```markdown
## YYYY-MM-DD · <Mxx> · <short title>

**Goal:** one sentence — what the user can do now that they couldn't before.
**Why this way:** the decision and the alternative we didn't take.

### What we built, layer by layer
1. **Contract / design:** endpoint in openapi.yaml, design screens (`s-…`), tokens used.
2. **Server (Ktor):** migration `V00x__…sql`, tables, routes, files.
3. **Shared (KMP):** models, ApiClient methods, SQLDelight `.sq`, repository, Store — files.
4. **Android (Compose):** ViewModel, screens, navigation — files.
5. **iOS (SwiftUI):** model, views, project.yml changes — files.
6. **Web / admin / infra:** …

### Libraries & tools
| Name | Version | What it does here | Android analogy | Why this one |

### Commands we ran
```sh
# each with a one-line comment
```

### Gotchas (what broke and how we fixed it)
- …

### Do it yourself (manual steps)
1. … numbered, no Claude needed.

### Verify
How to see it working (commands, screens, E2E flow, design-shot ids).
```

## Style
Simple words, Android analogies, real file paths (`path:line` when useful), no claims that weren't checked. Short paragraphs; tables and code blocks over prose.
