#!/usr/bin/env bash
#
# DI-31: marks the database of infra/perf/compose.yaml as a performance database. Runs once, as the
# superuser, after 01-create-roles.sh, when the volume is empty. The perf seed and the volume loader
# refuse any database without this mark, so they can never write into the development database.
#
# Also installs pg_stat_statements (loaded by the server's command line), read as the superuser to
# find the slowest statements after a run.

set -Eeuo pipefail

psql -v ON_ERROR_STOP=1 --no-psqlrc --no-password --username "$POSTGRES_USER" --dbname postgres <<'EOSQL'
ALTER DATABASE bankingsim SET bankingsim.environment = 'perf';
EOSQL

psql -v ON_ERROR_STOP=1 --no-psqlrc --no-password --username "$POSTGRES_USER" --dbname bankingsim <<'EOSQL'
CREATE EXTENSION pg_stat_statements;
EOSQL
