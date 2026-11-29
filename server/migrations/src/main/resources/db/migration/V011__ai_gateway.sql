-- V011__ai_gateway.sql — M09 AI gateway (Database Design "AI gateway" + changes in docs/plans/M09-ai-gateway.md)
CREATE SCHEMA IF NOT EXISTS ai;

CREATE TABLE ai.model_prices (
    model                  text PRIMARY KEY
        CHECK (length(model) <= 200 AND model ~ '^[a-z0-9~][a-z0-9._~-]*/[A-Za-z0-9._:~-]+$'),
    input_micros_per_mtok  bigint NOT NULL CHECK (input_micros_per_mtok >= 0),
    output_micros_per_mtok bigint NOT NULL CHECK (output_micros_per_mtok >= 0),
    image_micros           bigint NOT NULL DEFAULT 0 CHECK (image_micros >= 0),
    source                 text NOT NULL CHECK (source IN ('openrouter_sync', 'manual')),
    created_at             timestamptz NOT NULL DEFAULT now(),
    updated_at             timestamptz NOT NULL DEFAULT now()
);

CREATE TABLE ai.model_routes (
    task              text PRIMARY KEY
        CHECK (task IN ('chat', 'photo', 'memory_upkeep', 'proactive', 'report_summary')),
    primary_model     text NOT NULL REFERENCES ai.model_prices (model),
    fallback_model    text REFERENCES ai.model_prices (model),
    max_output_tokens int NOT NULL CHECK (max_output_tokens BETWEEN 1 AND 32000),
    max_cost_micros   bigint NOT NULL CHECK (max_cost_micros BETWEEN 1 AND 1000000), -- ≤ $1 per call
    enabled           boolean NOT NULL DEFAULT true,
    updated_by        uuid,
    created_at        timestamptz NOT NULL DEFAULT now(),
    updated_at        timestamptz NOT NULL DEFAULT now(),
    CHECK (fallback_model IS NULL OR fallback_model <> primary_model)
);

-- One row per model ATTEMPT (attempt 2 = fallback). Never prompt or reply text.
CREATE TABLE ai.ai_calls (
    id              uuid PRIMARY KEY,
    user_id         text,
    task            text NOT NULL CHECK (task IN ('chat', 'photo', 'memory_upkeep', 'proactive', 'report_summary')),
    model           text NOT NULL,
    attempt         smallint NOT NULL DEFAULT 1 CHECK (attempt IN (1, 2)),
    provider        text CHECK (provider IS NULL OR length(provider) <= 100),
    generation_id   text CHECK (generation_id IS NULL OR length(generation_id) <= 100),
    request_id      text CHECK (request_id IS NULL OR length(request_id) <= 100),
    message_id      uuid,
    input_tokens    int NOT NULL DEFAULT 0 CHECK (input_tokens >= 0),
    output_tokens   int NOT NULL DEFAULT 0 CHECK (output_tokens >= 0),
    image_count     smallint NOT NULL DEFAULT 0 CHECK (image_count >= 0),
    cost_micros     bigint NOT NULL DEFAULT 0 CHECK (cost_micros >= 0),
    cost_source     text NOT NULL DEFAULT 'none' CHECK (cost_source IN ('provider', 'estimated', 'none')),
    credits_charged int NOT NULL DEFAULT 0 CHECK (credits_charged >= 0),
    billed_to       text NOT NULL CHECK (billed_to IN ('user', 'system')),
    latency_ms      int CHECK (latency_ms >= 0),
    first_token_ms  int CHECK (first_token_ms >= 0),
    finish_reason   text CHECK (finish_reason IN ('stop', 'length', 'tool_calls', 'content_filter', 'error')),
    status          text NOT NULL CHECK (status IN ('ok', 'error', 'timeout', 'blocked', 'cancelled')),
    error_code      text CHECK (error_code ~ '^[a-z0-9_]{1,40}$'),
    created_at      timestamptz NOT NULL DEFAULT now(),
    CHECK (billed_to = 'system' OR user_id IS NOT NULL),
    CHECK ((status = 'ok') = (error_code IS NULL))
);
CREATE INDEX ix_ai_calls_created ON ai.ai_calls (created_at);
CREATE INDEX ix_ai_calls_user_created ON ai.ai_calls (user_id, created_at DESC);

CREATE FUNCTION ai.reject_ai_call_change() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF TG_OP = 'UPDATE' AND current_setting('app.privacy_job', true) = 'on'
       AND (to_jsonb(NEW) - 'user_id') = (to_jsonb(OLD) - 'user_id') THEN
        RETURN NEW;
    END IF;
    RAISE EXCEPTION 'ai.ai_calls is append-only (% is not allowed)', TG_OP;
END $$;
CREATE TRIGGER ai_calls_append_only BEFORE UPDATE OR DELETE ON ai.ai_calls
    FOR EACH ROW EXECUTE FUNCTION ai.reject_ai_call_change();
CREATE TRIGGER ai_calls_no_truncate BEFORE TRUNCATE ON ai.ai_calls
    FOR EACH STATEMENT EXECUTE FUNCTION ai.reject_ai_call_change();

-- is_off = true means switched OFF.
CREATE TABLE ai.kill_switches (
    key        text PRIMARY KEY CHECK (key ~
        '^(all|companion|task:(chat|photo|memory_upkeep|proactive|report_summary)|model:[a-z0-9~][a-z0-9._~-]*/[A-Za-z0-9._:~-]+)$'),
    is_off     boolean NOT NULL DEFAULT false,
    reason     text CHECK (reason IS NULL OR length(reason) BETWEEN 1 AND 300),
    updated_by uuid,
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now()
);
INSERT INTO ai.kill_switches (key) VALUES
    ('all'), ('companion'), ('task:chat'), ('task:photo'), ('task:memory_upkeep'), ('task:proactive'), ('task:report_summary');

CREATE TABLE ai.spend_settings (
    id                boolean PRIMARY KEY DEFAULT true CHECK (id),
    soft_limit_micros bigint NOT NULL CHECK (soft_limit_micros > 0),
    hard_limit_micros bigint CHECK (hard_limit_micros IS NULL OR hard_limit_micros >= soft_limit_micros),
    updated_by        uuid,
    created_at        timestamptz NOT NULL DEFAULT now(),
    updated_at        timestamptz NOT NULL DEFAULT now()
);
INSERT INTO ai.spend_settings (soft_limit_micros, hard_limit_micros) VALUES (2000000, 4000000); -- D2

CREATE TABLE ai.spend_days (
    day             date PRIMARY KEY,
    spent_micros    bigint NOT NULL DEFAULT 0 CHECK (spent_micros >= 0),
    reserved_micros bigint NOT NULL DEFAULT 0 CHECK (reserved_micros >= 0),
    created_at      timestamptz NOT NULL DEFAULT now(),
    updated_at      timestamptz NOT NULL DEFAULT now()
);

GRANT USAGE ON SCHEMA ai TO app_api, app_admin, app_worker, app_privacy, app_readonly;
GRANT SELECT ON ai.model_prices, ai.model_routes, ai.kill_switches, ai.spend_settings TO app_api, app_worker, app_readonly;
GRANT SELECT, INSERT, UPDATE ON ai.spend_days TO app_api, app_worker;
GRANT SELECT ON ai.spend_days TO app_admin, app_readonly;
GRANT SELECT, INSERT ON ai.ai_calls TO app_api, app_worker;
GRANT SELECT ON ai.ai_calls TO app_admin;
GRANT SELECT, UPDATE (user_id) ON ai.ai_calls TO app_privacy;
GRANT SELECT, INSERT, UPDATE, DELETE ON ai.model_prices TO app_admin;
GRANT SELECT, INSERT, UPDATE ON ai.model_routes, ai.kill_switches, ai.spend_settings TO app_admin;
