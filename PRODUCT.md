# Product
<!-- impeccable:product-schema 1 -->

Source: the owner's own PRD and System Design (`docs/text/1-PRD.txt`, `docs/text/2-System-Design.txt`). Name not chosen yet (code name "yeahbuddy").

## Platform
adaptive

## Users
- **Beginner** (0–12 months lifting, 20–35): doesn't know what to do today; wants guidance and safety.
- **Regular lifter** (1+ years, runs PPL): logs fast between sets, wants history and progression; likely free, spreads the app.
- **Returner** (lapsed, back after injury): wants a plan that works around the injury.
Out of scope: coaches, periodised athletes, medical rehab.

## Product Purpose
A workout logger and exercise library, plus an AI companion that remembers the user (injuries, equipment, goals, last 7 days of training) and suggests today's session. Success: workouts logged per active user per week (north star). [Targets removed from the public copy: business plan]

## Positioning
[Section removed from the public copy: business plan]

## Operating Context
- Used mid-workout in a gym: phone on a bench, sweaty hands, bright or harsh lighting, 60–90s rests. Logging a set must take under 3 seconds with one thumb.
- Also used at home or with bodyweight only (programs come in Gym / Home dumbbells / Bodyweight variants).
- The companion has a persona (Coach, Hype friend, Calm mentor, Drill sergeant), a name and an emoji the user picks; it appears on the Today card, in pushes and in chat.
- Navigation: 4 tabs — Today, Workouts, Companion, Profile; a global "Start workout" action; the active session is a full-screen sheet that collapses to a mini bar.

## Capabilities and Constraints
- Native UIs on shared logic: SwiftUI (iOS 17+) and Jetpack Compose + Material 3 (Android 8+), Kotlin Multiplatform core. Follow each platform's conventions (iOS tab bar and sheets; Material navigation bar and bottom sheets).
- Adaptive: must feel native on phones, Android foldables (incl. tabletop/book postures, tri-folds) and iPhone Duo (closed, closed-landscape, open, Split View). Layout decided by available window width, never device model or orientation. See `docs/design/tokens.json` › layout.
- **Privacy (GDPR, strictest bar, global launch):** injuries/conditions/body stats are special-category health data — never stored or sent to the AI without a current explicit, separate `health_ai` consent; analytics/ad SDKs start only after consent; Terms + Privacy acceptance and marketing opt-in recorded insert-only with policy version; consent can be withdrawn in Profile → Privacy. Not legal advice — lawyer review before launch (M19).
- Offline-first logging; companion, sync, sign-in and purchases need network.
- Exercise library: 873 exercises from free-exercise-db with static images (no video in V1).
- Companion answers render as tappable cards (workout plan card, log confirm card, memory-saved chip with Undo), not paragraphs. Daily AI credits are shown as "N credits left today" (amount: [redacted: business detail]).
- Subscription plans and pricing: [redacted: business detail]. Logging is free forever.
- English only at launch.

## Brand Commitments
- Dark (night blue) is the brand look: website, store screenshots, marketing. The app **follows the phone's system appearance by default** (dark or light), with an override in Profile → Appearance (System / Dark / Light). Reason: light text is easier to read in bright gyms and for people with astigmatism; see `docs/design/research-notes.md`.
- One strong accent colour reserved for "start" and "complete" actions.
- Gym-first ergonomics: tap targets ≥ 48pt, primary actions in thumb reach, steppers for weight and reps, high contrast for bright gym lighting.
- "The companion has a face": its emoji and name are visible to free users too.
- Safety copy says "training support", never medical claims.

## Evidence on Hand
- Exercise data and images: free-exercise-db (Unlicense). No logo, photography, testimonials, or user data exist yet — don't fabricate them.

## Product Principles
1. Logging is sacred: fast, offline, never blocked by a paywall.
2. The coach earns trust by remembering correctly and letting the user edit or undo any memory.
3. Safety before motivation: injuries change the plan, and the app says when to see a professional.
4. Native feel, shared logic.

## Accessibility & Inclusion
Text scales to the largest system sizes without clipping; every control has a screen-reader label; the muscle map has a text alternative; text contrast ≥ 4.5:1; colour never carries meaning alone; reduced-motion turns off celebrations.
