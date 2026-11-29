# M20 — Assistant & shortcuts

**Status:** ⚪ Not started · **Launch?** After · **Started:** — · **Done:** —

**Done when:** "How many workouts this week?" answers from Shortcuts on iOS, and the same AppFunction is callable via `adb shell cmd app_function` on Android.

See `../MILESTONES.md` and `../PRD-addendum-ai-routing.md` §5.

## Checklist

### Shared (KMP)
- [ ] Read APIs for assistant actions (week count, last sets of an exercise) on the existing stores/repositories

### Android
- [ ] `androidx.appfunctions` service: read functions, `startWorkout`, `logSets` (confirm step)
- [ ] Apply to Google's Connected Apps Platform preview; test via `adb shell cmd app_function`

### iOS
- [ ] App Intents + App Shortcuts + Spotlight entities: read intents, start workout, log sets (confirm step)

### Tests
- [ ] Intent/function unit tests; parser reuse from M12

## Learn (try `/explain <topic>`)
- App Intents & App Shortcuts
- Android AppFunctions

## Log
