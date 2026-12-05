#!/usr/bin/env bash
# Starts the backend with the "perf" profile against the load-test database (infra/perf/compose.yaml),
# on ports of its own, so it runs beside the demo without touching it: application 8083, management
# 8093 (Prometheus reads it as stack "perf"). On the first start Flyway migrates the empty database and
# the perf seed creates the load-test users; every start ends with a reconciliation, in the log.
#
# Optional: BANKINGSIM_PERF_JFR=<file.jfr> records the run with Java Flight Recorder (virtual-thread
# pinning, ADR-0009); BANKINGSIM_PERF_JVM_ARGS adds JVM options; any Spring property can be set as an
# environment variable (for example SPRING_DATASOURCE_HIKARI_MAXIMUMPOOLSIZE=20 for an experiment).
# Usage, from the repository root: infra/perf/run-perf-backend.sh
set -Eeuo pipefail

root="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"

if [[ ! -f "$root/infra/keys/jwt-private.pem" ]]; then
    "$root/infra/scripts/generate-dev-keys.sh"
fi

# The throwaway values of infra/perf/compose.yaml, unless overridden there and here alike.
export BANKINGSIM_DB_PORT="${BANKINGSIM_PERF_DB_PORT:-5442}"
export BANKINGSIM_DB_OWNER_PASSWORD="${BANKINGSIM_PERF_DB_OWNER_PASSWORD:-perf-only-owner}"
export BANKINGSIM_DB_APP_PASSWORD="${BANKINGSIM_PERF_DB_APP_PASSWORD:-perf-only-app}"
export SERVER_PORT="${SERVER_PORT:-8083}"
export BANKINGSIM_MANAGEMENT_PORT="${BANKINGSIM_MANAGEMENT_PORT:-8093}"
export BANKINGSIM_JWT_PRIVATE_KEY="file:../infra/keys/jwt-private.pem"
export BANKINGSIM_JWT_PUBLIC_KEY="file:../infra/keys/jwt-public.pem"

jvm_args="${BANKINGSIM_PERF_JVM_ARGS:-}"
if [[ -n "${BANKINGSIM_PERF_JFR:-}" ]]; then
    jvm_args="$jvm_args -XX:StartFlightRecording=filename=${BANKINGSIM_PERF_JFR},settings=profile,dumponexit=true"
fi

cd "$root/backend"
# optimizedLaunch=false: by default spring-boot:run adds -XX:TieredStopAtLevel=1, which starts faster
# but never compiles hot code with the optimising compiler (C2). Measurements need the full JIT.
exec ./mvnw -q spring-boot:run -Dspring-boot.run.profiles=perf -Dspring-boot.run.optimizedLaunch=false \
    "-Dspring-boot.run.jvmArguments=${jvm_args}"
