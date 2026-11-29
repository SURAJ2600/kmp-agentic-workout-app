-- M02 accounts: the rest of identity.users plus the tables around it (Database Design, "Identity schema").
-- A guest gets a users row from the first POST /v1/me; linking Apple, Google or email later updates
-- auth_provider and email on the SAME row (same Firebase UID). Enum-like columns are text + CHECK.

ALTER TABLE identity.users
    ADD COLUMN auth_provider text NOT NULL DEFAULT 'anonymous'
        CHECK (auth_provider IN ('anonymous', 'apple', 'google', 'password')),
    ADD COLUMN display_name text,
    ADD COLUMN country char(2),                            -- ISO country, from store or locale
    ADD COLUMN timezone text NOT NULL DEFAULT 'UTC',       -- IANA name, e.g. 'Asia/Kuala_Lumpur'
    ADD COLUMN timezone_changed_at timestamptz,
    ADD COLUMN units text NOT NULL DEFAULT 'kg' CHECK (units IN ('kg', 'lb')),
    ADD COLUMN status text NOT NULL DEFAULT 'active' CHECK (status IN ('active', 'blocked', 'deleting')),
    ADD COLUMN blocked_reason text,
    ADD COLUMN deletion_requested_at timestamptz,
    ADD COLUMN last_active_at timestamptz,
    ADD COLUMN updated_at timestamptz NOT NULL DEFAULT now();

-- One account per email (citext, so case-insensitive). Guests have NULL, and NULLs never clash.
ALTER TABLE identity.users ADD CONSTRAINT users_email_key UNIQUE (email);

CREATE INDEX ix_users_status ON identity.users (status) WHERE status <> 'active';

-- Onboarding answers (filled in M04); POST /v1/me creates the empty row.
CREATE TABLE identity.user_profiles (
    user_id                 text PRIMARY KEY REFERENCES identity.users (id) ON DELETE CASCADE,
    goal                    text CHECK (goal IN ('build_muscle', 'lose_fat', 'get_stronger', 'general_fitness')),
    experience              text CHECK (experience IN ('new', 'under_1y', '1_3y', 'over_3y')),
    days_per_week           smallint CHECK (days_per_week BETWEEN 1 AND 7),
    session_minutes         smallint CHECK (session_minutes BETWEEN 10 AND 240),
    location_type           text CHECK (location_type IN ('full_gym', 'home_dumbbells', 'bodyweight')),
    height_cm               numeric(5, 1),
    weight_kg               numeric(6, 2),            -- latest; used for calorie estimates
    birth_year              smallint,
    sex                     text CHECK (sex IN ('female', 'male', 'other', 'undisclosed')),
    onboarding_completed_at timestamptz,
    updated_at              timestamptz NOT NULL DEFAULT now()
);

-- Every change is a new row; the latest row per (user_id, kind) is the current state. History is kept (GDPR).
CREATE TABLE identity.consents (
    id             uuid PRIMARY KEY,
    user_id        text NOT NULL REFERENCES identity.users (id) ON DELETE CASCADE,
    kind           text NOT NULL CHECK (kind IN ('health_ai', 'analytics', 'ad_tracking', 'push', 'terms', 'privacy',
                                                 'marketing_email')),
    granted        boolean NOT NULL,
    policy_version text NOT NULL,                     -- e.g. 'privacy-2026-11'
    source         text NOT NULL CHECK (source IN ('ios', 'android', 'web')),
    created_at     timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX ix_consents_user_kind ON identity.consents (user_id, kind, created_at DESC);

-- One row per (user, app install). The install ID is stored only as a SHA-256 hash (trial-abuse checks).
CREATE TABLE identity.devices (
    id              uuid PRIMARY KEY,
    user_id         text NOT NULL REFERENCES identity.users (id) ON DELETE CASCADE,
    install_id_hash text NOT NULL,
    platform        text NOT NULL CHECK (platform IN ('ios', 'android')),
    model           text,
    os_version      text,
    app_version     text,
    push_token      text,
    push_enabled    boolean NOT NULL DEFAULT false,
    last_seen_at    timestamptz NOT NULL DEFAULT now(),
    created_at      timestamptz NOT NULL DEFAULT now(),
    UNIQUE (user_id, install_id_hash)
);
CREATE INDEX ix_devices_install ON identity.devices (install_id_hash);
CREATE UNIQUE INDEX ix_devices_push_token ON identity.devices (push_token) WHERE push_token IS NOT NULL;

-- Export and deletion requests (GDPR). Deletion: due_at = requested + 30 days, then the privacy job runs.
CREATE TABLE identity.data_requests (
    id           uuid PRIMARY KEY,
    user_id      text NOT NULL REFERENCES identity.users (id) ON DELETE CASCADE,
    kind         text NOT NULL CHECK (kind IN ('export', 'deletion')),
    status       text NOT NULL DEFAULT 'queued' CHECK (status IN ('queued', 'running', 'done', 'failed')),
    file_path    text,                                -- Cloud Storage object for exports
    due_at       timestamptz,
    completed_at timestamptz,
    error        text,
    created_at   timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX ix_data_requests_due ON identity.data_requests (kind, status, due_at);

-- Grants on top of V002's default privileges (SELECT, INSERT, UPDATE for app_api/app_worker, ...):
-- the API removes a device on sign-out, and consent history is append-only for the services.
GRANT DELETE ON identity.devices TO app_api;
REVOKE UPDATE, DELETE ON identity.consents FROM app_api, app_worker;
