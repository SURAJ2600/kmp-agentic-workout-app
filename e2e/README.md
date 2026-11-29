# E2E tests

Run from the repo root:

```sh
./scripts/e2e.sh               # only the suites the change touches (.claude/skills/e2e/scope.sh vs main)
./scripts/e2e.sh --all         # ios + android + web + api
./scripts/e2e.sh --only ios,web
./scripts/e2e.sh --base HEAD~1 # scope against another base
./scripts/e2e.sh --regression  # every Maestro flow (once, right before merge); default --changed = the flows for what changed
./scripts/e2e.sh --flows smoke_shell,workout_offline_progression   # just these flows
```

| Suite | What runs | Needs |
|---|---|---|
| `ios` | the picked flows in `mobile/flows/` (`--changed` / `--regression`) on the "iPhone 17 Pro" simulator, per `--themes` (default dark) | local stack, Xcode, Maestro |
| `android` | the same flows on the `Pixel8_API34` emulator (animations off during the run) | local stack, Android SDK, Maestro |
| `web` | Playwright in `web/` (desktop + mobile projects) against the static site on :4173 | Node |
| `api` | `/healthz` 200 + version, `/readyz` 200 + `db: up`, `/v1/config` 200 + `X-Server-Version` | local stack, `jq` |

`ios`, `android` and `api` start the local stack first (`scripts/dev-up.sh`). The apps are built and installed
one after the other (`scripts/run-ios.sh` / `run-android.sh --no-launch`), then Maestro runs on both devices
in parallel. Flows target the **dev** app (`app.yeahbuddy.dev`, the build pointed at the local server).

Each run is saved to `e2e/artifacts/<timestamp>/` (git-ignored):

```
summary.txt                ✅/❌ per case (the script exits non-zero if any case failed)
dev-up.log
ios/{build.log, light/, dark/}      Maestro logs, screenshots and debug output per theme
android/{build.log, light/, dark/}
screens/<platform>-<theme>-<name>.png   flat copies of every takeScreenshot, for the design check
design/<screen-id>.png     design frames of the platforms that ran (s-today, s-light-today / s-android-today, s-ad-today)
web/{playwright.log, report/, test-results/}
api/                       the health and config responses
```

## Mobile (Maestro)

- `mobile/flows/subflows/test_setup.yaml`: the dev-only start shortcut (guest with onboarding done; optional units,
  health consent, short rests) used by every flow except `onboarding_*`, `auth_*` and `workout_program_pr_resume`. See the e2e skill.
- `mobile/flows/smoke_shell.yaml`: guest with onboarding done (test_setup) → Today, waits for the server version from
  the local server, then opens all four tabs, tapping each by its label (iOS tab-bar buttons ignore accessibility
  identifiers). Companion is locked for a guest, so it shows the save-progress sheet.
- `mobile/flows/auth_*.yaml` (M02, three flows): `auth_welcome` (welcome pages), `auth_guest_link_google` (guest →
  Google, through "One last step", same user id) and `auth_email_and_sign_out` (guest's locked Companion and sign-out
  warning → email account through "One last step", same user id → sign out → sign back in). Google uses the dev-only
  "Emulator account" dialog (Apple is the same code path, covered by unit tests).
  Shared steps are in `mobile/flows/subflows/`. Each run makes new emulator accounts
  (`e2e-<provider>-<RUN_ID>@example.test`; `e2e.sh` passes `-e RUN_ID=…`).
- `mobile/scripts/assert-user.sh <uid|email> <provider>`: checks Postgres has `identity.users` with that id
  and `auth_provider` (an email is looked up in the Auth emulator). `e2e.sh` runs it after each platform/theme.
- One flow by hand: `maestro --device <udid or serial> test e2e/mobile/flows/smoke_shell.yaml`
  (another build: `-e APP_ID=app.yeahbuddy.staging`).
- Test ids come from `shared/.../testing/TestIds.kt` (Android `testTag`, iOS `accessibilityIdentifier`).

## Web (Playwright)

```sh
cd e2e/web && npm ci && npx playwright install chromium   # once
npm test
```

Full guide: `.claude/skills/e2e/SKILL.md`.
