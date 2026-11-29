-- V012__companion.sql — M10 AI companion chat (Database Design "Companion schema" + docs/plans/M10-interfaces.md §11).
-- Differences from the design (plan M10 §2 C5, §7):
--   * plan cards live in companion.cards (owner checks and status updates by id), not in a chat_messages jsonb;
--   * companion.settings holds the chat limits the admin can change (10 messages/min, 4 model calls, 20 history);
--   * chat_messages.content_hash lets a resend with the same id but different text be refused (409 conflict);
--   * the admin never reads chat text directly: only one REPORTED assistant reply, through companion.reported_reply.
-- Chat text is health data (it talks about injuries): app_admin and app_readonly get no rights on messages or cards.
CREATE SCHEMA IF NOT EXISTS companion;

CREATE TABLE companion.persona_presets (
    id            uuid PRIMARY KEY,
    key           text NOT NULL UNIQUE CHECK (key ~ '^[a-z_]{1,40}$'),
    name          text NOT NULL CHECK (length(name) BETWEEN 1 AND 40),
    description   text NOT NULL CHECK (length(description) BETWEEN 1 AND 120),
    system_prompt text NOT NULL CHECK (length(system_prompt) BETWEEN 1 AND 2000),
    -- Exactly 3 lines ordered by tone: [gentle, balanced, tough] (the setup screen's preview).
    sample_lines  jsonb NOT NULL CHECK (jsonb_typeof(sample_lines) = 'array' AND jsonb_array_length(sample_lines) = 3),
    active        boolean NOT NULL DEFAULT true,
    version       int NOT NULL DEFAULT 1 CHECK (version >= 1),   -- bumped on every prompt edit (admin, S10)
    updated_by    uuid,
    created_at    timestamptz NOT NULL DEFAULT now(),
    updated_at    timestamptz NOT NULL DEFAULT now()
);

-- Fixed ids, so local scripts and E2E flows can name a persona.
INSERT INTO companion.persona_presets (id, key, name, description, system_prompt, sample_lines) VALUES
('0193a000-0000-7000-8000-000000000001', 'coach', 'Coach',
 'Clear, practical and encouraging. Plans your sessions and keeps you on track.',
 'You are a practical strength coach. (Full persona prompt kept private.)',
 '["Nice work showing up. Let''s keep it easy and steady today.", "Good session. Two more sets and we call it.", "No excuses today. Last set, full effort."]'),
('0193a000-0000-7000-8000-000000000002', 'hype_friend', 'Hype friend',
 'Upbeat and fun. Celebrates every win, big or small.',
 'You are an upbeat gym friend. (Full persona prompt kept private.)',
 '["Look at you go! Every rep counts.", "Let''s gooo! That''s a solid session.", "Beast mode! One more, you''ve got this!"]'),
('0193a000-0000-7000-8000-000000000003', 'calm_mentor', 'Calm mentor',
 'Patient and steady. Focuses on form, recovery and the long game.',
 'You are a calm, patient mentor. (Full persona prompt kept private.)',
 '["Breathe. Slow reps, good form, that''s enough today.", "Steady progress. Rest well and come back stronger.", "Stay focused. Control every rep to the end."]'),
('0193a000-0000-7000-8000-000000000004', 'drill_sergeant', 'Drill sergeant',
 'Direct and demanding. Short orders, no fluff, all respect.',
 'You are a direct, demanding coach. (Full persona prompt kept private.)',
 '["Good. Now a little more. You can do it.", "Move. Three more sets. No shortcuts.", "Drop and give me the last set. Now!"]');

CREATE TABLE companion.companions (
    user_id           text PRIMARY KEY REFERENCES identity.users (id) ON DELETE CASCADE,
    name              text NOT NULL CHECK (length(name) BETWEEN 1 AND 24),
    emoji             text NOT NULL CHECK (length(emoji) BETWEEN 1 AND 8),
    persona_preset_id uuid NOT NULL REFERENCES companion.persona_presets (id),
    tone              smallint NOT NULL CHECK (tone BETWEEN 0 AND 100),
    created_at        timestamptz NOT NULL DEFAULT now(),
    updated_at        timestamptz NOT NULL DEFAULT now()
);

-- One row per message. A user message's id is made on the phone (a resend is the same row); the reply's on the
-- server. status: streaming while a turn runs, then complete | failed | blocked (moderation notice).
CREATE TABLE companion.chat_messages (
    id              uuid PRIMARY KEY,
    user_id         text NOT NULL REFERENCES identity.users (id) ON DELETE CASCADE,
    role            text NOT NULL CHECK (role IN ('user', 'assistant', 'system_notice')),
    kind            text NOT NULL DEFAULT 'chat' CHECK (kind IN ('chat', 'proactive', 'voice_log', 'photo')),
    content         text NOT NULL DEFAULT '' CHECK (length(content) <= 8000),
    content_hash    text CHECK (content_hash IS NULL OR content_hash ~ '^[0-9a-f]{64}$'), -- SHA-256 of a user message
    reply_to_id     uuid REFERENCES companion.chat_messages (id) ON DELETE SET NULL,
    status          text NOT NULL CHECK (status IN ('streaming', 'complete', 'failed', 'blocked')),
    error_code      text CHECK (error_code IS NULL OR error_code ~ '^[a-z0-9_]{1,40}$'),
    credits_charged int NOT NULL DEFAULT 0 CHECK (credits_charged >= 0),
    persona_version int CHECK (persona_version IS NULL OR persona_version >= 1),
    created_at      timestamptz NOT NULL DEFAULT now(),
    updated_at      timestamptz NOT NULL DEFAULT now()
);
-- History pages (newest first), the 10-per-minute count and the live-turn check all read this index.
CREATE INDEX ix_chat_messages_user_created ON companion.chat_messages (user_id, created_at DESC, id DESC);
CREATE INDEX ix_chat_messages_reply_to ON companion.chat_messages (reply_to_id) WHERE reply_to_id IS NOT NULL;

-- Cards the coach showed under a reply. payload = the PlanCardDto our code built from VALIDATED tool arguments;
-- status and workout_id live in columns (confirm / dismiss update them by id).
CREATE TABLE companion.cards (
    id         uuid PRIMARY KEY,
    user_id    text NOT NULL REFERENCES identity.users (id) ON DELETE CASCADE,
    message_id uuid NOT NULL REFERENCES companion.chat_messages (id) ON DELETE CASCADE,
    type       text NOT NULL CHECK (type IN ('plan')),
    payload    jsonb NOT NULL CHECK (jsonb_typeof(payload) = 'object'),
    status     text NOT NULL DEFAULT 'proposed' CHECK (status IN ('proposed', 'started', 'dismissed')),
    workout_id uuid,                                    -- the workout the phone started from the card
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    CHECK ((status = 'started') = (workout_id IS NOT NULL))
);
CREATE INDEX ix_cards_user_message ON companion.cards (user_id, message_id);

CREATE TABLE companion.message_reports (
    id            uuid PRIMARY KEY,
    message_id    uuid NOT NULL REFERENCES companion.chat_messages (id) ON DELETE CASCADE,
    user_id       text NOT NULL REFERENCES identity.users (id) ON DELETE CASCADE,
    reason        text NOT NULL CHECK (reason IN ('unsafe', 'wrong', 'offensive', 'not_helpful', 'other')),
    comment       text CHECK (comment IS NULL OR length(comment) <= 500),
    review_status text NOT NULL DEFAULT 'open' CHECK (review_status IN ('open', 'reviewed', 'actioned')),
    reviewed_by   uuid,
    reviewed_at   timestamptz,
    created_at    timestamptz NOT NULL DEFAULT now(),
    updated_at    timestamptz NOT NULL DEFAULT now(),
    UNIQUE (message_id, user_id)
);
CREATE INDEX ix_message_reports_open ON companion.message_reports (review_status, created_at) WHERE review_status = 'open';

-- Summary of messages older than the last 20 (Database Design). Created now, filled by memory upkeep in M11.
CREATE TABLE companion.conversation_summaries (
    user_id         text PRIMARY KEY REFERENCES identity.users (id) ON DELETE CASCADE,
    summary         text NOT NULL,
    covers_until_id uuid NOT NULL,
    updated_at      timestamptz NOT NULL DEFAULT now()
);

-- One row: the chat limits, editable in the admin panel (S10).
CREATE TABLE companion.settings (
    id                  boolean PRIMARY KEY DEFAULT true CHECK (id),
    messages_per_minute int NOT NULL DEFAULT 10 CHECK (messages_per_minute BETWEEN 1 AND 60),
    max_model_calls     int NOT NULL DEFAULT 4 CHECK (max_model_calls BETWEEN 1 AND 6),
    history_messages    int NOT NULL DEFAULT 20 CHECK (history_messages BETWEEN 0 AND 50),
    updated_by          uuid,
    created_at          timestamptz NOT NULL DEFAULT now(),
    updated_at          timestamptz NOT NULL DEFAULT now()
);
INSERT INTO companion.settings DEFAULT VALUES;

-- The ONE way the admin reads chat text: the reported ASSISTANT reply of one report (never the user's message).
-- SECURITY DEFINER runs as the owner, so app_admin needs no SELECT on chat_messages; search_path is pinned so a
-- caller can't swap in their own objects. The admin service writes an audit row for every view (S10).
CREATE FUNCTION companion.reported_reply(report_id uuid)
    RETURNS TABLE (content text, created_at timestamptz, persona_version int)
    LANGUAGE sql STABLE SECURITY DEFINER
    SET search_path = pg_catalog, pg_temp
AS $$
    SELECT m.content, m.created_at, m.persona_version
    FROM companion.message_reports r
    JOIN companion.chat_messages m ON m.id = r.message_id
    WHERE r.id = reported_reply.report_id AND m.role = 'assistant'
$$;
REVOKE ALL ON FUNCTION companion.reported_reply(uuid) FROM PUBLIC; -- functions are executable by everyone otherwise

-- Rights (table by table; no default privileges, so a future companion table starts closed).
GRANT USAGE ON SCHEMA companion TO app_api, app_admin, app_privacy, app_readonly;
GRANT SELECT ON companion.persona_presets, companion.settings TO app_api;
GRANT SELECT, INSERT, UPDATE ON companion.companions, companion.chat_messages, companion.cards TO app_api;
GRANT SELECT, INSERT ON companion.message_reports TO app_api;
GRANT SELECT, INSERT, UPDATE ON companion.persona_presets, companion.settings TO app_admin;
GRANT SELECT ON companion.message_reports TO app_admin;
GRANT UPDATE (review_status, reviewed_by, reviewed_at, updated_at) ON companion.message_reports TO app_admin;
GRANT EXECUTE ON FUNCTION companion.reported_reply(uuid) TO app_admin;
GRANT SELECT, DELETE ON ALL TABLES IN SCHEMA companion TO app_privacy;
GRANT SELECT ON companion.persona_presets TO app_readonly;
