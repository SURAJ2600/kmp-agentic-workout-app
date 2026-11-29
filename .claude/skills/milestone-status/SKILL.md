---
name: milestone-status
description: Read or update yeahbuddy milestone status in docs/status/ — mark a milestone in progress, done, blocked or deferred, tick checklist items, sync progress counts, or find the next milestone to work on. Use when the user says "mark M02 done", "update the status", "what's next", "which milestone is pending", "tick that item", "finish the milestone", or when orchestrate / night mode starts or finishes a milestone.
---

# milestone-status

The plan is `docs/MILESTONES.md`; live status is `docs/status/` (one `Mxx-*.md` checklist per milestone + the board `docs/status/README.md`). Never edit the board's status cells by hand — use the script so the board, the milestone file, dates and the log always agree.

```sh
S=.claude/skills/milestone-status/status.py      # run from the repo root
python3 $S show                                  # board summary
python3 $S next                                  # "M02 resume" | "M03 start" | "M02 blocked" | "none"
python3 $S set M02 in-progress "night mode: building step 2/5"
python3 $S set M02 blocked "needs Firebase project — the owner"
python3 $S set M02 done                          # refused unless every checklist item is ticked
python3 $S sync                                  # recount [x] items after ticking checklists
```

| Status | Means | Effect on the queue (`next`) |
|---|---|---|
| `not-started` ⚪ | nothing yet | returned as `start` when it's first in line |
| `in-progress` 🟡 | picked up and being planned/built | returned as `resume` |
| `done` 🟢 | every checklist item ticked and the "Done when" demo passed (the script refuses `done` otherwise) | skipped (finished) |
| `blocked` 🔴 | can't continue without the owner (account, cloud, decision, failing step); reason logged | **stops the queue**: `next` returns `Mxx blocked` until the owner unblocks it |
| `deferred` ⏸ | intentionally postponed by the owner | skipped |

## Rules

1. **Picking up** a milestone: `set Mxx in-progress` (there is no separate planning status).
2. **While working**: tick `- [x]` items in `docs/status/Mxx-*.md` as each is really done (built + tested), then `sync`.
3. **Finishing**: `set Mxx done` only when every item is ticked and the "Done when" demo in `docs/MILESTONES.md` passed.
4. **Blocked**: `set Mxx blocked "<what is missing and exactly what the owner must do>"`. Nothing after it is picked until it's unblocked.
5. **Unblocking** (the owner says it's fixed): `set Mxx in-progress "unblocked: <what changed>"`.
6. Every status change is paired with a `build-journal` entry (`docs/learn/BUILD-JOURNAL.md`).
7. Status edits are committed with the milestone's work (`docs(Mxx): status → done`).
8. Never change the original design docs (`docs/1-PRD.pdf` … `docs/6-openapi.yaml`, `docs/text/`).
