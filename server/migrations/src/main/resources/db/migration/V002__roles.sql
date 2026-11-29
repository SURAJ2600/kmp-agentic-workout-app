-- Database roles: one per service, each with only the rights it needs (Database Design, "Roles").
--   app_owner    Flyway migrate job only: owns schemas and tables, runs DDL
--   app_api      API service: read/write user rows, never DDL
--   app_admin    Admin service: read users, no writes here
--   app_worker   Worker service: like app_api (plus its own extra rights in later migrations)
--   app_privacy  Privacy job: deletes user rows
--   app_readonly You, for ad-hoc analysis: no personal tables
--
-- Locally, infra/local/initdb/01-roles.sh already created these as LOGIN roles with passwords (and app_owner is the
-- container's superuser). On Cloud SQL they are group roles that IAM users join. So only create what is missing,
-- as NOLOGIN group roles: re-running this file, or running it where the roles exist, changes nothing.
DO $$
DECLARE
    role_name text;
BEGIN
    FOREACH role_name IN ARRAY ARRAY['app_owner', 'app_api', 'app_admin', 'app_worker', 'app_privacy', 'app_readonly']
    LOOP
        IF NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = role_name) THEN
            EXECUTE format('CREATE ROLE %I NOLOGIN', role_name);
        END IF;
    END LOOP;
END
$$;

-- identity schema: users are personal data, so app_readonly gets nothing.
GRANT USAGE ON SCHEMA identity TO app_api, app_admin, app_worker, app_privacy;

GRANT SELECT, INSERT, UPDATE ON identity.users TO app_api, app_worker;
GRANT SELECT ON identity.users TO app_admin;
GRANT SELECT, DELETE ON identity.users TO app_privacy; -- SELECT so `DELETE ... WHERE id = ?` can find the row

-- Tables that later migrations add to identity get the same rights automatically. This applies to tables created
-- by the role running the migration (app_owner, or the container superuser in tests).
ALTER DEFAULT PRIVILEGES IN SCHEMA identity GRANT SELECT, INSERT, UPDATE ON TABLES TO app_api, app_worker;
ALTER DEFAULT PRIVILEGES IN SCHEMA identity GRANT SELECT ON TABLES TO app_admin;
ALTER DEFAULT PRIVILEGES IN SCHEMA identity GRANT SELECT, DELETE ON TABLES TO app_privacy;
