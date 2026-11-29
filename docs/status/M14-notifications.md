# M14 — Notifications & proactive coach

**Status:** ⚪ Not started · **Launch?** After · **Started:** — · **Done:** —

**Done when:** A comeback message arrives on a real phone.

See `../MILESTONES.md` for scope. Design detail: `../text/*.txt`.

## Checklist

### Backend / DB
- [ ] notification_settings, notification_log; FCM via Cloud Tasks `push` queue
- [ ] Proactive jobs: Monday check-in, planned-day nudge, comeback after 5 days, post-workout line
- [ ] Quiet hours 22–07, max 2/day

### Android
- [ ] Permission after first workout, settings screen, deep link to chat

### iOS
- [ ] Same (APNs via FCM)

## Learn (try `/explain <topic>`)
- FCM & APNs
- Scheduled jobs

## Log
