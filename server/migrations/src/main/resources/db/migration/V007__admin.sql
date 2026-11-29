-- M03 admin panel: admin accounts, server-side sign-in sessions and the audit log (Database Design, "Admin schema").
-- Only the admin service (app_admin) may touch this schema; the API (app_api) has no access at all.
-- Additions to the design: TOTP two-factor columns on admin_users (the secret is AES-GCM encrypted by the admin
-- service, never stored in clear), updated_at on admin_users, and admin_sessions (not in the design: M03 keeps
-- sessions in the DB so a suspend or sign-out ends them at once). admin_invites (emailed invites) waits for M15.

CREATE SCHEMA IF NOT EXISTS admin;

CREATE TABLE admin.admin_users (
    id               uuid PRIMARY KEY,
    firebase_uid     text UNIQUE,                                 -- set on first sign-in
    email            citext NOT NULL UNIQUE,
    role             text NOT NULL CHECK (role IN ('super_admin', 'admin')),
    status           text NOT NULL DEFAULT 'active' CHECK (status IN ('active', 'suspended')),
    mfa_enrolled     boolean NOT NULL DEFAULT false,              -- true once the first TOTP code was confirmed
    totp_secret_enc  bytea,                                       -- AES-GCM(ADMIN_TOTP_KEY); NULL = not set up
    totp_last_step   bigint,                                      -- last accepted 30 s step: a code works once
    mfa_failed_count smallint NOT NULL DEFAULT 0 CHECK (mfa_failed_count >= 0),
    mfa_locked_until timestamptz,                                 -- 5 wrong codes -> locked for 15 minutes
    invited_by       uuid REFERENCES admin.admin_users (id),
    last_sign_in_at  timestamptz,
    created_at       timestamptz NOT NULL DEFAULT now(),
    updated_at       timestamptz NOT NULL DEFAULT now()
);

-- The cookie holds a random session id; only its SHA-256 is stored, so a leaked table can't be replayed as cookies.
CREATE TABLE admin.admin_sessions (
    id_hash         bytea PRIMARY KEY CHECK (octet_length(id_hash) = 32), -- SHA-256 of the cookie value
    admin_id        uuid NOT NULL REFERENCES admin.admin_users (id) ON DELETE CASCADE,
    csrf_secret     bytea NOT NULL,                               -- per-session key for the CSRF token
    mfa_verified_at timestamptz,                                  -- NULL until the TOTP step passes
    expires_at      timestamptz NOT NULL,                         -- absolute: created_at + 8 h, never extended
    ip              inet,
    user_agent      text,
    created_at      timestamptz NOT NULL DEFAULT now(),
    updated_at      timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX ix_admin_sessions_admin ON admin.admin_sessions (admin_id);    -- suspend / reset 2FA ends them
CREATE INDEX ix_admin_sessions_expires ON admin.admin_sessions (expires_at); -- purge of expired sessions

-- Append-only: every admin write inserts its row in the same transaction. Nobody may change or remove history.
CREATE TABLE admin.audit_log (
    id          bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    admin_id    uuid,                                             -- NULL for system actions (e.g. deletion job)
    action      text NOT NULL,                                    -- 'exercise.update', 'catalog.publish', ...
    entity_type text NOT NULL,
    entity_id   text,
    before      jsonb,
    after       jsonb,
    reason      text,
    ip          inet,
    created_at  timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX ix_audit_created ON admin.audit_log (created_at DESC);
CREATE INDEX ix_audit_entity ON admin.audit_log (entity_type, entity_id);
CREATE INDEX ix_audit_admin ON admin.audit_log (admin_id, created_at DESC);

-- Grants alone don't stop the table owner (or a future grant by mistake), so a trigger rejects every UPDATE,
-- DELETE and TRUNCATE whoever runs it.
CREATE FUNCTION admin.reject_audit_change() RETURNS trigger
    LANGUAGE plpgsql AS
$$
BEGIN
    RAISE EXCEPTION 'admin.audit_log is append-only (% is not allowed)', TG_OP;
END
$$;

CREATE TRIGGER audit_log_append_only
    BEFORE UPDATE OR DELETE ON admin.audit_log
    FOR EACH ROW EXECUTE FUNCTION admin.reject_audit_change();
CREATE TRIGGER audit_log_no_truncate
    BEFORE TRUNCATE ON admin.audit_log
    FOR EACH STATEMENT EXECUTE FUNCTION admin.reject_audit_change();

-- Rights: only app_admin, table by table (no default privileges here, so a future admin table starts closed).
-- Admins are suspended, never deleted (the audit log points at them).
GRANT USAGE ON SCHEMA admin TO app_admin;
GRANT SELECT, INSERT, UPDATE ON admin.admin_users TO app_admin;
GRANT SELECT, INSERT, UPDATE, DELETE ON admin.admin_sessions TO app_admin;
GRANT SELECT, INSERT ON admin.audit_log TO app_admin;
