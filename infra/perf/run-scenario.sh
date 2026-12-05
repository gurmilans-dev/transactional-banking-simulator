#!/usr/bin/env bash
# Runs one k6 scenario of infra/perf/k6 against the perf backend and collects what the report needs,
# in infra/perf/results/<tag>-<scenario>/ (ignored by Git):
#   k6.csv.gz, k6.log      every request, and k6's own summary
#   before.prom, after.prom the backend's counters around the run (exact differences)
#   statements.txt          the costliest SQL statements of the run (pg_stat_statements)
#   pool.txt                connections in use and waiting, as sampled by Prometheus (if running)
#   outbox.txt              how long the asynchronous side took to catch up after the run
#   invariants.txt          the accounting checks of sql/invariants.sql, after the run
#   report.md               the tables of the report (analyse.mjs)
#
# Usage, from the repository root: infra/perf/run-scenario.sh <scenario> [tag]
#   for example: infra/perf/run-scenario.sh b-transfers
# Needs k6 (or K6=<path to k6>), node and docker; the perf database and the perf backend running.
set -Eeuo pipefail

root="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
scenario="${1:?usage: run-scenario.sh <scenario> [tag]}"
# Letters and digits only: the tag goes into transfer descriptions, where '-' separates the key.
tag="${2:-$(date +%Y%m%d%H%M%S)}"
k6="${K6:-k6}"
management="${BANKINGSIM_PERF_MANAGEMENT_URL:-http://127.0.0.1:8093}"
prometheus="${BANKINGSIM_PROMETHEUS_URL:-http://127.0.0.1:9090}"
db="bankingsim-perf-perf-db-1"
out="$root/infra/perf/results/$tag-$scenario"
mkdir -p "$out"

sql() { docker exec -i "$db" psql -U postgres -d bankingsim -v ON_ERROR_STOP=1 "$@"; }

# Only ever the load-test database (DI-31): the run stops here on any database without the mark.
if [[ "$(sql -Atc "SELECT current_setting('bankingsim.environment', true)")" != "perf" ]]; then
    echo "The database of $db is not marked as a performance database: refusing to run." >&2
    exit 1
fi

cgroup() { docker exec "$db" sh -c "awk '/^usage_usec/ {print \$2}' /sys/fs/cgroup/cpu.stat"; }
# Inside sh -c: Git Bash on Windows would rewrite a bare /sys/... argument into a Windows path.
memory_peak() { docker exec "$db" sh -c "cat /sys/fs/cgroup/memory.peak"; }

sql -Atqc "SELECT pg_stat_statements_reset()" > /dev/null
curl -fsS "$management/actuator/prometheus" > "$out/before.prom"
cpu_before="$(cgroup)"
start="$(date +%s)"

set +e
BANKINGSIM_PERF_RUN="$tag" "$k6" run --quiet --out "csv=$out/k6.csv.gz" "$root/infra/perf/k6/$scenario.js" 2>&1 | tee "$out/k6.log"
k6_status=${PIPESTATUS[0]}
set -e

end="$(date +%s)"
curl -fsS "$management/actuator/prometheus" > "$out/after.prom"
echo "$cpu_before $(cgroup) $(memory_peak)" > "$out/cpu-db.txt"
echo "$start $end" > "$out/wall.txt"

# The asynchronous side (outbox, analytics projection) must catch up after the load: the queue is
# sampled every 2 s, for at most 5 minutes, so the report has the drain rate, not an impression.
pending=-1
: > "$out/outbox-drain.txt"
for waited in $(seq 0 2 300); do
    pending="$(sql -Atc "SELECT count(*) FROM platform.outbox_delivery WHERE status = 'PENDING'")"
    echo "$waited $pending" >> "$out/outbox-drain.txt"
    [[ "$pending" == "0" ]] && break
    sleep 2
done
first_pending="$(head -1 "$out/outbox-drain.txt" | cut -d' ' -f2)"
echo "Outbox after the run: $first_pending pending when the load ended, $pending after ${waited} s" \
    "($(( waited > 0 ? (first_pending - pending) / waited : 0 )) deliveries/s)" | tee "$out/outbox.txt"

sql -c "SELECT calls, round(total_exec_time) AS total_ms, round(mean_exec_time::numeric, 3) AS mean_ms,
               round(max_exec_time::numeric, 1) AS max_ms, rows,
               left(regexp_replace(query, '\s+', ' ', 'g'), 150) AS query
        FROM pg_stat_statements
        WHERE dbid = (SELECT oid FROM pg_database WHERE datname = 'bankingsim')
        ORDER BY total_exec_time DESC LIMIT 15" > "$out/statements.txt"

# Sampled every 15 s by Prometheus: a peak shorter than that can be missed (stated in the report).
window="$((end - start))s"
{
    for query in "max_over_time(hikaricp_connections_active{stack=\"perf\"}[$window])" \
                 "max_over_time(hikaricp_connections_pending{stack=\"perf\"}[$window])"; do
        printf '%s = ' "$query"
        curl -fsS --get "$prometheus/api/v1/query" --data-urlencode "query=$query" --data-urlencode "time=$end" \
            | node -e "let s='';process.stdin.on('data',d=>s+=d).on('end',()=>{const r=JSON.parse(s).data.result;console.log(r.length?r[0].value[1]:'no sample')})" \
            || echo "Prometheus not reachable"
    done
} > "$out/pool.txt"

sql < "$root/infra/perf/sql/invariants.sql" > "$out/invariants.txt"
node "$root/infra/perf/analyse.mjs" "$out" > "$out/report.md"

cat "$out/report.md" "$out/pool.txt" "$out/invariants.txt"
echo "Results in $out (k6 exit status $k6_status)"
exit "$k6_status"
