-- M17 privacy & data rights (plan M17 §3a, §5; interfaces §2).
--
-- 1. identity.export_files: the built GDPR export (gzip JSON), one per done export request. The worker writes it,
--    the API only serves it to its owner. It lives in the database (not on a disk) so it works across processes and
--    goes with the account (CASCADE); M19 swaps in Cloud Storage behind the same ExportStore interface.
-- 2. The few extra rights the privacy job (hard delete) and the worker (export, retention) need. Nothing broader:
--    app_privacy may mark a request done but never change what was asked (kind, user_id).
-- Does not depend on V015 (coach styles), which is merged separately.

CREATE TABLE identity.export_files (
    request_id uuid PRIMARY KEY REFERENCES identity.data_requests (id) ON DELETE CASCADE,
    user_id    text NOT NULL REFERENCES identity.users (id) ON DELETE CASCADE,
    body       bytea NOT NULL,
    byte_size  int NOT NULL CHECK (byte_size >= 0),
    expires_at timestamptz NOT NULL,                  -- completed + 7 days; the retention job deletes it after
    created_at timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX ix_export_files_expires ON identity.export_files (expires_at);

-- V002's default privileges gave app_api and app_worker SELECT, INSERT, UPDATE and app_privacy SELECT, DELETE on
-- this new identity table. Only the worker builds files; the API just reads them (download).
REVOKE INSERT, UPDATE ON identity.export_files FROM app_api;
GRANT DELETE ON identity.export_files TO app_worker; -- retention: files past expires_at

-- Hard delete marks its request done (or failed/queued again) before the user row cascades it away.
GRANT UPDATE (status, completed_at, error) ON identity.data_requests TO app_privacy;

-- Idempotency keys have no FK to users (V004): the privacy job deletes the user's, retention deletes those > 24 h.
GRANT USAGE ON SCHEMA ops TO app_privacy, app_worker;
GRANT SELECT, DELETE ON ops.idempotency_keys TO app_privacy, app_worker;

-- The system audit row of a hard delete: (admin_id NULL, 'user.deleted', 'user', anon id). Insert only.
GRANT USAGE ON SCHEMA admin TO app_privacy;
GRANT INSERT ON admin.audit_log TO app_privacy;

-- Export: the companion area of the file. Retention: chat older than 12 months.
GRANT SELECT ON companion.companions, companion.cards, companion.message_reports, companion.conversation_summaries
    TO app_worker;
GRANT DELETE ON companion.chat_messages TO app_worker;

-- Guest purge: anonymous accounts inactive for 30 days (last_active_at, or created_at if never set).
CREATE INDEX ix_users_guest_activity ON identity.users (coalesce(last_active_at, created_at))
    WHERE auth_provider = 'anonymous';
-- Chat retention scans by age across all users; ix_chat_messages_user_created leads with user_id, so it can't.
CREATE INDEX IF NOT EXISTS ix_chat_messages_created ON companion.chat_messages (created_at);
