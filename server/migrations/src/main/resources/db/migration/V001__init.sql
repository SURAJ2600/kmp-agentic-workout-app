-- First migration: Postgres extensions the app needs, plus the users table.
-- Flyway runs files in version order (V001, V002, ...) once each, and records them in flyway_schema_history.
-- Never edit a migration that has already run anywhere; add a new V00N file instead.

CREATE EXTENSION IF NOT EXISTS citext;   -- case-insensitive text (emails)
CREATE EXTENSION IF NOT EXISTS pgcrypto; -- gen_random_uuid(), hashing
CREATE EXTENSION IF NOT EXISTS vector;   -- pgvector embeddings for the AI coach

CREATE SCHEMA IF NOT EXISTS identity;

CREATE TABLE identity.users (
    id         text PRIMARY KEY,              -- Firebase Auth UID
    email      citext,
    created_at timestamptz NOT NULL DEFAULT now()
);
