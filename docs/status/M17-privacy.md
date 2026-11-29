# M17 — Privacy & data rights

**Status:** 🟢 Done · **Launch?** Yes · **Started:** 2026-11-27 · **Done:** 2026-11-27

**Done when:** After deleting an account and running the job, no personal data remains; the export file downloads.

See `../MILESTONES.md` for scope. Design detail: `../text/*.txt`.

## Checklist

### Backend / DB
- [x] `POST /v1/me/export`, `DELETE /v1/me`, data_requests
- [x] `privacy` job: 30-day hard delete, anonymise append-only rows
- [x] Retention cleanup job
- [x] (M06) Purge anonymous (guest) users' server data (training rows, `applied_changes`, the user) inactive 30+ days: guest data is left on the server after "Add to account" / "Delete from this phone"
- [x] Withdrawing `health_ai` consent deletes stored health data (injuries, conditions, body stats, health memories) and blocks the AI companion until re-consented

### Android
- [x] Privacy & data screen: export, delete account, consent toggles

### iOS
- [x] Same

### Web / Admin
- [x] Working delete-account web page

## Learn (try `/explain <topic>`)
- GDPR basics
- Data retention

## Log
- 2026-11-27 — 🟡 In progress: built on branches m17/privacy + m17/client; see HANDOVER §0
- 2026-11-27 — 🟢 Done: reviewed (3 fixes), QA 13/13 + regression 23/23 + Done-when demo (0 rows left, Firebase user gone, ai_calls anonymised); full gate green. Evidence ~/Desktop/QA-findings/M17/
- 2026-11-27 — 🟢 Done: privacy & data rights: export, 30-day delete, retention, toggles, web delete page, reset companion
