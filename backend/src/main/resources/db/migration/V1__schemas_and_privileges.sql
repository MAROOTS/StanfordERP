-- Runs as stanford_migrator (schema owner). Flyway has already created schema "platform".
CREATE SCHEMA IF NOT EXISTS identity;

GRANT USAGE ON SCHEMA platform, identity TO stanford_app;

-- Every table the migrator creates from now on is readable/writable by the app role.
-- Tables that must be append-only or read-only REVOKE the extra rights explicitly.
ALTER DEFAULT PRIVILEGES IN SCHEMA platform
    GRANT SELECT, INSERT, UPDATE, DELETE ON TABLES TO stanford_app;
ALTER DEFAULT PRIVILEGES IN SCHEMA identity
    GRANT SELECT, INSERT, UPDATE, DELETE ON TABLES TO stanford_app;