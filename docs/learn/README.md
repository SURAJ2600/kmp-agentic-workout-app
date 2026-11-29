# Learning handbook

Everything you need to understand — and rebuild by hand — how YeahBuddy is made.
**Easiest: open `handbook.html`** (double-click) — every guide on one page with a sidebar, in this order.

## Read in this order
| # | Guide | You'll understand |
|---|---|---|
| 0 | [how-it-all-works.md](how-it-all-works.md) | **The whole system in one guide:** how KMP, Android, iOS, server, admin and DB fit together; features traced end to end; system design; planned M06 sync; libraries; commands |
| 1 | [00-start-here.md](00-start-here.md) | What the app is, how the repo is organised, the full build-it-yourself path |
| 2 | [kmp-project-guide.md](kmp-project-guide.md) | How one Kotlin codebase feeds Android, iOS and the server |
| 3 | [02-server-side-simple.md](02-server-side-simple.md) | **The server side in 9 simple steps:** Ktor, Postgres, Docker, migrations, roles, tests, CI |
| 4 | [android-compose.md](android-compose.md) | The Android app: shared Store → ViewModel → Compose, theme, foldables |
| 5 | [ios-swiftui.md](ios-swiftui.md) | The iOS app from zero: Xcode, XcodeGen, the Kotlin framework, SwiftUI |
| 6 | [server-and-database.md](server-and-database.md) | Server details: plugins, connection pool, security, container image, cloud plan |
| 7 | [design-system.md](design-system.md) | How the design was made and how code uses the design tokens |
| 8 | [workflow-and-tools.md](workflow-and-tools.md) | How we work: milestones, skills, git, E2E, CI, night mode |

## Look things up
| Guide | Use it when |
|---|---|
| [run-the-apps.md](run-the-apps.md) | Starting the server, Android (Android Studio), iOS (Xcode), web and admin by hand; testing sign-in (guest → Google, emulator users, psql) |
| [catalog-sync-and-locks.md](catalog-sync-and-locks.md) | How the exercise catalog reaches the phone (snapshot, guests, images, ETag/304), why phone and server can't clash, and how Postgres locks work — with a 5-minute try-it |
| [consent-and-offline-queues.md](consent-and-offline-queues.md) | How health consent is enforced on the server, how the profile upload queue and workout outbox work (M04, M05) |
| [sync-across-devices.md](sync-across-devices.md) | How a workout logged offline reaches another phone (M06): outbox, cursor, tombstones, advisory lock, WorkManager and BGTaskScheduler |
| [ai-gateway.md](ai-gateway.md) | The AI gateway (M09): kill switches, routes and fallback, atomic spend guard, privacy rules, Koog vs OpenRouter, how to run it locally |
| [companion-chat.md](companion-chat.md) | The AI coach chat (M10): one turn end to end (SSE, tools, plan card), consent gate, safety, on-device summary, Android/iOS/server, try-it commands and a quiz |
| [companion-memory.md](companion-memory.md) | The coach's memory (M11): chips with Undo, Profile → Memory, one consent door, forgotten markers, injury and gear checks in code, the nightly tidy-up job, try-it commands and a quiz |
| [privacy.md](privacy.md) | Privacy and data rights (M17): data export, 30-day account deletion and the hard-delete job, retention, consent toggles, the web delete page, Reset companion, try-it commands and a quiz |
| [BUILD-JOURNAL.md](BUILD-JOURNAL.md) | You want the story of what was built, step by step, with commands and gotchas |
| [mac-setup.md](mac-setup.md) | Installing or checking a tool on your Mac |
| [book-notes-practical-kmp.md](book-notes-practical-kmp.md) | Comparing our choices with the *Practical Kotlin Multiplatform* book |

Rebuild the HTML after editing any guide: `python3 docs/learn/build-handbook.py`.
