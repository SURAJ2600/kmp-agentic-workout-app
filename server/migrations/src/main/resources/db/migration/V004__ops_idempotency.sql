-- ops schema: operational tables that aren't user features. First one: idempotency keys (API Design,
-- "Idempotency-Key"). A retried write with the same key gets the stored response instead of running twice.
-- request_hash is not in the Database Design: it lets "same key, different body" answer 409 (API Design).
-- user_id has no foreign key on purpose: the privacy job deletes these rows itself before the user.

CREATE SCHEMA IF NOT EXISTS ops;

CREATE TABLE ops.idempotency_keys (
    key           uuid NOT NULL,
    user_id       text NOT NULL,
    route         text NOT NULL,                      -- e.g. 'DELETE /v1/me'
    request_hash  text NOT NULL,                      -- SHA-256 (hex) of route + request body
    status_code   smallint NOT NULL,                  -- 0 = still running (a concurrent duplicate gets 409)
    response_body jsonb,
    created_at    timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (user_id, key)
);
CREATE INDEX ix_idempotency_created ON ops.idempotency_keys (created_at); -- hourly purge of rows > 24 h

-- Only the API uses it (DELETE: a failed request removes its in-progress row so the client can retry).
GRANT USAGE ON SCHEMA ops TO app_api;
GRANT SELECT, INSERT, UPDATE, DELETE ON ops.idempotency_keys TO app_api;
