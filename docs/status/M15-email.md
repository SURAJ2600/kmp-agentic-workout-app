# M15 — Email

**Status:** ⚪ Not started · **Launch?** Yes (service emails) · **Started:** — · **Done:** —

**Done when:** A password-reset email lands in a Gmail inbox, and unsubscribe works.

See `../MILESTONES.md` for scope. Design detail: `../text/*.txt`.

## Checklist

### Backend / DB
- [ ] V011 messaging tables; Resend client behind an interface; outbox + Cloud Task
- [ ] Verification + password reset (Firebase Admin links)
- [ ] Preferences, unsubscribe, `/webhooks/email` + suppressions

### DevOps
- [ ] `notify.` and `news.` subdomains, SPF / DKIM / DMARC

### Web / Admin
- [ ] Waitlist (Turnstile + double opt-in), unsubscribe page
- [ ] Admin: templates, send to one user, campaigns, log

### Android
- [ ] Email preferences, verify email flow

### iOS
- [ ] Same

## Learn (try `/explain <topic>`)
- Email deliverability
- Transactional outbox pattern
- Resend

## Log
