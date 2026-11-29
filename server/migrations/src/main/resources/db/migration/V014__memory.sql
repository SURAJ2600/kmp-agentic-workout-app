-- M11 companion memory (plan docs/plans/M11-memory.md §3b, interfaces §5): the rest of memory.memories, its history
-- (memory_events), the "deleted by user" markers (forgotten) and the nightly job's progress mark
-- (consolidation_state). Every row is health data or about it: hard-deleted on withdrawal and with the account.
--
-- History vs GDPR (E3, Q21): memory_events is append-only FOR THE APP (app_api/app_worker may only INSERT and SELECT)
-- but is erased with its memory and its account: the ON DELETE CASCADE foreign keys run as the table owner, so no
-- app role needs DELETE on it. Markers hold no text: a per-user sha256 fingerprint and a category+entities topic.

-- ---- memory.memories: optimistic revision, user edits, archive time, dedupe fingerprint ----
-- No writer set source_message_id before this migration; clear any value that points nowhere so the FK can be added.
UPDATE memory.memories m SET source_message_id = NULL
WHERE source_message_id IS NOT NULL
  AND NOT EXISTS (SELECT 1 FROM companion.chat_messages c WHERE c.id = m.source_message_id);

ALTER TABLE memory.memories
    ADD COLUMN revision       int NOT NULL DEFAULT 1 CHECK (revision >= 1),  -- bumped on every change (409 on stale)
    ADD COLUMN user_edited_at timestamptz,                                   -- the nightly job never touches these
    ADD COLUMN archived_at    timestamptz,                                   -- forgotten: kept 7 days for Undo
    ADD COLUMN fingerprint    text CHECK (fingerprint IS NULL OR fingerprint ~ '^[0-9a-f]{64}$'),
    ADD CONSTRAINT memories_text_length_check CHECK (char_length(text) BETWEEN 1 AND 300),
    ADD CONSTRAINT memories_entities_count_check CHECK (cardinality(entities) <= 16),
    ADD CONSTRAINT memories_source_message_fk
        FOREIGN KEY (source_message_id) REFERENCES companion.chat_messages (id) ON DELETE SET NULL;

-- Rows written before V014 get the same fingerprint Kotlin's Fingerprint.of computes (MemoryMigrationIT checks the
-- two agree): sha256 of "<uid>:<text lower-cased, runs of non-letters/digits as one space, trimmed>".
UPDATE memory.memories
SET fingerprint = encode(sha256(convert_to(
        user_id || ':' || btrim(regexp_replace(lower(text), '[^[:alnum:]]+', ' ', 'g')), 'UTF8')), 'hex')
WHERE fingerprint IS NULL;

CREATE INDEX ix_memories_user_fingerprint ON memory.memories (user_id, fingerprint) WHERE status = 'active';
-- The SET NULL above looks rows up by message id when a chat message is deleted.
CREATE INDEX ix_memories_source_message ON memory.memories (source_message_id) WHERE source_message_id IS NOT NULL;

-- ---- memory.memory_events: one row per change, with the version before it (one level of Undo) ----
CREATE TABLE memory.memory_events (
    id                uuid PRIMARY KEY,                       -- UUIDv7; also the memory card's id
    user_id           text NOT NULL REFERENCES identity.users (id) ON DELETE CASCADE,
    memory_id         uuid NOT NULL REFERENCES memory.memories (id) ON DELETE CASCADE,
    action            text NOT NULL CHECK (action IN ('created', 'updated', 'forgotten', 'restored', 'merged',
                                                      'expired', 'undone')),
    actor             text NOT NULL CHECK (actor IN ('companion', 'consolidation', 'user', 'onboarding', 'system')),
    source_message_id uuid REFERENCES companion.chat_messages (id) ON DELETE SET NULL, -- the user message behind it
    undoes            uuid,                                   -- the event an 'undone' row reverted (same memory)
    before            jsonb CHECK (before IS NULL OR jsonb_typeof(before) = 'object'), -- previous version
    created_at        timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX ix_memory_events_memory ON memory.memory_events (memory_id, created_at DESC);
CREATE INDEX ix_memory_events_user_message ON memory.memory_events (user_id, source_message_id);

-- ---- memory.forgotten: "the user removed this" markers (no text), kept until account deletion or withdrawal ----
CREATE TABLE memory.forgotten (
    id          uuid PRIMARY KEY,
    user_id     text NOT NULL REFERENCES identity.users (id) ON DELETE CASCADE,
    fingerprint text NOT NULL CHECK (fingerprint ~ '^[0-9a-f]{64}$'),
    topic       text NOT NULL CHECK (char_length(topic) BETWEEN 1 AND 800), -- "injury:knee,left"
    reason      text NOT NULL CHECK (reason IN ('deleted', 'undone', 'cleared')),
    created_at  timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX ix_forgotten_user_fingerprint ON memory.forgotten (user_id, fingerprint);
CREATE INDEX ix_forgotten_user_topic ON memory.forgotten (user_id, topic);

-- ---- memory.consolidation_state: how far the nightly job has read a user's chat ----
-- consolidated_until moves forward on clear-all and on withdrawal too, so a wipe is never rebuilt from old chat.
CREATE TABLE memory.consolidation_state (
    user_id            text PRIMARY KEY REFERENCES identity.users (id) ON DELETE CASCADE,
    consolidated_until timestamptz NOT NULL,
    lease_until        timestamptz,                           -- a run holds the user until then
    last_outcome       text CHECK (last_outcome IS NULL OR last_outcome ~ '^[a-z_]{1,40}$'),
    created_at         timestamptz NOT NULL DEFAULT now(),
    updated_at         timestamptz NOT NULL DEFAULT now()
);

-- ---- Rights ----
-- V008's default privileges already gave the new tables SELECT, INSERT, UPDATE to app_api and SELECT, DELETE to
-- app_privacy. Tighten or widen per table; app_admin and app_readonly still get nothing (health data).
REVOKE UPDATE ON memory.memory_events FROM app_api;              -- append-only for the app (E3)
REVOKE UPDATE ON memory.forgotten FROM app_api;                  -- markers are written once
GRANT DELETE ON memory.forgotten TO app_api;                     -- the withdrawal wipe removes them (Q1, Q22)

-- The worker (nightly consolidation, M11 S5) reads user chat after the mark and rewrites memories.
GRANT SELECT, INSERT, UPDATE, DELETE ON memory.memories TO app_worker;
GRANT SELECT, INSERT ON memory.memory_events TO app_worker;
GRANT SELECT ON memory.forgotten TO app_worker;
GRANT SELECT, INSERT, UPDATE ON memory.consolidation_state TO app_worker;
GRANT USAGE ON SCHEMA companion TO app_worker;
GRANT SELECT ON companion.chat_messages TO app_worker;
