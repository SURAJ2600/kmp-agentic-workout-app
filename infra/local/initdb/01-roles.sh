#!/usr/bin/env bash
# Creates the services' LOGIN roles for local Postgres, with passwords from env vars (infra/local/.env):
# APP_API_PASSWORD for app_api (the API's login, see server/api application.conf) and APP_ROLE_PASSWORD for
# every other role here (throwaway local passwords; only app_api is used by a running service so far).
# Postgres' Docker image runs this ONCE, on the first start with an empty data volume
# (files in /docker-entrypoint-initdb.d). To re-run it: docker compose -f infra/local/docker-compose.yml down -v
#
# Locally the roles log in with passwords; on Cloud SQL they are group roles for IAM users (no passwords).
# The owner (app_owner) is the container's POSTGRES_USER. What each role may do (and the full role list, used on
# Cloud SQL) lives in the Flyway migration V002__roles.sql, which creates any role that is still missing, so the
# same migrations work in both places. Tests (DatabaseIT) mount this same file into Testcontainers.
set -euo pipefail

# psql variables (:'name') quote the passwords safely, so no password can break or inject SQL.
psql -v ON_ERROR_STOP=1 --username "$POSTGRES_USER" --dbname "$POSTGRES_DB" \
    -v api_pw="${APP_API_PASSWORD:?APP_API_PASSWORD is not set}" \
    -v role_pw="${APP_ROLE_PASSWORD:?APP_ROLE_PASSWORD is not set}" <<'SQL'
CREATE ROLE app_api      LOGIN PASSWORD :'api_pw';
CREATE ROLE app_admin    LOGIN PASSWORD :'role_pw';
CREATE ROLE app_worker   LOGIN PASSWORD :'role_pw';
CREATE ROLE app_privacy  LOGIN PASSWORD :'role_pw';
CREATE ROLE app_readonly LOGIN PASSWORD :'role_pw';
SQL
