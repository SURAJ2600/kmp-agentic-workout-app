# Mac setup — every tool, what it is, how we use it

Start at [00-start-here.md](00-start-here.md) if you haven't. This guide lists every tool this project
uses on the Mac, in the order you'd install them on a fresh machine. For each one: **what it is**,
**install**, **how this project uses it**, **check it works**, and an **Android analogy** where one helps.

Versions in the "This Mac" column were read on 2026-11-16 with the check commands below.

## Summary table

| Tool | Needed for | This Mac | Check |
|---|---|---|---|
| Homebrew | installing almost everything else | 7.0.13 | `brew --version` |
| git | version control | 2.45.1 | `git --version` |
| GitHub CLI `gh` | repos, PRs from the terminal | 2.73.0 | `gh --version` |
| JDK 17 | runs Gradle | Oracle 17.0.10 | `java -version` |
| JDK 21 | compiles/runs the server (`jvmToolchain(21)`) | Corretto 21.0.6 | `/usr/libexec/java_home -V` |
| Android Studio + SDK | Android app, emulator | SDK at `~/Library/Android/sdk`; emulator 37.1.11; adb 1.0.41 | `adb --version` |
| Xcode + command-line tools | iOS app, simulators | Xcode 26.1.1 (17B100); runtimes iOS 17.4 → 26.1 | `xcodebuild -version` |
| XcodeGen | `project.yml` → `.xcodeproj` | 2.45.3 | `xcodegen --version` |
| Docker Desktop | Postgres, Mailpit, Testcontainers, Jib image | Docker 28.0.4, Compose v2.34.0 | `docker --version` |
| Node + npm (via nvm) | Playwright | Node v24.22.1, npm 11.19.1, nvm 0.40.4 | `node -v` |
| Maestro | mobile E2E | 2.11.0 | `maestro --version` |
| Playwright | web E2E, design screenshots | `@playwright/test` ^1.65.1 (in `e2e/web/package.json`) | `npx playwright --version` |
| Python 3 | helper scripts in `.claude/skills/*/*.py` | 3.13.12 | `python3 --version` |
| jq | read JSON in the terminal | jq-1.7.1-apple | `jq --version` |
| Google Chrome | headless screenshots / PDF | installed in `/Applications` | see below |
| Claude Code | the AI assistant (optional for manual work) | 2.1.287 | `claude --version` |

---

## 1. Homebrew — the Mac's package manager

- **What:** installs command-line tools and apps with one command. **Android analogy:** like the SDK
  Manager, but for the whole Mac.
- **Install:**
  ```sh
  /bin/bash -c "$(curl -fsSL https://raw.githubusercontent.com/Homebrew/install/HEAD/install.sh)"   # official installer
  ```
- **Use here:** `brew install xcodegen jq gh`, Maestro, Gradle (only to make the wrapper).
- **Check:** `brew --version` → `Homebrew 7.0.13`. `brew doctor` lists problems if something is off.

## 2. git, GitHub CLI and SSH keys

- **What:** `git` tracks changes; `gh` talks to GitHub (create repos, open PRs); an **SSH key** is a
  key pair that proves to GitHub it's you, so you never type a password.
- **Install:**
  ```sh
  xcode-select --install          # git comes with Apple's command-line tools
  brew install gh                 # GitHub CLI
  ssh-keygen -t ed25519 -C "<your-email>"   # make a new key (press Enter for the default path)
  gh auth login                   # sign in to GitHub; choose SSH and let it upload your public key
  ```
- **Use here:** the remote is `git@github.com:<your-github-user>/yeahbuddy.git` (an SSH URL). The repo's author
  email is set **locally**: `git config user.email <your-email>`.
- **Check:**
  ```sh
  ssh -T git@github.com           # "Hi <your-github-user>! You've successfully authenticated…"
  gh auth status                  # shows which account gh is logged into
  git config user.email           # run inside the repo: must print <your-email>
  ```

> **Gotcha:** this Mac's existing key is `~/.ssh/id_rsa`. If you use several GitHub accounts (work and
> personal), the key decides which account you are. If `ssh -T` greets the wrong user, add a `Host` entry
> in `~/.ssh/config` pointing at the right key.

## 3. JDK 17 and JDK 21

- **What:** the Java Development Kit runs Gradle and compiles JVM code.
- **Why two:** Gradle itself and the Android/shared code target Java 17 (`JvmTarget.JVM_17`,
  `JavaVersion.VERSION_17`). The server asks for **JDK 21** with `kotlin { jvmToolchain(21) }` in
  `server/api/build.gradle.kts`, and its container uses `eclipse-temurin:21-jre`.
- **The foojay resolver:** `settings.gradle.kts` applies `org.gradle.toolchains.foojay-resolver-convention`.
  If Gradle can't find a JDK 21 on the Mac, it **downloads one automatically** into `~/.gradle/jdks`.
  So you only *must* install JDK 17.
- **Install:**
  ```sh
  brew install --cask temurin@17        # a free JDK 17
  brew install --cask temurin@21        # optional: foojay would download one anyway
  ```
- **Check:**
  ```sh
  java -version                         # the JDK your shell (and Gradle) uses → 17.0.10 here
  /usr/libexec/java_home -V             # every JDK on the Mac → 21.0.6, 17.0.10, 11.0.16 here
  ./gradlew -q javaToolchains           # what Gradle sees (run in the repo)
  ```
- **Android analogy:** like Android Studio's "Gradle JDK" setting, but per module.

## 4. Android Studio, SDK, emulator, adb

- **What:** the IDE, the Android SDK (compile SDK 37, min SDK 26 from `libs.versions.toml`), the
  emulator, and `adb` (talks to devices). You know these well.
- **Install:** download Android Studio, run it once, accept the SDK licences. The SDK lands in
  `~/Library/Android/sdk`. Opening the repo writes `local.properties` with `sdk.dir=…` (git-ignored).
- **Put the tools on your PATH** (in `~/.zprofile`):
  ```sh
  export ANDROID_HOME="$HOME/Library/Android/sdk"
  export PATH="$ANDROID_HOME/emulator:$ANDROID_HOME/platform-tools:$PATH"   # emulator FIRST
  ```
- **Use here:**
  ```sh
  emulator -list-avds                       # list virtual devices → Pixel8_API34 on this Mac
  emulator -avd Pixel8_API34 &              # start it in the background
  adb devices                               # confirm it's connected
  ./gradlew :androidApp:installDebug        # install the debug app
  adb exec-out screencap -p > shot.png      # take a screenshot (used by the design check)
  adb logcat | grep -i yeahbuddy            # read app logs
  ```
- **Networking:** the emulator reaches your Mac's `localhost` at **`10.0.2.2`**, which is why
  `androidApp/build.gradle.kts` sets `API_BASE_URL = "http://10.0.2.2:8080/"`.

> **Gotcha (real, on this Mac):** `which emulator` currently finds `~/Library/Android/sdk/tools/emulator`,
> the old, deprecated copy, and it fails with "Qt library not found". The working one is
> `~/Library/Android/sdk/emulator/emulator` (version 37.1.11). Put `$ANDROID_HOME/emulator` **before**
> `$ANDROID_HOME/tools` in `PATH`, or call it by its full path.

## 5. Xcode, command-line tools and simulators

- **What:** Apple's IDE and compilers. The **iOS Simulator** is the iOS emulator — but it runs native
  Mac code (no CPU emulation), so it is fast. **Android analogy:** Xcode ≈ Android Studio,
  Simulator ≈ AVD, `xcrun simctl` ≈ `adb` + `emulator`.
- **Install:** Xcode from the App Store (or developer.apple.com), then:
  ```sh
  sudo xcode-select -s /Applications/Xcode.app/Contents/Developer   # use the full Xcode, not just CLT
  sudo xcodebuild -license accept                                    # accept the licence once
  xcodebuild -downloadPlatform iOS                                   # download the iOS simulator runtime
  ```
- **Use here:**
  ```sh
  xcrun simctl list devices available            # every simulator + its UDID
  xcrun simctl boot <udid>                       # start one (headless)
  open -a Simulator                              # show the Simulator window
  xcrun simctl install booted iosApp/build.noindex/Build/Products/Debug-iphonesimulator/YeahBuddy.app   # install the build
  xcrun simctl launch booted app.yeahbuddy       # launch by bundle id
  xcrun simctl io booted screenshot shot.png     # screenshot (design check)
  xcrun simctl io booted recordVideo run.mp4     # record video; Ctrl+C to stop
  ```
- **Check:** `xcodebuild -version` → `Xcode 26.1.1`. `xcrun simctl list runtimes` → iOS 17.4 … 26.1 here.
- **Networking:** the Simulator shares the Mac's network, so `http://localhost:8080/` works
  (`iosApp/Config.xcconfig`).

> **Gotcha:** `shared/` builds only `iosArm64` and `iosSimulatorArm64`, so the simulator works on Apple
> Silicon only, and `project.yml` excludes `x86_64` for simulator builds.

## 6. XcodeGen

- **What:** turns a short YAML file (`iosApp/project.yml`) into `iosApp.xcodeproj`. The `.xcodeproj` is
  a huge generated file that causes merge conflicts, so we don't commit it.
  **Android analogy:** `project.yml` is like `build.gradle.kts` for Xcode.
- **Install:** `brew install xcodegen`
- **Use here:**
  ```sh
  cd iosApp && xcodegen generate      # regenerate after editing project.yml OR adding a Swift file
  open iosApp.xcodeproj               # open in Xcode
  ```
- **Check:** `xcodegen --version` → `Version: 2.45.3`.

## 7. Docker Desktop

- **What:** runs **containers**: small isolated Linux machines started from an **image** (a frozen
  template). A **volume** is a disk that survives when the container is removed. **Docker Compose** starts
  several containers described in one YAML file. **Android analogy:** an image is like an AVD system
  image; a container is a running emulator; a volume is its user-data partition.
- **Install:** `brew install --cask docker`, then open Docker.app once (the whale icon must be in the menu bar).
- **Use here:** `infra/local/docker-compose.yml` (Postgres 16 + pgvector, Mailpit); Testcontainers in
  `DatabaseIT.kt`; Jib's `jibDockerBuild`.
  ```sh
  docker compose -f infra/local/docker-compose.yml up -d postgres          # start Postgres in the background
  docker compose -f infra/local/docker-compose.yml ps                      # status of this project's containers
  docker compose -f infra/local/docker-compose.yml logs -f postgres        # follow Postgres logs
  docker compose -f infra/local/docker-compose.yml exec postgres psql -U yeahbuddy   # open a SQL prompt
  docker compose -f infra/local/docker-compose.yml down                    # stop + remove containers, KEEP data
  docker compose -f infra/local/docker-compose.yml down -v                 # also delete the pgdata volume (fresh DB)
  docker ps                                                                # every running container on the Mac
  docker volume ls                                                         # volumes → yeahbuddy_pgdata
  ```
- **Check:** `docker --version` → `28.0.4`; `docker compose version` → `v2.34.0-desktop.1`; `docker ps` answers.

> **Gotcha:** only one program can use a port. This Mac also runs other projects' Postgres containers
> (on 5435, 5436, 54322) and another Mailpit on 8026. YeahBuddy's Postgres uses **5432**. If 5432 is ever
> taken, set `POSTGRES_PORT=5433` in `infra/local/.env` and `DATABASE_URL=jdbc:postgresql://localhost:5433/yeahbuddy`.
> Find the culprit with `docker ps --format '{{.Names}} {{.Ports}}'` or `lsof -i :5432`.

## 8. Mailpit

- **What:** a fake email server. Anything the app sends by SMTP to `localhost:1025` lands in a web inbox
  at **http://localhost:8025** instead of a real person. Defined in `infra/local/docker-compose.yml`.
- **Use here:** not used by code yet (email is **planned (M15)**), but it's ready:
  ```sh
  docker compose -f infra/local/docker-compose.yml up -d mailpit    # start it
  open http://localhost:8025                                        # the inbox
  ```

## 9. Node, nvm, npm, npx

- **What:** Node runs JavaScript outside the browser. **nvm** switches Node versions, **npm** installs
  packages (like Gradle dependencies), **npx** runs a package's command without installing it globally.
- **Install:**
  ```sh
  curl -o- https://raw.githubusercontent.com/nvm-sh/nvm/v0.40.4/install.sh | bash   # install nvm
  nvm install --lts                     # install the latest LTS Node
  ```
- **Use here:** only for `e2e/web` (Playwright, `http-server`, TypeScript — see `package.json`).
- **Check:** `node -v` → `v24.22.1`, `npm -v` → `11.19.1`.

## 10. Maestro — mobile E2E

- **What:** drives the real Android or iOS app from a YAML "flow": tap, type, assert text is visible.
  **Android analogy:** Espresso/UI Automator, but one flow file works on both platforms and needs no code
  in the app.
- **Install:** `brew tap mobile-dev-inc/tap && brew install maestro` (needs Java 17+).
- **Use here:** `e2e/mobile/flows/smoke_today.yaml` (appId `app.yeahbuddy`).
  ```sh
  cd e2e/mobile && maestro test flows/smoke_today.yaml      # run one flow on the running device
  maestro test --include-tags smoke flows/                  # run every flow tagged smoke
  maestro --udid <id> test flows/smoke_today.yaml           # pick a device (list: maestro list-devices)
  maestro studio                                            # browser UI to inspect elements and try commands
  maestro hierarchy                                         # print what Maestro "sees" on screen
  maestro record flows/smoke_today.yaml e2e/mobile/artifacts/today.mp4   # render a video of the run
  ```
- **Check:** `maestro --version` → `2.11.0`.

## 11. Playwright — web E2E and design screenshots

- **What:** drives a real browser (Chromium) from TypeScript tests. **Android analogy:** Espresso for web pages.
- **Install (once, inside the repo):**
  ```sh
  cd e2e/web
  npm install                         # installs @playwright/test, http-server, typescript
  npx playwright install chromium     # downloads the browser Playwright controls
  ```
- **Use here:**
  ```sh
  npx playwright test                 # = npm test; serves ../../web on :4173 and runs desktop + "Pixel 7" projects
  npx playwright test --ui            # interactive debug UI
  npm run report                      # open the HTML report
  node scripts/design-shot.mjs s-today ../mobile/artifacts/s-today-design.png              # design frame → PNG (dark)
  node scripts/design-shot.mjs s-today out-light.png --theme light                         # light theme
  ```
  `design-shot.mjs` opens `docs/design/design-system.html`, finds `#<screen-id> .phone` and screenshots it
  at 3× scale, so you can compare it with a simulator screenshot.

## 12. Python 3

- **What:** scripting language. macOS includes `python3` with the command-line tools.
- **Use here:** project helper scripts, e.g.
  ```sh
  python3 .claude/skills/milestone-status/status.py show    # milestone board
  ```
  (`.claude/skills/night-mode/night.py` is the other one; it serves Claude's night mode.)
- **Check:** `python3 --version` → `3.13.12`.

## 13. jq

- **What:** pretty-prints and filters JSON in the terminal.
- **Install:** already on this Mac (`jq-1.7.1-apple`); otherwise `brew install jq`.
- **Use here:**
  ```sh
  curl -s localhost:8080/v1/config | jq                    # pretty-print the config
  curl -s localhost:8080/v1/config | jq .minAppVersion     # pick one field
  ```

## 14. Google Chrome (headless)

- **What:** Chrome can run with no window ("headless") to screenshot or print a page. Handy for the
  design docs in `docs/design/*.html`.
  ```sh
  CHROME="/Applications/Google Chrome.app/Contents/MacOS/Google Chrome"
  "$CHROME" --headless=new --screenshot=landing.png --window-size=1440,1000 "file://$PWD/web/index.html"   # PNG of a page
  "$CHROME" --headless=new --print-to-pdf=design.pdf "file://$PWD/docs/design/design-system.html"        # page → PDF
  ```
  (`docs/design/design-system.pdf` and `admin.pdf` are PDFs of the HTML design docs.)

## 15. Small built-in macOS commands

| Command | What it does | Example |
|---|---|---|
| `caffeinate` | keeps the Mac awake while a command or process runs | `caffeinate -dimsu -w <pid> &` (used by Claude's night mode, `.claude/skills/night-mode/SKILL.md`) |
| `sips` | image info / resize | `sips -g pixelWidth -g pixelHeight shot.png` (check a screenshot's size) |
| `open` | opens a file, folder, app or URL like a double-click | `open iosApp/iosApp.xcodeproj`, `open http://localhost:8025`, `open .` |
| `lsof` | who uses a port | `lsof -i :8080` |
| `xcode-select` | which Xcode the terminal uses | `xcode-select -p` |

## 16. Claude Code (optional for manual work)

- **What:** the AI coding assistant in the terminal. You don't need it to rebuild the project by hand,
  but the repo is set up for it.
- **Project setup:** `.claude/settings.json` enables three plugins — **impeccable** (design critique),
  **frontend-design**, **figma** — and sets `DO_NOT_TRACK=1`. Project skills live in `.claude/skills/`
  (index: `.claude/skills/README.md`). Your status line is `~/.claude/statusline.sh`.
- **Check:** `claude --version` → `2.1.287`. Use `/cost` to see session usage.

---

## Mac features that make this easier

| Feature | How | Why it helps here |
|---|---|---|
| Spotlight | ⌘Space, type "Simulator", "Docker", "Console" | open apps without Finder |
| Several simulators at once | boot two UDIDs, then `open -a Simulator` | test iPhone + iPad side by side (adaptive layouts) |
| Xcode Devices window | Xcode → Window → Devices and Simulators (⇧⌘2) | manage simulators, see real-device logs and installed apps |
| Console.app | Spotlight → Console; pick the device/simulator | iOS logs (the `logcat` of Apple) |
| Activity Monitor | Spotlight → Activity Monitor → Memory | watch Gradle/Kotlin daemons (`java`) — `gradle.properties` gives Gradle up to 4 GB (`-Xmx4g`) |
| `./gradlew --stop` | in the repo | kill Gradle daemons when memory is tight |
| `open` command | `open .` | Finder at the current folder |
| Hidden files in Finder | ⌘⇧. (Command-Shift-period) | see `.gitignore`, `.claude/`, `.env` |
| Keychain Access | Spotlight → Keychain Access | stores the SSH key passphrase (`ssh-add --apple-use-keychain ~/.ssh/id_ed25519`) and, later, iOS signing certificates |

---

## Verify my machine (one shot)

Paste this into Terminal from the repo root. Every line should print a version or a success line.

```sh
brew --version | head -1                              # Homebrew
git --version && gh --version | head -1               # git + GitHub CLI
ssh -T git@github.com 2>&1 | head -1                  # SSH to GitHub ("Hi <your-github-user>!")
git config user.email                                 # must be <your-email> in this repo
java -version 2>&1 | head -1                          # JDK for Gradle (17)
/usr/libexec/java_home -V 2>&1 | grep -E '17|21'      # JDK 17 and 21 present
"$ANDROID_HOME/emulator/emulator" -list-avds          # Android virtual devices
adb --version | head -1                               # adb
xcodebuild -version | head -1                         # Xcode
xcrun simctl list runtimes | tail -3                  # iOS simulator runtimes
xcodegen --version                                    # XcodeGen
docker --version && docker compose version            # Docker + Compose
docker ps > /dev/null && echo "docker daemon OK"      # Docker Desktop is running
node -v && npm -v                                     # Node + npm
maestro --version                                     # Maestro
python3 --version && jq --version                     # Python + jq
./gradlew --version | grep -E 'Gradle|Launcher'       # Gradle wrapper (9.9.1) and its JVM
```

## Check yourself

1. You only installed JDK 17, yet `./gradlew :server:api:run` works with `jvmToolchain(21)`. What made that possible?
2. The Android emulator can't reach `http://localhost:8080`. What address should it use, and why does the iOS Simulator not have this problem?
3. `emulator -list-avds` fails with "Qt library not found". What's wrong and how do you fix it?
4. What's the difference between `docker compose down` and `docker compose down -v`?
5. You added `Foo.swift` and Xcode doesn't see it. Which tool do you run?
6. Which command shows you what Maestro "sees" before you write a selector?
