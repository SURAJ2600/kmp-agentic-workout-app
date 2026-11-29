# M17 — Interfaces (contract)

## 1. REST
| Method + path | Body | Answer |
|---|---|---|
| `POST /v1/me/export` (Idempotency-Key, `requireNotRevoked`) | — | 202 `DataRequest`; an open one is returned again; 429 `rate_limited` after 3 in 24 h |
| `GET /v1/me/data-requests` | — | 200 `{"items":[DataRequest]}` newest first, last 10 |
| `GET /v1/me/data-requests/{id}/file` (`requireNotRevoked`) | — | 200 `application/json`, `Content-Disposition: attachment; filename="yeahbuddy-export-2026-11-27.json"`; 404 `not_found` otherwise |
| `DELETE /v1/me` | unchanged | 202 `DataRequest` |
| any `/v1/me*` while deleting | — | 401 `account_deleting` (`message` has no date; the date comes from the 202 the phone stored) |
| `POST /v1/me` | unchanged | `MeResponse` + `"created": true\|false` |
| `POST /v1/companion/reset` (S4) | `{"deleteMemory": false}` | 204 |
| worker (loopback, local) `POST /jobs/privacy/{exports\|hard-delete\|retention}` | — | 200 `{"processed": n, "failed": m}` |

`DataRequest`: `{"id","kind":"export|deletion","status":"queued|running|done|failed","createdAt","dueAt"?, "completedAt"?, "downloadUntil"?}`. `downloadUntil` = `completedAt` + 7 days (exports that are done only).

**Export JSON (schemaVersion 1):** `{schemaVersion, generatedAt, account{id,email,authProvider,displayName,country,timezone,units,createdAt}, profile{…}, consents[{kind,granted,policyVersion,source,createdAt}], devices[{platform,model,osVersion,appVersion,lastSeenAt}], dataRequests[…], training{workouts[{…, exercises[{…, sets[…]}]}], personalRecords[], exerciseSettings[]}, companion{name, persona…}|null, chat[{id,role,content,status,createdAt}], cards[], reports[], memories[{category,text,entities,severity,source,status,createdAt,updatedAt,expiresAt}], memoryHistory[{action,createdAt}], forgottenTopics[{topic,reason,createdAt}], aiUsage[{task,model,inputTokens,outputTokens,creditsCharged,createdAt}]}`. Never included: push token, install hash, fingerprints, idempotency keys. Tombstoned training rows are excluded.

## 2. DB — `V016__privacy.sql`
- `identity.export_files (request_id uuid PK REFERENCES identity.data_requests(id) ON DELETE CASCADE, user_id text NOT NULL REFERENCES identity.users(id) ON DELETE CASCADE, body bytea NOT NULL, byte_size int NOT NULL CHECK (byte_size >= 0), expires_at timestamptz NOT NULL, created_at timestamptz NOT NULL DEFAULT now())` + index on `expires_at`. `REVOKE INSERT, UPDATE ON identity.export_files FROM app_api`; `GRANT DELETE ON identity.export_files TO app_worker`.
- `GRANT UPDATE (status, completed_at, error) ON identity.data_requests TO app_privacy`.
- `GRANT USAGE ON SCHEMA ops TO app_privacy, app_worker; GRANT SELECT, DELETE ON ops.idempotency_keys TO app_privacy, app_worker`.
- `GRANT USAGE ON SCHEMA admin TO app_privacy; GRANT INSERT ON admin.audit_log TO app_privacy`.
- `GRANT SELECT ON companion.companions, companion.cards, companion.message_reports, companion.conversation_summaries TO app_worker; GRANT DELETE ON companion.chat_messages TO app_worker`.
- `CREATE INDEX ix_users_guest_activity ON identity.users (coalesce(last_active_at, created_at)) WHERE auth_provider = 'anonymous'`. Index `chat_messages (created_at)` only if missing.
- Audit row: `(admin_id NULL, action 'user.deleted', entity_type 'user', entity_id anon_id)`.
- Config: `PRIVACY_DB_USER=app_privacy`, `PRIVACY_DB_PASSWORD`, `PRIVACY_ANON_KEY` (local default in `.env.example`; refuse to start without it outside local), `jobs.privacy { exportPollMs=10000, chatRetentionMonths=12, exportDays=7, guestInactiveDays=30, batch=1000 }`.

## 3. Consent kinds and versions
`health_ai` (`health-ai-2026-11`), `analytics` (`analytics-2026-11`), `ad_tracking` (`ad-tracking-2026-11`), `marketing_email` (`marketing-2026-11`). Never answered = off.

## 4. Copy (shared `PrivacyText`; Q9)
- Group "Consent": "AI use of health details" / "Injuries, pain and diet in chat and memory" · "Usage analytics" / "Anonymous, to improve the app" · "Ad tracking" / "Measures our ads. Never sold." (iOS: "Managed in iOS Settings") · "Marketing emails" / "Tips and offers. Service emails always arrive."
- Group "Your data": "Export my data" + trailing "JSON" · preparing: "Preparing your file…" · ready: "Download your data" / "Ready until {d MMM}" · failed: "Export failed. Try again." · Android done: "Saved to Downloads" · offline: "You're offline. Connect and try again."
- Delete row: "Delete account" / "Removes workouts, chats and memories within 30 days. Cancel your subscription in {the App Store|Google Play} first."
- Dialog: title "Delete your account?" · body "Your workouts, chats and memories are removed within 30 days, and you're signed out on every device. This can't be undone. Deleting doesn't cancel a subscription." · buttons "Delete account" (destructive) / "Cancel" (default).
- Delete failed (not offline) (the owner, 2026-11-27): "Couldn't delete your account. Try again." — row tappable again.
- Guest delete — extra dialog line (the owner, 2026-11-27): "You're not signed in, so your workouts are only on this phone. Deleting removes them for good."
- Deleting notice with no known date (engineering default): "This account is being deleted."
- After deleting / sign-in during grace: "This account is being deleted. It'll be gone by {d MMM yyyy}."
- Reset alert (design): "Reset {name}?" / "Chat history, name and style are deleted. Your workout log stays." / "Reset companion" · "Reset and delete memory" · "Cancel".

## 5. Test ids (shared `TestIds`)
`privacy_analytics_switch`, `privacy_ad_switch`, `privacy_marketing_switch`, `privacy_export_row`, `privacy_export_status`, `privacy_delete_row`, `privacy_delete_confirm`, `privacy_delete_cancel`, `welcome_notice`, `companion_reset_row`, `companion_reset_keep_memory`, `companion_reset_delete_memory`. Existing: `privacy_health_switch`, `privacy_withdraw_confirm`, `profile_privacy_row`.
