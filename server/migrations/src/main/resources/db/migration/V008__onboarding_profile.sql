-- M04 onboarding & profile: the rest of identity.user_profiles, and the memory schema for onboarding injuries
-- (Database Design, "Memory schema"). M04 owns V008/V010…; M05 builds in parallel on the odd numbers.
--
-- user_profiles: created_at (every table has one), optional training days, and range CHECKs on the body stats.
-- Body stats and injuries are health data: the API writes them only with a current health_ai consent.
ALTER TABLE identity.user_profiles
    ADD COLUMN created_at timestamptz NOT NULL DEFAULT now(),
    ADD COLUMN training_days smallint[],                   -- ISO weekdays 1 = Mon … 7 = Sun; NULL = not chosen
    ADD CONSTRAINT user_profiles_training_days_check
        CHECK (training_days <@ ARRAY[1, 2, 3, 4, 5, 6, 7]::smallint[] AND cardinality(training_days) <= 7),
    ADD CONSTRAINT user_profiles_height_check CHECK (height_cm BETWEEN 50 AND 260),
    ADD CONSTRAINT user_profiles_weight_check CHECK (weight_kg BETWEEN 20 AND 400),
    ADD CONSTRAINT user_profiles_birth_year_check CHECK (birth_year >= 1900);

-- Rows made before this migration got "now" from the DEFAULT above; the account's own creation time is closer.
UPDATE identity.user_profiles p SET created_at = u.created_at FROM identity.users u WHERE u.id = p.user_id;

-- memory: what the AI coach remembers about a user. M04 writes only onboarding injuries
-- (category 'injury', source 'onboarding'). Differences from the design, added later:
--   * no `embedding` column yet (dimension fixed when the model is chosen, M11);
--   * source_message_id is a plain uuid: companion.chat_messages doesn't exist yet, M10/M11 add the FK;
--   * memory_events (history) waits for M11, which must square "append-only" with GDPR erasure.
-- Health data: hard-deleted on withdrawal and with the account (cascade).
CREATE SCHEMA IF NOT EXISTS memory;

CREATE TABLE memory.memories (
    id                uuid PRIMARY KEY,
    user_id           text NOT NULL REFERENCES identity.users (id) ON DELETE CASCADE,
    category          text NOT NULL CHECK (category IN ('injury', 'goal', 'equipment', 'preference', 'diet',
                                                        'schedule', 'other')),
    text              text NOT NULL,
    entities          text[] NOT NULL DEFAULT '{}',          -- exercise slugs, muscles, joints: 'knee', 'left'
    severity          text CHECK (severity IN ('low', 'medium', 'high')),
    confidence        real NOT NULL DEFAULT 1.0,
    source            text NOT NULL CHECK (source IN ('onboarding', 'chat', 'photo', 'user_edit', 'consolidation')),
    source_message_id uuid,                                  -- FK to companion.chat_messages added in M10/M11
    gym_label         text,                                  -- equipment memories: 'Home', 'FitHub KL'
    status            text NOT NULL DEFAULT 'active' CHECK (status IN ('active', 'archived')),
    expires_at        timestamptz,
    created_at        timestamptz NOT NULL DEFAULT now(),
    updated_at        timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX ix_memories_user_active ON memory.memories (user_id, category) WHERE status = 'active';
CREATE INDEX ix_memories_entities ON memory.memories USING gin (entities);

-- Rights: the API reads and writes (a PATCH replaces onboarding injuries, a withdrawal deletes them); the privacy
-- job deletes. app_admin and app_readonly get nothing: health data. app_worker gets the schema only (M11 adds its
-- table rights when consolidation exists).
GRANT USAGE ON SCHEMA memory TO app_api, app_worker, app_privacy;
GRANT SELECT, INSERT, UPDATE, DELETE ON memory.memories TO app_api;
GRANT SELECT, DELETE ON memory.memories TO app_privacy;

-- Later memory tables start like V002's identity defaults (no DELETE for the API, so an append-only table such as
-- memory_events stays append-only unless its migration grants more).
ALTER DEFAULT PRIVILEGES IN SCHEMA memory GRANT SELECT, INSERT, UPDATE ON TABLES TO app_api;
ALTER DEFAULT PRIVILEGES IN SCHEMA memory GRANT SELECT, DELETE ON TABLES TO app_privacy;
