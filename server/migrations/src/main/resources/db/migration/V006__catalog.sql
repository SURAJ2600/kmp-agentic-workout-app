-- M03 catalog: the exercise library and program templates (Database Design, "Catalog schema"), edited in the admin
-- panel and shipped to phones by catalog version.
--
-- Draft vs published: a never-published row (status 'draft', catalog_version 0) is edited in its columns directly.
-- Edits to a published or hidden row go into `pending` (a JSON object of column -> new value) so phones keep seeing
-- the published values; Publish copies `pending` into the columns, stamps the new catalog_version and clears it.
-- A draft is published the same way, by putting {"status": "published"} into its pending.
-- Nothing in the catalog is soft-deleted: "hidden" is a status, and hidden rows still go to phones so they can
-- remove the exercise from the library (old workouts keep their reference).
-- Additions to the design: `pending` on exercises and programs, updated_at on exercise_media and program_items
-- (reordering changes their rows), created_at on program_items and catalog_versions, CHECKs on body_part,
-- catalog_version and the jsonb shapes.

CREATE EXTENSION IF NOT EXISTS pg_trgm; -- trigram index: fast "contains" search on exercise names in the admin panel

CREATE SCHEMA IF NOT EXISTS catalog;

CREATE TABLE catalog.exercises (
    id                   uuid PRIMARY KEY,
    slug                 text NOT NULL UNIQUE,                 -- stable key, e.g. 'barbell-bench-press'
    source_key           text UNIQUE,                          -- original dataset id, for re-imports
    name                 text NOT NULL,
    body_part            text NOT NULL CHECK (body_part IN ('chest', 'back', 'shoulders', 'arms', 'legs', 'core',
                                                            'full_body', 'cardio')),
    ppl_tag              text CHECK (ppl_tag IN ('push', 'pull', 'legs', 'core', 'cardio', 'full_body')),
    primary_muscles      text[] NOT NULL DEFAULT '{}',
    secondary_muscles    text[] NOT NULL DEFAULT '{}',
    equipment            text NOT NULL,                        -- fixed vocabulary shared with photo analysis
    level                text NOT NULL CHECK (level IN ('beginner', 'intermediate', 'expert')),
    category             text NOT NULL,                        -- strength, stretching, plyometrics, cardio, ...
    force                text CHECK (force IN ('push', 'pull', 'static')),
    mechanic             text CHECK (mechanic IN ('compound', 'isolation')),
    met                  numeric(4, 1),                        -- calorie estimate factor
    default_rest_seconds smallint NOT NULL DEFAULT 90 CHECK (default_rest_seconds >= 0),
    instructions         jsonb NOT NULL DEFAULT '[]' CHECK (jsonb_typeof(instructions) = 'array'), -- ordered steps
    contraindications    text[] NOT NULL DEFAULT '{}',         -- joints/muscles at risk: 'lower_back', 'knee', ...
    alternative_ids      uuid[] NOT NULL DEFAULT '{}',         -- suggested swaps
    status               text NOT NULL DEFAULT 'draft' CHECK (status IN ('draft', 'published', 'hidden')),
    featured             boolean NOT NULL DEFAULT false,
    catalog_version      bigint NOT NULL DEFAULT 0,            -- version in which this row last changed; 0 = never
    pending              jsonb CHECK (jsonb_typeof(pending) = 'object'), -- unpublished edits; NULL = none
    created_at           timestamptz NOT NULL DEFAULT now(),
    updated_at           timestamptz NOT NULL DEFAULT now(),
    -- Only the publish step moves a row out of draft, and it stamps a real version at the same time.
    CONSTRAINT exercises_version_check CHECK ((status = 'draft') = (catalog_version = 0))
);
CREATE INDEX ix_exercises_status_body ON catalog.exercises (status, body_part);
CREATE INDEX ix_exercises_version ON catalog.exercises (catalog_version);
CREATE INDEX ix_exercises_name_trgm ON catalog.exercises USING gin (name gin_trgm_ops);
CREATE INDEX ix_exercises_muscles ON catalog.exercises USING gin (primary_muscles);
CREATE INDEX ix_exercises_pending ON catalog.exercises (id) WHERE pending IS NOT NULL; -- "k changes" to publish

CREATE TABLE catalog.exercise_media (
    id          uuid PRIMARY KEY,
    exercise_id uuid NOT NULL REFERENCES catalog.exercises (id) ON DELETE CASCADE,
    kind        text NOT NULL DEFAULT 'image' CHECK (kind IN ('image', 'video')),
    object_path text NOT NULL,                                 -- relative media path; URL = media base URL + path
    position    smallint NOT NULL CHECK (position >= 0),
    created_at  timestamptz NOT NULL DEFAULT now(),
    updated_at  timestamptz NOT NULL DEFAULT now(),
    -- Deferred: a reorder may swap two positions inside one transaction; the check runs at commit.
    CONSTRAINT exercise_media_position_key UNIQUE (exercise_id, position) DEFERRABLE INITIALLY DEFERRED
);

CREATE TABLE catalog.programs (
    id              uuid PRIMARY KEY,
    slug            text NOT NULL UNIQUE,
    name            text NOT NULL,
    split           text NOT NULL CHECK (split IN ('push', 'pull', 'legs', 'upper', 'lower', 'full_body')),
    level           text NOT NULL CHECK (level IN ('beginner', 'intermediate')),
    location_type   text NOT NULL CHECK (location_type IN ('full_gym', 'home_dumbbells', 'bodyweight')),
    description     text,
    status          text NOT NULL DEFAULT 'draft' CHECK (status IN ('draft', 'published', 'hidden')),
    catalog_version bigint NOT NULL DEFAULT 0,
    pending         jsonb CHECK (jsonb_typeof(pending) = 'object'),
    created_at      timestamptz NOT NULL DEFAULT now(),
    updated_at      timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT programs_version_check CHECK ((status = 'draft') = (catalog_version = 0))
);
CREATE INDEX ix_programs_version ON catalog.programs (catalog_version);
CREATE INDEX ix_programs_pending ON catalog.programs (id) WHERE pending IS NOT NULL;

CREATE TABLE catalog.program_items (
    id           uuid PRIMARY KEY,
    program_id   uuid NOT NULL REFERENCES catalog.programs (id) ON DELETE CASCADE,
    exercise_id  uuid NOT NULL REFERENCES catalog.exercises (id) ON DELETE RESTRICT,
    position     smallint NOT NULL CHECK (position >= 0),
    sets         smallint NOT NULL CHECK (sets BETWEEN 1 AND 10),
    rep_min      smallint NOT NULL,
    rep_max      smallint NOT NULL,
    rest_seconds smallint CHECK (rest_seconds >= 0),
    created_at   timestamptz NOT NULL DEFAULT now(),
    updated_at   timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT program_items_rep_max_check CHECK (rep_max >= rep_min),
    CONSTRAINT program_items_position_key UNIQUE (program_id, position) DEFERRABLE INITIALLY DEFERRED
);
-- "Is this exercise used by a program?" (hiding one that is, is blocked in the admin panel).
CREATE INDEX ix_program_items_exercise ON catalog.program_items (exercise_id);

-- One row per Publish. version is what phones send back as ?since=.
CREATE TABLE catalog.catalog_versions (
    version      bigserial PRIMARY KEY,
    published_by uuid,                                         -- admin.admin_users id (no FK: admin is V007)
    note         text,
    published_at timestamptz NOT NULL DEFAULT now(),
    created_at   timestamptz NOT NULL DEFAULT now()
);

-- Rights (Database Design, "Roles"): the API, the worker and you (app_readonly) only read the catalog; the admin
-- service writes it. Exercises are never deleted (old workouts point at them): hide them instead.
GRANT USAGE ON SCHEMA catalog TO app_api, app_worker, app_readonly, app_admin;
GRANT SELECT ON ALL TABLES IN SCHEMA catalog TO app_api, app_worker, app_readonly;
GRANT SELECT, INSERT, UPDATE, DELETE ON ALL TABLES IN SCHEMA catalog TO app_admin;
REVOKE DELETE ON catalog.exercises FROM app_admin;
GRANT USAGE ON SEQUENCE catalog.catalog_versions_version_seq TO app_admin; -- Publish inserts a version row

-- Catalog tables added later get the same rights automatically (see V002 for how default privileges work).
ALTER DEFAULT PRIVILEGES IN SCHEMA catalog GRANT SELECT ON TABLES TO app_api, app_worker, app_readonly;
ALTER DEFAULT PRIVILEGES IN SCHEMA catalog GRANT SELECT, INSERT, UPDATE, DELETE ON TABLES TO app_admin;
ALTER DEFAULT PRIVILEGES IN SCHEMA catalog GRANT USAGE ON SEQUENCES TO app_admin;
