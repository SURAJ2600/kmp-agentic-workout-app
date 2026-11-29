# Product Requirements (public summary)

> Planned design; implementation status is in `docs/status/`.
> This is a generic summary. Everything below describes intended behavior, not what is shipped today.

## 1. Product description

An intelligent workout logger for gym-goers. It combines a fast, offline-first workout
logger and an exercise library with an AI companion: a named, persona-driven coach that
remembers the user (goals, injuries, equipment, preferences), suggests today's session from
recent training history, and can log workouts from a typed or spoken message.

The problem it targets: beginners do not know what to train, and regular lifters lose track
of what they did and when. Generic plans ignore injuries, available equipment and recent sessions.

The apps use native UIs (SwiftUI on iOS, Jetpack Compose on Android) on a shared Kotlin
Multiplatform core that owns state and business rules.

## 2. Features (planned)

### 2.1 Accounts and sign-in
- Start as a guest with full logger access; no sign-up wall.
- Sign in with Apple, Google, or email and password (with verification and reset).
- Guest data carries over into the account when it is created.
- One account per email; sign-in methods that share an email link to the same account.
- Account is required only for cross-device sync and the AI companion.
- Age confirmation, acceptance of terms and privacy policy at account creation.

### 2.2 Onboarding and profile
- Short onboarding (about a minute): goal, experience, days per week and session length,
  training location (full gym, home dumbbells, bodyweight), injuries or areas to avoid,
  optional body stats.
- Answers seed both the rule-based suggestions and the companion's memory.
- Profile: units (kg/lb), body stats, training days, account management, companion settings.

### 2.3 Workout logging
- Sets, reps, weight and time per exercise; add, swap and reorder exercises.
- Active-session screen with set rows, tick to complete, and a live session bar.
- Automatic rest timer with sound and vibration, adjustable per exercise.
- Progression suggestions shown as ghost values from the last session; one tap to accept.
- Personal-record detection with a short celebration (respects reduced-motion settings).
- Workout summary and "repeat this workout".
- Estimated calories, always labeled as estimates.
- Later: user-built programs, supersets, RPE, plate calculator.

### 2.4 Exercise library
- Searchable library built from an openly licensed dataset, with images, primary and
  secondary muscles, and step-by-step instructions.
- Filters by body part, equipment, level and category.
- Exercise detail shows the user's recent sets and best set, and an injury caution when
  an exercise conflicts with remembered injuries.
- Content is curated through an internal admin panel (drafts reviewed before publishing).

### 2.5 Programs and plans
- Curated programs by split (Push, Pull, Legs, Upper, Lower, Full Body) with variants by
  location and level.
- Start a session from a program or from the suggested session for today.

### 2.6 Today dashboard and history
- Today card with the suggested session and one-tap start.
- Week stats: sessions versus target, volume, estimated calories, streak.
- Muscle-balance body map based on recent sets per muscle.
- History list with session detail.

### 2.7 Sync across devices
- Local database is the source of truth; changes sync in the background when online.
- Sign in on a new device to restore history, memory and settings.
- Conflict handling is deterministic and never silently drops logged sets.

### 2.8 AI companion chat with memory
- Chat with a companion that has a name, emoji avatar, persona and adjustable tone.
- The companion uses persona, profile, memories, the last week of workouts and the recent
  conversation. Replies stream in word by word.
- It works through a small set of server-side tools: search the exercise library, look up
  workout history, propose a workout, propose a log, save/update/forget a memory.
- It never invents exercises; recommendations come from the app's own exercise library.
- Plans are checked against injury memories; conflicts are flagged with alternatives.
- Rich cards in chat: workout plan card (start session), log confirm card (nothing is
  saved until the user confirms), memory-saved chip with undo.
- Memory: short, user-readable facts by category (injuries, goals, equipment,
  preferences, diet, other). Viewable, editable and deletable in Profile; duplicates are
  merged and short-lived facts expire.
- Users can report a companion reply for review.
- An AI gateway sits between the apps and model providers (model routing, usage limits,
  kill switches, usage logging).

### 2.9 Voice and photo
- Log by chat or voice: speech is transcribed on the device; simple phrases are
  understood locally, complex ones go to the companion; always a confirm step.
- Mic button in the active session to fill the next set.
- Gym photo: the companion identifies available equipment and remembers it.
- Later: assistant and shortcut integrations (iOS App Intents, Android AppFunctions).

### 2.10 Notifications
- Rest-timer alerts, including on the lock screen.
- Planned-day reminder, weekly check-in, comeback message after a gap.
- At most one proactive nudge per day, only on planned training days, in the companion's
  persona; per-category user controls.

### 2.11 Email
- Service emails: verify email, password reset, welcome, data export ready, account
  deletion confirmation.
- Admin tooling for templates, sending to a single user, preferences, unsubscribe,
  and a log with suppressions.

### 2.12 Privacy and data rights
- Data export (JSON) and account deletion from within the app, plus a public deletion page.
- Separate, explicit consent for using health details (injuries, conditions) in AI
  features; declining keeps the logger fully usable.
- Consent toggles for AI processing of health data and for analytics.
- Delete-all-memory control; privacy policy, terms and health disclaimer in-app.

### 2.13 Analytics, help and support
- Product analytics events and funnels, gated by user consent.
- In-app searchable help, editable from the admin panel.
- Contact support via email prefilled with app version and device.

### 2.14 Import and reports
- Import workout history from other apps' export files and a generic CSV template, with
  automatic exercise matching and a review screen for unmatched names.
- PDF progress reports generated on the device (works offline): summary, workout list,
  muscle balance, progression charts, consistency calendar. Private notes are excluded
  unless the user opts in.
- Later: automatic weekly report, CSV export.

### 2.15 Admin panel (internal web app)
- Manage exercises and programs, users, AI models and kill switches, AI usage log, help
  articles, email templates, flagged replies.
- Named staff accounts with two-factor sign-in and an audit log of every change.

## 3. Main user flows

**First launch**
1. See a few welcome screens.
2. Answer onboarding questions as a guest.
3. Land on Today and start logging immediately.

**Log a workout**
1. Tap Start workout (from the Today card, a program, or empty).
2. Add exercises; for each set, review the suggested target, enter weight and reps, tick to complete.
3. Rest timer starts automatically.
4. Finish and review the summary, including any personal records.

**Save progress and sync**
1. After the first completed workout, a prompt offers to create an account.
2. Sign in with Apple, Google or email; guest data moves into the account.
3. Data syncs to the cloud; signing in on another device restores it.

**Ask the companion for today's session**
1. Open the Companion tab and give consent for health details if prompted.
2. Create the companion (name, avatar, persona, tone).
3. Ask what to train; the companion replies with a plan card checked against injuries.
4. Tap the card to start the session.

**Log by chat or voice**
1. Type or speak, for example "bench 8 at 60".
2. A confirm card shows the parsed set; edit if needed.
3. Tap Save; nothing is stored before this.

**Manage memory**
1. See a "saved" chip in chat when the companion remembers something; tap to undo.
2. Review, edit or delete memories in Profile.

**Export or delete data**
1. Open Profile, then Privacy.
2. Request export (receive a link by email) or delete the account.

## 4. Screens and navigation

Four bottom tabs, with a persistent Start workout button (a live session bar while a session is active).

| Tab | Contents |
|-----|----------|
| Today | Today card, week stats, muscle balance, history |
| Workouts | Programs and Exercises segments; exercise detail |
| Companion | Chat with cards, companion setup, in-chat attachments |
| Profile | Account, units, companion settings, memory, import, privacy, help |

Other screens: welcome and onboarding, sign-in sheet, consent screen, active session,
workout summary, reports, settings sub-screens.

Design principles: gym-first ergonomics (large tap targets, thumb-reach actions, steppers
for numbers, high contrast), dark mode by default with a light theme, cards over text in
chat, and platform-native conventions (iOS tab bar and sheets; Material 3 navigation bar
and bottom sheets).

## 5. Non-functional requirements

**Platforms**
- Android (Jetpack Compose) and iOS (SwiftUI), each a native UI over a shared Kotlin
  Multiplatform core.
- Backend services and an internal admin web app support sync, AI, email and content.

**Offline-first**
- Everything except sign-in, sync and the companion works offline, including logging,
  history, library browsing and PDF reports.
- Offline changes are queued and synced when connectivity returns; tested in airplane mode.

**Performance**
- App opens in under 2 seconds on a mid-range Android phone.
- Logging a set responds instantly and takes a few seconds end to end.
- Companion replies stream so the user sees progress immediately.

**Privacy and GDPR approach**
- Design to the strictest common bar from the start.
- Health-related details are treated as sensitive: explicit consent, minimal collection,
  and user control (view, edit, export, delete).
- Account deletion removes user data within a defined period.
- Age gate at account creation.
- Analytics and AI processing are consent-gated; private notes stay out of reports by default.

**Security**
- Managed authentication provider; no custom password handling in the apps.
- Per-user rate limits and abuse checks on AI endpoints; server-side model keys only.
- Admin access limited to named staff with two-factor sign-in and an audit log.
- Least-privilege access to data; secrets never shipped in the apps.

**Accessibility**
- Text scales to the largest system sizes without clipping.
- Every control has a screen-reader label; the muscle map has a text alternative.
- Contrast of at least 4.5:1; color never carries meaning alone.
- Reduced-motion settings disable celebrations and heavy animation.

**Reliability**
- Logged data is never lost: local persistence first, durable sync, safe retries.
- AI features degrade gracefully (clear messages, kill switches) without affecting the logger.
- Automated tests cover offline logging, sync and core business rules.
