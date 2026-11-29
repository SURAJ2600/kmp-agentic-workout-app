# M12 — Log by chat & voice

**Status:** ⚪ Not started · **Launch?** After · **Started:** — · **Done:** —

**Done when:** Saying "bench 3 by 8 at 60" → confirm → it appears in history.

See `../MILESTONES.md` for scope. Design detail: `../text/*.txt`.

## Checklist

### Backend / DB
- [ ] `propose_log` tool, `/cards/{id}/confirm` and `/dismiss`, server-written workout → sync pull

### Shared (KMP)
- [ ] Voice text parser in rules
- [ ] Routing (PRD addendum §3): on-device parse first → rules parser → cloud `propose_log`; on-device intent check before cloud chat calls; parser eval set on both platforms

### Android
- [ ] Log confirm card, mic button (SpeechRecognizer), "Ask coach" on exercise

### iOS
- [ ] Same with Speech framework

## Learn (try `/explain <topic>`)
- On-device speech recognition
- Server-written data reaching the phone via sync

## Log
