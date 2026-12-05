# Load tests (M10)

The scenarios behind the [performance report](../../docs/PERFORMANCE_REPORT.md) (in Italian), and how to
run them again.

The load tests never touch the development database. They run against a database of their own, in a
separate Compose project (`bankingsim-perf`), and that database is marked as a load-test database. The
load-test seed and the volume loader refuse any database without the mark (`PerfDatabaseGuardIT`).

```bash
# 1. The load-test database (127.0.0.1:5442, throwaway passwords, synthetic data only).
docker compose -f infra/perf/compose.yaml up -d --wait

# 2. The backend with the "perf" profile on 8083 (management 8093, stack "perf" in Grafana).
#    The first start migrates the database and creates perf-001…100@bankingsim.test and two "hot"
#    accounts. Every start ends with a reconciliation in the log.
#    BANKINGSIM_PERF_JFR=<file.jfr> adds Java Flight Recorder.
infra/perf/run-perf-backend.sh

# 3. One scenario at a time (k6 v2.3.0 or later; K6=<path> if k6 is not on the PATH).
#    Results, counters, invariants and the slowest statements go to infra/perf/results/<tag>-<scenario>/,
#    which Git ignores.
infra/perf/run-scenario.sh b-transfers   # B: independent transfers, then 50 virtual users (NFR-P3)
infra/perf/run-scenario.sh a-reads       # A: reads and sign-ins (after B, so there are pages to read)
infra/perf/run-scenario.sh c-contention  # C: hot accounts, crossed transfers, bystanders (DI-23)
infra/perf/run-scenario.sh d-idempotency # D: the same key, concurrently

# 4. Volume and execution plans. Stop the perf backend first: the loader refuses to run otherwise.
docker exec -i bankingsim-perf-perf-db-1 psql -U postgres -d bankingsim -v transfers=2500000 -v batch=250000 < infra/perf/sql/volume-load.sql
docker exec -i bankingsim-perf-perf-db-1 psql -U postgres -d bankingsim < infra/perf/sql/explain.sql

# 5. Start again from the same state. This deletes only the load-test database.
docker compose -f infra/perf/compose.yaml down -v
```

- Each run stops by itself when more than 1% of the answers are unexpected.
- After each scenario, [`sql/invariants.sql`](sql/invariants.sql) runs 12 accounting checks in one
  `REPEATABLE READ` snapshot.
- Pool experiment: `SPRING_DATASOURCE_HIKARI_MAXIMUMPOOLSIZE=20 infra/perf/run-perf-backend.sh`, on a
  reset database.
- To start the backend on the volume without the analytics backfill:
  `BANKINGSIM_ANALYTICS_BACKFILLONSTARTUP=false`.

Run the scenarios on a quiet machine and compare only runs with the same configuration. The k6 scripts
refuse any target other than `127.0.0.1` or `localhost`: never point them at a service you do not own.

| File | Role |
|---|---|
| [`k6/`](k6) | The four scenarios and their shared helpers |
| [`run-scenario.sh`](run-scenario.sh) | Runs one scenario, takes counters before and after, runs the invariants, collects `pg_stat_statements` |
| [`analyse.mjs`](analyse.mjs) | Turns the raw k6 output into the tables of the report |
| [`sql/`](sql) | Invariant checks, the volume loader, the execution plans |
| [`compose.yaml`](compose.yaml), [`postgres/`](postgres) | The marked load-test database |
