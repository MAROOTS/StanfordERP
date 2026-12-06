-- Mirrors infra/postgres/init/01-roles.sh for Testcontainers. Test-only passwords.
CREATE ROLE stanford_migrator LOGIN PASSWORD 'migrator_test' NOSUPERUSER NOBYPASSRLS NOCREATEDB NOCREATEROLE;
CREATE ROLE stanford_app      LOGIN PASSWORD 'app_test'      NOSUPERUSER NOBYPASSRLS NOCREATEDB NOCREATEROLE;
GRANT CONNECT ON DATABASE stanforderp TO stanford_app;
GRANT CREATE  ON DATABASE stanforderp TO stanford_migrator;