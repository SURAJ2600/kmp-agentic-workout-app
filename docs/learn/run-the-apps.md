# Run everything by hand

How to start each part of YeahBuddy yourself — server, Android, iOS, web, admin. Run commands from the `yeahbuddy` folder.

## 0. Once per session: start the backend
Every app talks to the **local server**, so start it first.
```bash
./scripts/dev-up.sh          # Docker (Postgres, Firebase Auth emulator, Mailpit, Adminer) + API on :8080 + admin panel on :8090
curl localhost:8080/readyz   # → {"status":"ok",...,"db":"up"}  = ready
./scripts/dev-up.sh --stop   # stop the API + admin servers when done (Docker keeps running)
```
Needs **Docker Desktop running** (🐳 in the menu bar). Server log: `build/dev/server.log`.

| Service | URL | What it is |
|---|---|---|
| API server | http://localhost:8080 | what the apps call (`/v1/config`, `/healthz`, `/readyz`) |
| Admin panel | http://localhost:8090 | the admin web panel (M03): edit exercises and programs, Publish. Started by `dev-up.sh` |
| Worker service | http://localhost:8091 | background jobs — only `/healthz` today (start by hand) |
| Mailpit | http://localhost:8025 | inbox that catches every email sent locally |
| Firebase Auth emulator UI | http://localhost:4000 | see/create/delete fake sign-in users (Authentication tab) — see §6 |
| Postgres | localhost:5432 | database: `docker exec -it yeahbuddy-postgres-1 psql -U app_owner yeahbuddy` (queries: §6 and [server-and-database.md](server-and-database.md) "Look inside the database") |
| Adminer | http://localhost:8081 | browse the database tables in a browser |

Run a server by hand instead (for debugging; stop the one `dev-up.sh` started first, see §10): `./gradlew :server:api:run` · `./gradlew :server:admin:run` · `./gradlew :server:worker:run`

## 1. Android — from Android Studio
1. **Open:** start Android Studio (`~/Applications/Android Studio.app`; from a terminal: `open -a "$HOME/Applications/Android Studio.app" .` inside the repo) → *File → Open* → choose the **`yeahbuddy` folder** (the root, not `androidApp`). Wait for Gradle sync.
2. **Pick the build variant:** *View → Tool Windows → Build Variants* → set **`androidApp`** to **`devDebug`**.
   - `devDebug` = app id `app.yeahbuddy.dev`, talks to **your Mac** at `http://10.0.2.2:8080` (the emulator's name for your Mac).
   - `stagingDebug` / `prodRelease` point at placeholder cloud URLs (not real yet).
3. **Pick a device:** top toolbar → **Pixel8_API34** (or any emulator / your phone). To start the emulator from a terminal instead, use the full path (the `emulator` on your PATH is a broken shim): `~/Library/Android/sdk/emulator/emulator -avd Pixel8_API34 &`
4. **Run:** select the **`androidApp`** run configuration → ▶ **Run**.
5. A fresh install shows the welcome pages, then onboarding (§7), then the Today tab with **"Online"** and the server version (dev builds only). "Offline" = the server isn't running (step 0).

Same thing from the terminal: `./gradlew :androidApp:installDevDebug` (build + install the `devDebug` variant). Run the Android tests with `./gradlew :androidApp:testDevDebugUnitTest`.

Command-line alternative: `./scripts/run-android.sh` (boots `Pixel8_API34` if no device is connected, installs, opens the app).
**Real phone:** `10.0.2.2` only works in the emulator. For a USB phone run `adb reverse tcp:8080 tcp:8080` — then the phone's `localhost:8080` reaches your Mac (the dev build would need `localhost` instead of `10.0.2.2`; ask when you need it).

**Gotcha:** if the build says *"Java 25 / jlink"*, Android Studio changed the Gradle JDK — the repo pins Java 21 (`gradle/gradle-daemon-jvm.properties`); keep *Settings → Build Tools → Gradle → Gradle JDK* on a full JDK 21.

## 2. iOS — from Xcode
1. **Generate the project** (needed after cloning or after Swift files/`project.yml` change):
   ```bash
   cd iosApp && xcodegen generate && cd ..
   open iosApp/iosApp.xcodeproj
   ```
2. **Scheme:** top bar → **`iosApp`** (= Debug = dev: `app.yeahbuddy.dev` → `http://localhost:8080`). `iosApp-Staging` / `iosApp-Prod` point at placeholder URLs.
3. **Device:** **iPhone 17 Pro** simulator (any iOS 17+ simulator works; iOS 18+ shows the sidebar on iPad).
4. **Run:** ▶ (⌘R). The first build is slow — Xcode runs Gradle to compile the shared Kotlin into `Shared.framework`.
5. Today should show **"Online"** + server version (dev only).
6. **Tests:** ⌘U runs the Swift tests.

Command-line alternative: `./scripts/run-ios.sh`.
**Gotcha:** "Shared module not found" → run `xcodegen generate` again; build output goes to `iosApp/build.noindex` (delete it if disk gets low — it rebuilds).

## 3. Web (the website)
```bash
npx http-server web -p 4173 -e html -c-1     # serve the site
open http://localhost:4173                    # landing page; also /privacy /terms /support /delete-account
```
Tests: `cd e2e/web && npm test` (starts its own server).

## 4. Admin panel
Built in M03: Ktor + HTMX pages on `server/admin`, port **8090**. `./scripts/dev-up.sh` starts it; by hand: `./gradlew :server:admin:run`. Open http://localhost:8090 → **Continue with Google** opens the **Auth emulator** popup: pick or create any account. The first admin is the email in `ADMIN_BOOTSTRAP_EMAIL` (default `admin@yeahbuddy.local`). Edit an exercise or a program, press **Publish**, and phones pick it up with their next catalog sync. This is also where **you write the workout programs** (none are bundled in the app). The design is in `docs/design/admin.html`.

## 5. Everything at once (automated checks)
```bash
./scripts/lint.sh          # code style
./scripts/e2e.sh           # E2E for what changed (during milestones: Android only, dark only, + web/api)
./scripts/e2e.sh --both-phones --themes light,dark   # also iOS, both themes (the full pre-launch run)
./scripts/e2e.sh --all     # E2E for everything
```

## 6. Test sign-in by hand (M02): guest → Google, same user
Everything is local: the **Firebase Auth emulator** (Docker, port 9099) plays Firebase, and dev builds replace the real Google/Apple sheets with a small **"Emulator account"** dialog that makes a fake Google/Apple token. Same email = same fake Google account.

1. **Start the backend:** `./scripts/dev-up.sh` (step 0).
2. **Open the dev app** (Android `devDebug` or iOS `iosApp` scheme). Fresh install → the 3 welcome pages: **Get started** → **Continue** → **Get started** (or **Skip**). You are now a **guest** (Firebase "anonymous" user).
3. **Profile tab** → "Signed in as: Guest" and **User ID** (dev builds only). Note the first few letters.
4. Tap **Save your progress** → **Continue with Google** (or Apple).
5. The **Emulator account** dialog appears → type any email, e.g. `me@example.test` → **Continue**.
6. **One last step** screen: tick **I'm 16 or older** and **I agree to the Terms and Privacy Policy** (marketing is optional) → **Continue**. There's no Back on purpose — you can only finish or sign out.
7. **Profile** now shows your email, provider **Google**, and the **same User ID** as in step 3. That's the whole point: linking keeps the uid, so nothing has to move.
8. **Sign out** (Profile) → back to welcome → **I already have an account** → **Continue with Google** → same email → you're the same user again (lands on Today).
   - Signing out as a *guest* warns first: a guest can't come back, its workouts stay only on this phone.

**See the user in the emulator UI:** open http://localhost:4000 → **Authentication** tab. Each row is a fake Firebase user: the guest shows no provider; after step 5 the same row (same *User UID*) shows a Google icon and your email. You can also delete users there to start over.

**See the row in Postgres:**
```bash
docker compose -f infra/local/docker-compose.yml exec postgres psql -U app_owner yeahbuddy
```
```sql
-- newest users first: id = the Firebase User ID from the app
SELECT id, auth_provider, email, status, created_at FROM identity.users ORDER BY created_at DESC LIMIT 5;
-- the consents from "One last step" (insert-only: a change adds a new row)
SELECT user_id, kind, granted, policy_version, source, created_at FROM identity.consents ORDER BY created_at DESC LIMIT 10;
```
`\q` quits. Shortcut that does the same check as the E2E test: `e2e/mobile/scripts/assert-user.sh me@example.test google` (✅ = row exists with that uid and provider).

**Email instead of Google:** Save your progress → **Continue with email** → any email + password (8+ chars). The row's `email` stays empty for email/password accounts until the address is verified (we only store verified emails).

## 7. Onboarding by hand, and how to skip it (M04)

**What you see.** Fresh install → 3 welcome pages → **Get started** (you are a guest) → onboarding: Goal → Experience → Schedule (days per week, which days, minutes) → Location → **health consent** ("I'm 16 or older" box, then **I agree** or **Not now**) → Injuries (tap the body map) → Body stats (height, weight, age, sex) → Today. Finishing saves everything on the phone first (encrypted) and uploads it when it can, even if you started offline.

**Skip it.** Every question has a **Skip** button (top right) and the consent screen has **Not now**. Skipping all of them (6 taps) lands you on Today with an empty profile. "Not now" means no injuries or body-stats questions are asked. The Maestro helper `e2e/mobile/flows/subflows/finish_onboarding.yaml` does exactly this loop, and `subflows/start_guest.yaml` does welcome pages + Get started + skip.

**Start over.** Onboarding shows once per user. To see it again: uninstall the app, or on Android `adb shell pm clear app.yeahbuddy.dev` (wipes app data; you become a new guest). On iOS the Keychain survives an uninstall, but the app's first-run reset signs the old user out.

**Change it later.** Profile tab → Account (units, Appearance: System / Dark / Light), Body stats, Training days, Privacy and data (turning **AI use** off = withdrawal: the server wipes height, weight, birth year, sex and injuries).

## 8. Workouts by hand (M05)

**Seed a test program.** The app bundles no programs, so "Programs" says "No programs yet". To get one on your LOCAL server:
```bash
e2e/mobile/scripts/seed-test-program.sh          # publishes a "Pull" program (Gym + Home variants) as a new catalog version
e2e/mobile/scripts/seed-test-program.sh reset    # removes them again
```
This script is **git-ignored** (it lives in `.git/info/exclude`), so it exists only on your Mac. It writes to the local Docker Postgres through `docker exec yeahbuddy-postgres-1`. After running it, open the Workouts tab (the phone fetches the new program through catalog delta sync; the phone must be able to reach the local server).

**Log a workout.** Workouts tab → a program → **Start workout** (or the **+** for an empty workout). Tick **Complete set** → the rest panel rises. Collapse the session (Back or the arrow) → the **mini bar** shows above the tab bar on every tab. Airplane mode works: everything is written to the phone first.

**Check the rest notification (Android).**
```bash
e2e/mobile/scripts/assert-rest-notification.sh running   # the quiet countdown while a rest runs (channel rest_timer_running)
e2e/mobile/scripts/assert-rest-notification.sh alert     # the "Rest done" alert at 0:00 (channel rest_timer)
```
It reads `adb shell dumpsys notification` and prints the title and text, or exits 1 if it is not there. If nothing shows, allow notifications first: `adb shell pm grant app.yeahbuddy.dev android.permission.POST_NOTIFICATIONS` (the app asks by itself only after your first finished workout). To test the lock screen: start a 60 s rest, lock the emulator (`adb shell input keyevent 26`), wait. Android code behind it: [android-compose.md](android-compose.md) §9c.10. iOS has no adb; look at the banner in the simulator.

## 9. Check what the server stored (M04)

After onboarding on the emulator, note the **User ID** on the Profile tab (dev builds show it) and run:
```bash
e2e/mobile/scripts/assert-profile.sh <uid> full       # all answers, body stats, one injury memory, consent granted
e2e/mobile/scripts/assert-profile.sh <uid> declined   # answers only, no health data, health_ai "no"
e2e/mobile/scripts/assert-profile.sh <uid> wiped      # after Privacy and data > AI use off: body stats and injuries gone, history kept
```
It queries the local Postgres and prints every difference (exit 0 = matches). The SQL it uses is in [server-and-database.md](server-and-database.md) ("Look inside the database"). For the whole M04 path in one go: `e2e/mobile/scripts/onboarding-e2e.sh`.

## 10. The port 8080 rule: one API at a time

- Only **one** API can listen on :8080. If `dev-up.sh` already started it, `./gradlew :server:api:run` fails with "port in use" (or another copy keeps running without you noticing).
- **Stop the API before Gradle rebuilds `shared`** (`./gradlew :shared:...`, an Android build, a test run that touches shared). The running API loads `shared` classes from the build folder; rebuilding them underneath it makes it crash with strange errors.
- The usual order: `./scripts/dev-up.sh --stop` → build or test → `./scripts/dev-up.sh` again. Check with `curl localhost:8080/readyz`, and see what holds the port with `lsof -i :8080`.

## Troubleshooting
| Symptom | Fix |
|---|---|
| App shows "Offline" | `./scripts/dev-up.sh`, then Refresh |
| `dev-up.sh` hangs | Docker Desktop not running/responding → quit & reopen Docker |
| Port 8080 busy | stop the other API (`./scripts/dev-up.sh --stop`, or `lsof -i :8080` and kill it), see §10. (`PORT=8090` would move the API off the port the apps expect.) |
| API crashes right after a Gradle build | it was running while `shared` rebuilt: restart it (§10) |
| "No programs yet" | seed one (§8), then reopen Workouts |
| Disk full / builds fail strangely | delete `iosApp/build.noindex`, `*/build`; `df -h /` should show > 10 GB free |
| "Emulator account" dialog never appears / sign-in says network error | Auth emulator not running: `docker compose -f infra/local/docker-compose.yml ps` should list `firebase-auth` healthy; run `./scripts/dev-up.sh` |
| Server won't start: "FIREBASE_AUTH_EMULATOR_HOST is set but APP_ENV is …" | The emulator is only allowed locally: `export APP_ENV=local` (or use `./scripts/dev-up.sh`) |
| Emulator won't start from terminal | use `~/Library/Android/sdk/emulator/emulator -avd Pixel8_API34` (the PATH one is broken) |
