-- M06 sync: the user's training data on the server (Database Design, "Training and sync schemas") and the sync
-- helpers. Five tables sync with phones; every one repeats user_id, so a pull is one indexed range scan per table.
--
-- How sync versions work: every insert or update of a synced row takes the next number from one global sequence
-- (sync.server_version_seq) through a BEFORE trigger, so the client can never choose it. A phone remembers the
-- highest version it has seen and pulls "everything with server_version > cursor". Deletes are tombstones
-- (deleted = true), so other phones learn about them; sync.purge removes old tombstones later.
-- Additions to the design:
--   * synced_at on the synced tables: server time of the last write (the trigger sets it), used by the purge;
--     updated_at stays the phone's clock at its last edit;
--   * workouts.source also allows 'exercise' (a workout started from an exercise page, M05);
--   * CHECKs on workout title/notes and exercise notes length (same limits as the API validation);
--   * sync.applied_changes keyed by (user_id, change_id), with created_at instead of applied_at;
--   * sync.purge_state + sync.purge: the purge raises min_valid_version, and a phone whose cursor is below it must
--     download everything again (it may have missed purged tombstones).
-- Training data is personal data: app_readonly gets nothing; deleting the account deletes it all (cascade).

CREATE SCHEMA IF NOT EXISTS training;
CREATE SCHEMA IF NOT EXISTS sync;

CREATE SEQUENCE sync.server_version_seq;

-- Runs with the caller's rights, so the API role needs USAGE on the sequence (granted below).
CREATE FUNCTION sync.stamp_server_version() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    NEW.server_version := nextval('sync.server_version_seq');
    NEW.synced_at := now();
    RETURN NEW;
END
$$;

CREATE TABLE training.workouts (
    id             uuid PRIMARY KEY,                       -- created on the phone
    user_id        text NOT NULL REFERENCES identity.users (id) ON DELETE CASCADE,
    started_at     timestamptz NOT NULL,
    ended_at       timestamptz,                            -- NULL = still open on some phone
    source         text NOT NULL CHECK (source IN ('empty', 'program', 'today_card', 'companion', 'repeat', 'import',
                                                   'exercise')),
    program_id     uuid REFERENCES catalog.programs (id),
    title          text CHECK (char_length(title) <= 80),
    notes          text CHECK (char_length(notes) <= 2000),
    calories_est   integer,                                -- computed on the phone at finish
    updated_at     timestamptz NOT NULL DEFAULT now(),     -- phone's clock at its last edit
    server_version bigint NOT NULL,                        -- set by sync.stamp_server_version
    deleted        boolean NOT NULL DEFAULT false,         -- tombstone instead of DELETE
    synced_at      timestamptz NOT NULL DEFAULT now(),     -- server time of the last write
    created_at     timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX ix_workouts_user_version ON training.workouts (user_id, server_version);
CREATE INDEX ix_workouts_user_started ON training.workouts (user_id, started_at DESC) WHERE NOT deleted;
CREATE INDEX ix_workouts_user_synced_deleted ON training.workouts (user_id, synced_at) WHERE deleted; -- purge

CREATE TABLE training.workout_exercises (
    id             uuid PRIMARY KEY,
    workout_id     uuid NOT NULL REFERENCES training.workouts (id) ON DELETE CASCADE,
    user_id        text NOT NULL REFERENCES identity.users (id) ON DELETE CASCADE,
    exercise_id    uuid NOT NULL REFERENCES catalog.exercises (id) ON DELETE RESTRICT,
    position       smallint NOT NULL,
    notes          text CHECK (char_length(notes) <= 500),
    updated_at     timestamptz NOT NULL DEFAULT now(),
    server_version bigint NOT NULL,
    deleted        boolean NOT NULL DEFAULT false,
    synced_at      timestamptz NOT NULL DEFAULT now(),
    created_at     timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX ix_workout_exercises_user_version ON training.workout_exercises (user_id, server_version);
CREATE INDEX ix_workout_exercises_workout ON training.workout_exercises (workout_id);
CREATE INDEX ix_workout_exercises_user_exercise ON training.workout_exercises (user_id, exercise_id);
CREATE INDEX ix_workout_exercises_user_synced_deleted ON training.workout_exercises (user_id, synced_at)
    WHERE deleted;

CREATE TABLE training.sets (
    id                  uuid PRIMARY KEY,
    workout_exercise_id uuid NOT NULL REFERENCES training.workout_exercises (id) ON DELETE CASCADE,
    user_id             text NOT NULL REFERENCES identity.users (id) ON DELETE CASCADE,
    position            smallint NOT NULL,
    kind                text NOT NULL DEFAULT 'working' CHECK (kind IN ('warmup', 'working', 'drop', 'failure')),
    reps                smallint CHECK (reps BETWEEN 0 AND 1000),
    weight_kg           numeric(6, 2) CHECK (weight_kg >= 0),
    duration_seconds    integer CHECK (duration_seconds >= 0),
    distance_m          integer CHECK (distance_m >= 0),
    completed_at        timestamptz,
    is_pr               boolean NOT NULL DEFAULT false,
    updated_at          timestamptz NOT NULL DEFAULT now(),
    server_version      bigint NOT NULL,
    deleted             boolean NOT NULL DEFAULT false,
    synced_at           timestamptz NOT NULL DEFAULT now(),
    created_at          timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX ix_sets_user_version ON training.sets (user_id, server_version);
CREATE INDEX ix_sets_workout_exercise ON training.sets (workout_exercise_id);
CREATE INDEX ix_sets_user_synced_deleted ON training.sets (user_id, synced_at) WHERE deleted;

CREATE TABLE training.personal_records (
    id             uuid PRIMARY KEY,
    user_id        text NOT NULL REFERENCES identity.users (id) ON DELETE CASCADE,
    exercise_id    uuid NOT NULL REFERENCES catalog.exercises (id) ON DELETE RESTRICT,
    kind           text NOT NULL CHECK (kind IN ('max_weight', 'e1rm', 'max_reps_at_weight', 'max_duration')),
    value          numeric(8, 2) NOT NULL,
    set_id         uuid REFERENCES training.sets (id) ON DELETE SET NULL,
    achieved_at    timestamptz NOT NULL,
    updated_at     timestamptz NOT NULL DEFAULT now(),
    server_version bigint NOT NULL,
    deleted        boolean NOT NULL DEFAULT false,
    synced_at      timestamptz NOT NULL DEFAULT now(),
    created_at     timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX ix_prs_user_version ON training.personal_records (user_id, server_version);
CREATE INDEX ix_prs_user_exercise ON training.personal_records (user_id, exercise_id, kind);
CREATE INDEX ix_prs_user_synced_deleted ON training.personal_records (user_id, synced_at) WHERE deleted;

CREATE TABLE training.user_exercise_settings (
    id             uuid PRIMARY KEY,
    user_id        text NOT NULL REFERENCES identity.users (id) ON DELETE CASCADE,
    exercise_id    uuid NOT NULL REFERENCES catalog.exercises (id) ON DELETE RESTRICT,
    rest_seconds   smallint,
    rep_min        smallint,
    rep_max        smallint,
    increment_kg   numeric(4, 2),                          -- overrides the default 2.5 / 5 kg rule
    updated_at     timestamptz NOT NULL DEFAULT now(),
    server_version bigint NOT NULL,
    deleted        boolean NOT NULL DEFAULT false,
    synced_at      timestamptz NOT NULL DEFAULT now(),
    created_at     timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT user_exercise_settings_user_exercise_key UNIQUE (user_id, exercise_id)
);
CREATE INDEX ix_ues_user_version ON training.user_exercise_settings (user_id, server_version);
CREATE INDEX ix_ues_user_synced_deleted ON training.user_exercise_settings (user_id, synced_at) WHERE deleted;

CREATE TRIGGER stamp_server_version BEFORE INSERT OR UPDATE ON training.workouts
    FOR EACH ROW EXECUTE FUNCTION sync.stamp_server_version();
CREATE TRIGGER stamp_server_version BEFORE INSERT OR UPDATE ON training.workout_exercises
    FOR EACH ROW EXECUTE FUNCTION sync.stamp_server_version();
CREATE TRIGGER stamp_server_version BEFORE INSERT OR UPDATE ON training.sets
    FOR EACH ROW EXECUTE FUNCTION sync.stamp_server_version();
CREATE TRIGGER stamp_server_version BEFORE INSERT OR UPDATE ON training.personal_records
    FOR EACH ROW EXECUTE FUNCTION sync.stamp_server_version();
CREATE TRIGGER stamp_server_version BEFORE INSERT OR UPDATE ON training.user_exercise_settings
    FOR EACH ROW EXECUTE FUNCTION sync.stamp_server_version();

-- Makes pushes idempotent: a change the server already applied is skipped when the phone retries it.
CREATE TABLE sync.applied_changes (
    user_id    text NOT NULL REFERENCES identity.users (id) ON DELETE CASCADE,
    change_id  uuid NOT NULL,                              -- generated per change on the phone
    created_at timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (user_id, change_id)
);
CREATE INDEX ix_applied_changes_created_at ON sync.applied_changes (created_at); -- purge

-- One row. A pull with 0 < since < min_valid_version answers "full resync required".
CREATE TABLE sync.purge_state (
    id                smallint PRIMARY KEY CHECK (id = 1),
    min_valid_version bigint NOT NULL DEFAULT 0,
    created_at        timestamptz NOT NULL DEFAULT now(),
    updated_at        timestamptz NOT NULL DEFAULT now()
);
INSERT INTO sync.purge_state (id) VALUES (1);

-- The nightly cleanup (scheduled by the worker, M19): deletes tombstones older than tombstone_days and
-- applied_changes older than applied_days. It first raises min_valid_version to the highest purged version, so a
-- phone that could have missed one of them downloads everything again. Returns the number of rows deleted.
CREATE FUNCTION sync.purge(tombstone_days int DEFAULT 90, applied_days int DEFAULT 30) RETURNS bigint
LANGUAGE plpgsql AS $$
DECLARE
    tombstone_cutoff timestamptz := now() - make_interval(days => tombstone_days);
    purged_max       bigint;
    total            bigint := 0;
    n                bigint;
BEGIN
    SELECT max(v) INTO purged_max FROM (
        SELECT max(server_version) FROM training.workouts WHERE deleted AND synced_at < tombstone_cutoff
        UNION ALL
        SELECT max(server_version) FROM training.workout_exercises WHERE deleted AND synced_at < tombstone_cutoff
        UNION ALL
        SELECT max(server_version) FROM training.sets WHERE deleted AND synced_at < tombstone_cutoff
        UNION ALL
        SELECT max(server_version) FROM training.personal_records WHERE deleted AND synced_at < tombstone_cutoff
        UNION ALL
        SELECT max(server_version) FROM training.user_exercise_settings
            WHERE deleted AND synced_at < tombstone_cutoff
    ) AS purged (v);

    IF purged_max IS NOT NULL THEN
        UPDATE sync.purge_state
            SET min_valid_version = greatest(min_valid_version, purged_max), updated_at = now()
            WHERE id = 1;
    END IF;

    -- Children first, so their own tombstones are counted before a parent's cascade would remove them.
    DELETE FROM training.sets WHERE deleted AND synced_at < tombstone_cutoff;
    GET DIAGNOSTICS n = ROW_COUNT; total := total + n;
    DELETE FROM training.workout_exercises WHERE deleted AND synced_at < tombstone_cutoff;
    GET DIAGNOSTICS n = ROW_COUNT; total := total + n;
    DELETE FROM training.workouts WHERE deleted AND synced_at < tombstone_cutoff;
    GET DIAGNOSTICS n = ROW_COUNT; total := total + n;
    DELETE FROM training.personal_records WHERE deleted AND synced_at < tombstone_cutoff;
    GET DIAGNOSTICS n = ROW_COUNT; total := total + n;
    DELETE FROM training.user_exercise_settings WHERE deleted AND synced_at < tombstone_cutoff;
    GET DIAGNOSTICS n = ROW_COUNT; total := total + n;
    DELETE FROM sync.applied_changes WHERE created_at < now() - make_interval(days => applied_days);
    GET DIAGNOSTICS n = ROW_COUNT; total := total + n;

    RETURN total;
END
$$;

-- Rights (Database Design, "Roles"). The API never deletes training rows: a delete is a tombstone, so other
-- phones hear about it. It reads the sequence's last value to spot a cursor from another database.
-- The worker runs the purge (with its own rights: it needs DELETE here and UPDATE on purge_state). The privacy job
-- deletes. app_readonly and app_admin get nothing: personal data.
GRANT USAGE ON SCHEMA training, sync TO app_api, app_worker, app_privacy;

GRANT SELECT, INSERT, UPDATE ON ALL TABLES IN SCHEMA training TO app_api;
GRANT SELECT, DELETE ON ALL TABLES IN SCHEMA training TO app_worker, app_privacy;
GRANT USAGE, SELECT ON SEQUENCE sync.server_version_seq TO app_api;

GRANT SELECT, INSERT ON sync.applied_changes TO app_api;
GRANT SELECT, DELETE ON sync.applied_changes TO app_worker, app_privacy;
GRANT SELECT ON sync.purge_state TO app_api;
GRANT SELECT, UPDATE ON sync.purge_state TO app_worker;

-- Functions are executable by everyone by default; only the worker may purge.
REVOKE EXECUTE ON FUNCTION sync.purge(int, int) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION sync.purge(int, int) TO app_worker;

-- Tables added later get the same rights automatically (see V002 for how default privileges work).
ALTER DEFAULT PRIVILEGES IN SCHEMA training GRANT SELECT, INSERT, UPDATE ON TABLES TO app_api;
ALTER DEFAULT PRIVILEGES IN SCHEMA training GRANT SELECT, DELETE ON TABLES TO app_worker, app_privacy;
ALTER DEFAULT PRIVILEGES IN SCHEMA sync GRANT SELECT ON TABLES TO app_api;
ALTER DEFAULT PRIVILEGES IN SCHEMA sync GRANT SELECT, DELETE ON TABLES TO app_worker, app_privacy;
