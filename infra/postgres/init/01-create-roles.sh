#!/usr/bin/env bash
#
# Creates the FlowBank roles and database. Runs as the PostgreSQL superuser, and only once:
# docker-entrypoint.sh executes /docker-entrypoint-initdb.d/* only when the data directory is
# empty. On every later start this file is ignored, so changing a password in .env afterwards
# has no effect until the volume is recreated (docker compose down -v).
#
# The same file initialises the Testcontainers database used by the integration tests.
#
# Levels of responsibility:
#   - this script:  roles (cluster level) and the database with its privileges;
#   - Flyway (V1):  schemas, created by flowbank_owner, plus USAGE for flowbank_app;
#   - later migrations: tables and other objects, each with explicit GRANTs to flowbank_app.

set -Eeuo pipefail

: "${FLOWBANK_DB_OWNER_PASSWORD:?FLOWBANK_DB_OWNER_PASSWORD must be set}"
: "${FLOWBANK_DB_APP_PASSWORD:?FLOWBANK_DB_APP_PASSWORD must be set}"

# The entrypoint creates POSTGRES_DB (default: the superuser's name) before running this script.
# If it were 'flowbank', the database would already exist, owned by the superuser.
if [ "${POSTGRES_DB:-}" = 'flowbank' ]; then
    echo "POSTGRES_DB must not be 'flowbank': this script creates that database, owned by flowbank_owner." >&2
    exit 1
fi

# The passwords are read from the environment by psql itself (\getenv) and inserted as quoted
# literals (:'name'): they never appear on a command line or inside the SQL text of this file.
psql -v ON_ERROR_STOP=1 --no-psqlrc --no-password \
     --username "$POSTGRES_USER" --dbname postgres <<'EOSQL'
\getenv owner_password FLOWBANK_DB_OWNER_PASSWORD
\getenv app_password FLOWBANK_DB_APP_PASSWORD

-- The NO... attributes are the defaults; they are written out so the intent is visible.
-- flowbank_owner owns the database and, through it, the schemas created by the migrations.
CREATE ROLE flowbank_owner
    WITH LOGIN NOSUPERUSER NOCREATEDB NOCREATEROLE NOREPLICATION NOBYPASSRLS
    PASSWORD :'owner_password';

-- flowbank_app is the runtime user: it owns nothing and receives only explicit grants.
CREATE ROLE flowbank_app
    WITH LOGIN NOSUPERUSER NOCREATEDB NOCREATEROLE NOREPLICATION NOBYPASSRLS
    PASSWORD :'app_password';

CREATE DATABASE flowbank OWNER flowbank_owner;

-- By default PUBLIC (every role) may connect to a new database and create temporary tables in it.
-- Remove both, then let only the application connect. The owner keeps its rights as owner.
REVOKE ALL ON DATABASE flowbank FROM PUBLIC;
GRANT CONNECT ON DATABASE flowbank TO flowbank_app;
EOSQL
