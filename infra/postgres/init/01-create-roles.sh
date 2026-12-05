#!/usr/bin/env bash
#
# Creates the roles and the database of the application. Runs as the PostgreSQL superuser, and only once:
# docker-entrypoint.sh executes /docker-entrypoint-initdb.d/* only when the data directory is
# empty. On every later start this file is ignored, so changing a password in .env afterwards
# has no effect until the volume is recreated (docker compose down -v).
#
# The same file initialises the Testcontainers database used by the integration tests.
#
# Levels of responsibility:
#   - this script:  roles (cluster level) and the database with its privileges;
#   - Flyway (V1):  schemas, created by bankingsim_owner, plus USAGE for bankingsim_app;
#   - later migrations: tables and other objects, each with explicit GRANTs to bankingsim_app.

set -Eeuo pipefail

: "${BANKINGSIM_DB_OWNER_PASSWORD:?BANKINGSIM_DB_OWNER_PASSWORD must be set}"
: "${BANKINGSIM_DB_APP_PASSWORD:?BANKINGSIM_DB_APP_PASSWORD must be set}"

# The entrypoint creates POSTGRES_DB (default: the superuser's name) before running this script.
# If it were 'bankingsim', the database would already exist, owned by the superuser.
if [ "${POSTGRES_DB:-}" = 'bankingsim' ]; then
    echo "POSTGRES_DB must not be 'bankingsim': this script creates that database, owned by bankingsim_owner." >&2
    exit 1
fi

# The passwords are read from the environment by psql itself (\getenv) and inserted as quoted
# literals (:'name'): they never appear on a command line or inside the SQL text of this file.
psql -v ON_ERROR_STOP=1 --no-psqlrc --no-password \
     --username "$POSTGRES_USER" --dbname postgres <<'EOSQL'
\getenv owner_password BANKINGSIM_DB_OWNER_PASSWORD
\getenv app_password BANKINGSIM_DB_APP_PASSWORD

-- The NO... attributes are the defaults; they are written out so the intent is visible.
-- bankingsim_owner owns the database and, through it, the schemas created by the migrations.
CREATE ROLE bankingsim_owner
    WITH LOGIN NOSUPERUSER NOCREATEDB NOCREATEROLE NOREPLICATION NOBYPASSRLS
    PASSWORD :'owner_password';

-- bankingsim_app is the runtime user: it owns nothing and receives only explicit grants.
CREATE ROLE bankingsim_app
    WITH LOGIN NOSUPERUSER NOCREATEDB NOCREATEROLE NOREPLICATION NOBYPASSRLS
    PASSWORD :'app_password';

CREATE DATABASE bankingsim OWNER bankingsim_owner;

-- By default PUBLIC (every role) may connect to a new database and create temporary tables in it.
-- Remove both, then let only the application connect. The owner keeps its rights as owner.
REVOKE ALL ON DATABASE bankingsim FROM PUBLIC;
GRANT CONNECT ON DATABASE bankingsim TO bankingsim_app;
EOSQL
