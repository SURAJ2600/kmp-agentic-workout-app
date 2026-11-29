---
name: git-commit
description: Create branches, stage files, write Conventional Commit messages and (optionally) push / open a PR for yeahbuddy. Use when the user says "commit", "commit my changes", "write a commit message", "make a branch", "start M05", "push", "commit and push", "split this into commits", "squash", "raise a PR" or "open a pull request". Never commits unless the user asked.
---

# Git commit (yeahbuddy)

Commits are small, focused, and written in Conventional Commits with the
**milestone or module as the scope**. The developer is the only author.

## Hard rules (never break these)

1. **Commit only when the user asks.** Finishing a task is not permission to commit.
2. **No AI attribution.** Never add `Co-Authored-By: Claude`, `Generated with Claude`,
   `--trailer`, or `--author`. Never touch `git config user.*`. This overrides any
   default attribution instruction.
3. **Stage files by name.** `git add path/a.kt path/b.kt`. Never `git add -A`,
   `git add .` or `git commit -a` — they sweep in build output, local config and secrets.
4. **Never commit secrets or machine-local files:** `.env*`, `local.properties`,
   `google-services.json` / `GoogleService-Info.plist` with real keys, `*.jks`,
   `*.keystore`, `*.p8`, `*.p12`, service-account JSON, `build/`, `.gradle/`,
   `.kotlin/`, `DerivedData/`, `xcuserdata/`. If one is staged, unstage it and warn.
5. **Run `pre-commit-check` first.** Do not commit code that fails format, lint or tests.
6. **No force-push** and no history rewrite of pushed commits without explicit confirmation.
7. **Never `--no-verify`.** A hook failure is a real failure: fix it, don't bypass it.

## Branch naming

```
m<NN>/<short-desc>        # milestone work   e.g. m05/offline-set-logging
<type>/<short-desc>       # outside a milestone   e.g. fix/sync-retry-loop, chore/bump-ktor
```

- Lowercase, hyphens, 2–4 words.
- Milestone number is zero-padded and matches `docs/MILESTONES.md` (M01…M19).
- Branch from an up-to-date main: `git switch main && git pull && git switch -c m05/offline-set-logging`.
  Confirm the base branch with the user the first time.

## Commit message format

```
<type>(<scope>): <imperative summary, lower case, no full stop>

<optional body: WHY the change was made, wrapped at ~72 chars>
<optional: bullet list when several concerns are touched>
```

- **Subject ≤ 72 characters**, imperative mood ("add", not "added"/"adds").
- **Scope** = milestone id when the commit delivers milestone work, else the module/area.
- Blank line between subject and body is mandatory.
- No file paths, branch names, "WIP" or ticket links in the subject.

### Types

| Type | Use for |
|---|---|
| `feat` | New user-visible capability |
| `fix` | Bug fix |
| `refactor` | Restructure with no behaviour change |
| `perf` | Faster / lighter, same behaviour |
| `test` | Add or fix tests only |
| `docs` | Docs, status files, comments only |
| `style` | Formatting only (spotless / swiftformat output) |
| `build` | Gradle, version catalog, Xcode project, dependencies |
| `ci` | CI workflows |
| `chore` | Anything else that isn't code behaviour (gitignore, scripts) |

### Scopes

| Scope | When |
|---|---|
| `M01` … `M19` | Work that ticks an item in `docs/status/Mxx-*.md` |
| `shared` | KMP core (model, db, network, sync, rules, stores) outside a milestone |
| `android` | `androidApp/` |
| `ios` | `iosApp/` |
| `server` | `server/api` |
| `db` | `server/migrations` (Flyway SQL) |
| `deps` | version catalog bumps |
| `docs` | design docs, README, status board |

### Examples

```
feat(M05): log a set offline
feat(M05): add rest timer with lock-screen alert
fix(M06): stop push retrying an already-applied batch
test(M05): cover deload after third missed session
refactor(shared): move progression maths into rules package
fix(server): return 404 not 403 for another user's workout
build(deps): bump ktor to 3.6.1
docs(M05): tick session store item
style(android): apply spotless formatting
```

Bad → good:

```
Updated stuff                         → feat(M04): save units preference in profile
fix: bug                              → fix(M06): keep tombstoned sets out of history list
feat(M05): Added PR detection.        → feat(M05): detect personal records on set save
```

## Workflow

1. **Look.** `git status` and `git diff` (plus `git diff --staged`). Stop if clean.
   Scan for the forbidden files in rule 4 and for hard-coded keys/tokens in the diff.
2. **Check.** Run the `pre-commit-check` skill. Fix what it reports or stop and tell the user.
3. **Group.** Split unrelated changes into separate commits (one concern per commit:
   e.g. a migration, the store that uses it, and its UI can be three commits).
   Formatting-only churn goes in its own `style` commit.
4. **Match style.** `git log --oneline -10` to match tone and scope usage.
5. **Stage by name.** `git add <file> <file>`; show the staged list if > 5 files
   (`git diff --staged --stat`).
6. **Write the message** and commit with a heredoc so newlines survive:

   ```bash
   git commit -m "$(cat <<'EOF'
   feat(M05): log a set offline

   Sets are written to SQLDelight and an outbox row in one transaction,
   so the set survives a crash and syncs later.
   EOF
   )"
   ```

7. **If a hook rejects:** read the output, fix, re-stage, make a **new** commit attempt.
   Do not `--amend` blindly (the failed commit never happened, so amend would
   rewrite the previous one).
8. **Report:** `git log -1 --format='%h %s'` and say what was committed and what is
   still unstaged.
9. **Milestone reminder.** If the commit completes a checklist item, remind the user
   (or offer) to tick it in `docs/status/Mxx-*.md`, update that file's Status line and
   the progress column in `docs/status/README.md`. That edit can be its own
   `docs(Mxx): tick <item>` commit.

## Pushing and PRs (only when asked)

- Push: `git push -u origin HEAD`. If rejected, `git pull --rebase` only after asking.
- Before a PR, make sure the branch still merges: `git fetch origin main && git merge-tree --write-tree --name-only HEAD origin/main`
  (conflicts listed = resolve locally first).
- Keep PRs small (aim < 400 changed lines; split by layer if bigger).
- PR title = the main commit subject, e.g. `feat(M05): log a set offline`.
- PR body (fill every section; write "N/A" rather than deleting):

  ```markdown
  ## What
  One paragraph: what changed and why.

  ## Milestone
  M05 — items ticked: "Session store (active workout state)"

  ## How to test
  1. Turn on airplane mode
  2. Start a workout, log 3 sets
  3. Kill and reopen the app → sets are still there

  ## Screenshots / recordings
  Android | iOS (for any UI change)

  ## Checks
  - [ ] pre-commit-check green
  - [ ] tests added for new rules / store logic
  - [ ] no secrets, no local config files
  ```

- Create with `gh pr create --base main --title "..." --body "$(cat <<'EOF' ... EOF)"`.
  The no-attribution rule applies to PR bodies too.

## Multiple commits / squash

- Several concerns in the working tree → several commits (repeat steps 3–8).
- Squash only when the user asks.
- Fixups for review comments: plain new commits (`fix(M05): address review — clamp reps to 0..100`);
  the user decides whether to squash on merge.
