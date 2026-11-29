-- V013__ai_cached_tokens.sql — M10 S4 prompt caching (docs/plans/M10-interfaces.md §11).
-- How many of a call's input tokens were read from the provider's prompt cache (cheaper) and how many were written
-- to it. Numbers only, like the rest of ai.ai_calls. Old rows get 0: nothing was cached before M10.
-- ai_calls is append-only (a trigger rejects UPDATE), so the defaults are what existing rows show.
ALTER TABLE ai.ai_calls
    ADD COLUMN cached_input_tokens int NOT NULL DEFAULT 0 CHECK (cached_input_tokens >= 0),
    ADD COLUMN cache_write_tokens  int NOT NULL DEFAULT 0 CHECK (cache_write_tokens >= 0);
