# Transactional Banking Simulator — Measurement report (M10)

Measured in November 2026, on a laptop. Every number was measured, in the environment described.
No number applies to a production server: compare only rows with the same configuration.

**M10 status: partial.** What is missing is in [section 10](#10-what-is-missing-to-close-m10).

## 1. Summary

- **Correctness under load: no violations.** After every scenario the 12 accounting checks return 0 and the application's reconciliation returns `PASSED`, including on 5.08 million entries. Examples:
  - an account holding €100.00 hit by 600 concurrent €1.00 withdrawals accepts **exactly 100**;
  - 1,045 idempotency keys, each sent 9 times (8 in parallel), produce **1,045 transfers**;
  - no deadlock between crossed transfers.
- **NFR-P3 met in this environment:** p95 of `POST /transfers` with 50 virtual users = **264 ms**, below the provisional 300 ms threshold, at 271 transfers per second. p99: 351 ms.
- **The main problem measured is DI-23.** A hot account takes over the connection pool and degrades requests on independent accounts:
  - p95 of 1.6 s already at 50 transfers per second to the hot account;
  - during the burst, `503` on 201 of the 532 bystander requests (38%): 169 of 266 transfers (64%) and 32 of 266 reads (12%), see the table in §5.1.
  - A bigger pool (20) makes the picture **worse**. What is needed is the write concurrency limit planned by DI-23, not yet implemented.
- **One defect found and fixed:** when it could not get a connection from the pool, the API answered `500` instead of the `503` with `Retry-After` required by the architecture (§10.3).
- **The unfiltered statement does not depend on depth** (NFR-P1): about 0.6–0.9 ms at any page of 2 million movements. Rare filters and remote periods cost 0.45–0.63 s instead (DI-30). The candidate index brings them to 0.6 ms, but its write cost is not measured: it is a proposal, not a change.
- **Startup with volume:** the projection backfill re-reads the whole ledger at every start. At 5 million entries that is about 71 minutes of startup, during which the application is not ready. It was a limit already noted in the code; the watermark is still to be done.

## 2. Environment

| Component | Value |
|---|---|
| Machine | Laptop, AMD Ryzen AI 7 350 (8 cores, 16 threads), 31 GB RAM, NVMe Micron 512 GB, on mains power, "Balanced" power plan |
| System | Windows 11 Home 10.0.26300 |
| Docker | Docker Desktop, engine 29.5.3, WSL2 VM (kernel 6.18) with 16 CPUs and 15.2 GiB, no per-container limits |
| PostgreSQL | 18.7 in a container, the image's default configuration (`shared_buffers` 128 MB, `max_connections` 100), plus `pg_stat_statements` and `track_io_timing` |
| Backend | Temurin 21.0.11, Spring Boot 4.1.2, virtual threads, started with `spring-boot:run` and `optimizedLaunch=false` (C2 compiler active), default heap, HikariCP with 10 connections and a 2 s maximum wait, Java Flight Recorder (`profile`) |
| Load generator | k6 v2.3.0 (official binary, checksum verified), on the same machine |
| Metrics | Micrometer, Prometheus v3.5.0 (scrape every 15 s), Grafana 12.1.1 |

**Limits of the environment, to keep in mind for every number:**

- k6, the JVM and PostgreSQL share the same CPU. The JVM used 0.6–1.6 cores on average, PostgreSQL 0.4–1.3: neither was saturated.
- Every SQL statement crosses the boundary between Windows and the WSL2 VM. A read holds the connection for about 3 ms for 3–4 statements, while PostgreSQL executes them in 0.03–0.2 ms each: the rest is the round trip.
- A commit in the VM costs about 3.9 ms for a single client (pgbench in the container, sync on a virtual disk).
- On a server with a local network these costs are lower, so the absolute times here are **pessimistic**, while the ratios between configurations are meaningful.
- **A first run of B was discarded.** It took place before a laptop restart and measured times 2–5 times worse with the same configuration, for example p95 217 ms against 45 ms at 100 transfers per second, with a slower outbox as well. The cause was not identified. All the measurements in this report come after the restart.
- One run per configuration: the variance between runs is not estimated (see [§5.5](#55-experiment-pool-size)).

## 3. Isolated environment and data

- **Separate database:** Compose project `bankingsim-perf` ([`infra/perf/compose.yaml`](../infra/perf/compose.yaml)), port 127.0.0.1:5442, its own volume. The development database and the demo users were never touched.
- **Marking (DI-31):** `ALTER DATABASE bankingsim SET bankingsim.environment = 'perf'`, written when the container is created. Where it is checked:
  - the load seed (`PerfSeed`) and the volume loader refuse a database without the mark (`PerfDatabaseGuardIT`);
  - the scenario runner stops if the mark is missing;
  - the application, which does not own the database, cannot write it.
- **Dedicated users:** `perf-001…100@bankingsim.test`, with €100,000.00 each, and two hot accounts `perf-hot-1` and `perf-hot-2`, with €100.00 each. The passwords are synthetic, never real. Created through the ordinary path (sign-up, account opening, deposit), deterministically and idempotently.
- **Reproducibility:** `docker compose -f infra/perf/compose.yaml down -v` deletes only the load database; restarting the backend recreates it identically. The comparison experiments started from a reset database.
- **Volume:** [`sql/volume-load.sql`](../infra/perf/sql/volume-load.sql), set-based SQL on a path different from the application's, as the plan required. Content:
  - **5,076,262 entries** and 2,538,131 transfers on 1,001 accounts plus the 102 from before;
  - the account `vol-whale` has 1,999,985 credits and 20 debits, the skewed distribution of DI-30;
  - it is deterministic, and refuses to start without the mark or with a backend connected.

## 4. Method

- **Open model** (`constant-arrival-rate`): requests start at a fixed rate even if the server slows down, so the latencies do not suffer from *coordinated omission*. The NFR-P3 scenario uses the closed model the requirement asks for instead: 50 virtual users without pauses.
- **Phases:** warm-up, light load, moderate load, then a short stress phase. Each run stops by itself if more than 1% of the responses are unexpected.
- **Every response is classified by meaning:**
  - success or replay;
  - correct refusal (`INSUFFICIENT_FUNDS`, `IDEMPOTENCY_KEY_REUSED`);
  - protective refusal (`503` for the pool or the hash limit, `ACCOUNT_BUSY`);
  - defect, that is any other response.
- **Exact numbers and estimates, kept apart:**
  - k6 counts and the differences of the Micrometer counters before and after: exact;
  - server-side percentiles from the histogram buckets, interpolated like `histogram_quantile`: estimates;
  - connections in use and waiting, sampled by Prometheus every 15 s: a shorter peak can be missed.
- **After every scenario:**
  - [`sql/invariants.sql`](../infra/perf/sql/invariants.sql): 12 checks in one `REPEATABLE READ` snapshot, the five of the reconciliation plus minimum balance, DEBIT/CREDIT totals, idempotency keys, duplicates per key, outbox and projection;
  - the k6 counts compared with the transfers in the database, per scenario;
  - the application's reconciliation when the backend restarts;
  - the most expensive statements from `pg_stat_statements`.

## 5. Results

### 5.1 Summary table

Pool 10. Requests per second achieved; client-side latencies (k6), in ms. "Unexpected" are the responses that indicate a defect. Every `503` counted as protective is expected by the contract (§10.3, ADR-0008).

| Scenario | Phase and offered load | Requests/s | p50 | p95 | p99 | Unexpected | Correct or protective refusals |
|---|---|---:|---:|---:|---:|---:|---|
| B independent transfers | warm-up, 5/s | 4.9 | 28 | 46 | 58 | 0 | — |
| | light, 25/s | 24.6 | 23 | 36 | 48 | 0 | — |
| | moderate, 100/s | 98.4 | 23 | 45 | 99 | 0 | — |
| | **NFR-P3: 50 VU, closed loop** | **270.6** | 169 | **264** | 351 | 0 | — |
| A reads (5 requests per iteration) | warm-up, 10 it/s | 48 | 6.3 | 10 | 22 | 0 | — |
| | light, 40 it/s | 197 | 5.2 | 9 | 12 | 0 | — |
| | moderate, 120 it/s | 589 | 5.0 | 164 | 643 | 0 | — |
| | stress, 300 it/s | 1,203 | 167 | 1,018 | 1,759 | 53 (`500`, now `503`, §8) | — |
| A sign-ins | constant, 4/s | 4 | 62 | 192 | 972 | 0 | — |
| | burst, 60/s | 55 | 75 | 193 | 348 | 0 | 118 `503` (hash limit) |
| C contention | hot account, incoming, 50/s | 50 | 70 | 1,766 | 2,208 | 0 | — |
| | draining a €100 account, 40/s | 33 | 141 | 2,161 | 2,683 | 0 | 501 `INSUFFICIENT_FUNDS` |
| | crossed transfers between two accounts, 20/s | 20 | 39 | 1,595 | 1,969 | 0 | — |
| | bystanders, transfers, 10/s | 9.9 | 38 | 1,563 | 1,979 | 0 | — |
| | bystanders, reads, 10/s | 9.9 | 5.7 | 831 | 983 | 0 | — |
| | burst on the hot account, 200/s | 162 | 3,912 | 4,220 | 4,553 | 0 | 3,277 `503` (pool) |
| | bystanders during the burst, transfers | 7.6 | 3,853 | 4,017 | 4,026 | 0 | 169 `503` of 266 |
| | bystanders during the burst, reads | 7.6 | 1,967 | 2,011 | 2,018 | 0 | 32 `503` of 266 |
| D idempotency | same key, 8 in parallel, 5 keys/s | 39 | 46 | 141 | 225 | 0 | — (2,400 replays) |
| | same key, burst, 25 keys/s | 186 | 73 | 1,287 | 1,594 | 0 | 1 `503` (pool) |
| | different keys, same content | 9.9 | 35 | 108 | 188 | 0 | — |
| | key reused with another amount | 2.0 | 11 | 40 | 64 | 0 | 120 `IDEMPOTENCY_KEY_REUSED` |

State of the database: B starts from a reset database, A follows a run of B, C follows A, D follows C. C and D were run with the backend already fixed for the `503` (§8).

### 5.2 Scenario B — independent transfers

50 disjoint pairs of accounts, €1.00 per transfer, assigned in rotation. Server side, exact counters:

| Measure | Value |
|---|---|
| Transfers posted / k6 `201` responses / transfers in the database | 24,157 / 24,157 / 24,157 |
| Posting duration, mean (estimated p95) | 19.0 ms (30.7 ms) |
| Account lock wait, mean (estimated p95) | 2.9 ms (4.9 ms) |
| Wait for a pool connection, mean | 43.0 ms |
| Connection held, mean | 14.5 ms |
| Pool timeouts | 0 |
| Mean CPU: JVM / PostgreSQL | 1.01 / 0.67 cores |

At 50 virtual users the bottleneck is **the pool**: up to 41 requests waiting in the samples. Posting takes 19 ms, the response to the client 169 ms.

The most expensive statements are all inserts and updates at 0.06–0.19 ms on average (`pg_stat_statements`): no slow query, no N+1.

**Asynchronous projection (NFR-P4).** Outbox queue per phase, sampled by Prometheus:

| Phase | Maximum queued | Oldest event waiting |
|---|---:|---:|
| 5–25 transfers/s | 20 | ≤ 1 s |
| 100 transfers/s | 539 | 5 s |
| 270 transfers/s (pool saturated) | 10,473 | 39 s |

At the end of the load the queue (16,189 deliveries) drained in 134 s, at about 120 deliveries per second. There is a single, sequential worker, and when the pool is saturated it waits for a connection like every request (DI-23). NFR-P4 is met up to 100 transfers per second, not with a saturated pool.

### 5.3 Scenario A — reads and sign-ins

- **Reads:**
  - up to about 200 requests per second, p95 below 12 ms;
  - at 589 requests per second the p50 stays at 5 ms, but the p95 rises to 164 ms: it is the wait for the pool, 70 ms on average, against a hold time of 3 ms;
  - PostgreSQL executes the queries in 0.2–1.3 ms on average: the most expensive are the cash flow (1.32 ms) and spending by category (1.01 ms).
- **Sign-ins:**
  - 4 per second: p95 192 ms, which is the cost of Argon2id (19 MiB, 2 iterations);
  - burst at 55 per second: 118 requests refused immediately with `503`, as expected from the limit of 4 simultaneous hashes;
  - no lockout for failed attempts: the passwords are always correct and the counter counts only failures.
- **Defect found:** in the stress phase, 53 requests without a connection within 2 s received `500 INTERNAL_ERROR` instead of `503` (§8).

### 5.4 Scenario C — contention

- **Correctness:**
  - draining: **100** successful transfers, 501 refused for insufficient funds, final balance 0.00, no negative balance;
  - 1,800 crossed transfers between two accounts, **no deadlock**, thanks to the fixed lock order (ADR-0005);
  - the k6 counts match the database for every sub-scenario: 6,886 to the hot account, 991 by the bystanders, 1,800 crossed, 100 draining.
- **Locks:**
  - mean wait 60 ms, estimated p95 369 ms, p99 685 ms;
  - no `ACCOUNT_BUSY`: the pool timeout (2 s) fires before the lock timeout (3 s), so requests queue on the pool, not on the lock.
- **DI-23, the main result:**
  - every transfer to the hot account holds a connection while it waits for the row lock;
  - at 50 per second the account is already at its limit (serialised, about 20 ms of hold time each) and the bystanders' transfers reach a p95 of 1.6 s;
  - with the burst the pool runs out (3,481 timeouts) and the bystanders receive `503`: 169 of their 266 transfers (64%) and 32 of their 266 reads (12%).
  - **A local problem becomes a general one**, as DI-23 feared.
- **Recovery:** after the burst, the outbox queue (5,110) drained in 44 s.

Screenshots of the `perf` stack over this interval: [technical](performance/c-contention-tecnico.png), [operations](performance/c-contention-operazioni.png). Scenario B: [technical](performance/b-transfers-tecnico.png).

### 5.5 Experiment: pool size

Same scenario, same initial state (reset database), only `maximum-pool-size` changes:

| Measure | Pool 10 | Pool 20 |
|---|---:|---:|
| B, 50 VU: transfers per second | 270.6 | 332.9 (+23%) |
| B, 50 VU: p95 / p99 | 264 / 351 ms | 271 / 477 ms |
| B, 50 VU: PostgreSQL CPU | 0.67 cores | 1.27 cores |
| C, bystanders in the normal phase: p95 transfers / reads | 1,563 / 831 ms | 3,574 / 1,818 ms |
| C, bystanders in the normal phase: `503` | 0 | 36 |
| C, lock wait p95 (estimate) | 369 ms | 1,059 ms |
| C, pool timeouts | 3,481 | 4,056 |
| C, draining | 100 succeeded | 100 succeeded |

- **Conclusion:** a bigger pool gives more throughput when the accounts are independent, but worsens the latency tail (p99). With a hot account it **makes everything worse**: more connections mean more transactions stuck inside PostgreSQL on the same lock. **The pool stays at 10.**
- In the moderate phase of B with pool 20 there were intermittent stalls, with a per-second p95 up to 1.4 s. They are not caused by the pool, which was not saturated at that rate, nor by PostgreSQL checkpoints. They are unexplained, and show that one run per configuration is not enough for fine-grained conclusions.

### 5.6 Scenario D — idempotency

| Check | Result |
|---|---|
| Keys sent 9 times (8 in parallel, then one more) | 1,045 keys → **1,045** transfers in the database, 1,045 first executions |
| Replays | 8,359, all `201` with `Idempotent-Replayed: true` and a body **byte-for-byte identical** to the first response |
| `409 IDEMPOTENCY_IN_PROGRESS` | 0: concurrent requests wait for the key's lock and then receive the replay |
| Same key, different amount | 120 of 120 refused with `422 IDEMPOTENCY_KEY_REUSED`; one transfer per key |
| Different keys, same content | 602 requests → 602 transfers (they are different intentions) |
| Double debits, transfers without a key, transfers claimed by two keys | 0, 0, 0 |

The only non-`201` response is a `503` for the pool during the burst: the client retries it with the same key.

### 5.7 Volume, execution plans and trigger cost

**Loading** 2.5 million transfers in batches of 250,000: 3 min 55 s in total.
- Per batch: 16–27 s of inserts, then 2.4–3.2 s of commit, which is when the deferred trigger INV-01 checks every transfer. **The trigger costs about 11–13% of the load, that is about 11 µs per transfer.**
- Accounting checks on 5.08 million entries: all 0, in 40 s.
- Application reconciliation: **`PASSED`**, 1,104 accounts, 0 discrepancies, in 35.3 s.

**Plans** ([`sql/explain.sql`](../infra/perf/sql/explain.sql), the application's queries, `EXPLAIN (ANALYZE, BUFFERS)`):

| Query | Time | Blocks read (hit + read) | Outcome |
|---|---:|---:|---|
| Hot account, first page without filters | 0.94 ms | 153 | NFR-P1 |
| Hot account, middle page (1 million movements back) | 0.64 ms | 156 | NFR-P1 |
| Hot account, oldest page | 0.63 ms | 154 | NFR-P1 |
| Hot account, common filter (credits) | 0.35 ms | 153 | |
| Hot account, **rare filter (debits: 20 under 2 million)** | **587 ms** | 89,273 | DI-30 |
| Hot account, **remote period** (first week) | **632 ms** | 88,414 | DI-30 |
| Hot account, **empty period** | **448 ms** | 72,522 | DI-30 |
| Ordinary account, rare filter | 1.0 ms | 267 | |
| Analytics, spending of the month, hot account | 7.5 ms | 852 | NFR-P2 |
| Analytics, 6-month flow, hot account (about 500,000 rows) | 214 ms | 18,787 | NFR-P2 |
| Analytics, spending of the month / 6-month flow, ordinary account | 0.2 / 3.3 ms | 30 / 655 | NFR-P2 |

- **NFR-P1 is confirmed:** the cost of a page does not depend on depth. **NFR-P2 is confirmed:** the analytics read only the user's rows in the period, with the index `(user_id, booked_on)`; the cost grows with those rows.
- **DI-30, measured:**
  - with a rare filter or a period far from the present, the index `(account_id, account_seq)` forces a backward scan of the account's whole history;
  - experiment on the load database only: the candidate index `(account_id, direction, account_seq)` brings the rare filter **from 587 ms to 0.57 ms** (146 blocks) and leaves the unfiltered plan unchanged;
  - it costs 241 MB, however, against the 349 MB of the existing index, and one more insert per entry, whose cost is not measured. The index was removed: it is a proposal for DI-30.
  - For the period, the direction already approved remains: translate the dates into a range of sequence numbers.

### 5.8 Virtual threads, memory and startup

- **Pinning:** Java Flight Recorder (`profile` settings, 20 ms threshold) **recorded no `jdk.VirtualThreadPinned` event** in 899 s of recording: scenarios A, C and D, Argon2 sign-ins included, plus the outbox drain. Scenario B ran in a process whose recording was not saved.
- **GC pauses (G1):**
  - 1.29 s over 482 s, median 1.9 ms;
  - 0.81 s over 417 s, median 3.0 ms.
  - They do not explain the latency tails.
- **Memory:** heap used between 97 and 344 MiB at the end of a scenario, no limit set. PostgreSQL peaked at 480 MiB in the container.
- **Startup with volume:** the projection backfill (DI-27) re-reads the whole ledger at every start, at about **1,190 entries per second**.
  - At 5 million that is about **71 minutes**, during which the application is not ready: readiness comes after the `ApplicationRunner`s.
  - The code already declared it a limit, to be replaced with a watermark in M10. The measurement confirms it; the watermark is not implemented.
  - To measure the reconciliation, the backend was started with `bankingsim.analytics.backfill-on-startup=false`.

## 6. Evidence of the accounting invariants

After every run (B, A, C, D, B and C with pool 20, volume): **0 violations** on all the checks in [`sql/invariants.sql`](../infra/perf/sql/invariants.sql).

| Check | What it rules out |
|---|---|
| INV-03 balance = signed sum of the entries | balances altered outside the ledger |
| INV-05 sequence number and balance = last entry; chain 1, 2, 3… with running balance | gaps, duplicates, wrong intermediate balances |
| INV-01 one consistent DEBIT and one CREDIT per transfer | half-written or unbalanced postings |
| INV-02 sum of balances per currency = 0 | money created or destroyed |
| INV-04 no customer account below its minimum | unauthorised negative balance, double spending |
| Total DEBIT = total CREDIT | global imbalance |
| Every web transfer has its key; no transfer claimed by two keys | executions outside idempotency |
| One transfer per key in the D scenarios | double executions of the same key |
| No `DEAD` delivery, no entry missing from the projection | lost or failed events |

The application's reconciliation (`ReconciliationService`, at backend startup) returned `PASSED` after B, after C and D, and on the volume. The k6 counts of `201` match the transfers in the database for every scenario.

## 7. Problems found

| # | Problem | Evidence | Status |
|---|---|---|---|
| 1 | **Pool contention (DI-23)**: transactions queued on the lock of a hot account hold connections and make requests on independent accounts wait or fail | C: bystanders p95 1.6 s at 50/s; during the burst, `503` on 169 of 266 bystander transfers (64%) and 32 of 266 bystander reads (12%); pool 20 makes it worse | Open. To decide: write concurrency limit (approved direction), per-account wait limit, separate pool for background work |
| 2 | **Pool timeout returned as `500`** instead of `503` with `Retry-After` | A: 53 `500 INTERNAL_ERROR` with `CannotCreateTransactionException` ← `SQLTransientConnectionException` | **Fixed** (§8) |
| 3 | **Rare filters and remote periods in the statement** (DI-30) | 0.45–0.63 s and 72–89 thousand blocks on the account with 2 million movements | Measured proposal (index by direction); write cost still to measure |
| 4 | **Backfill at every start**, proportional to the ledger | 1,190 entries/s, about 71 min at 5 million, readiness blocked | Open: watermark |
| 5 | **Projection lagging with a saturated pool** (NFR-P4) | 39 s of lag and over 10 thousand deliveries queued at 270 transfers/s; drained at about 120/s | Tied to no. 1: worker with its own connections (DI-23) |
| 6 | Latency tails of reads at about 600 requests/s | p95 164 ms with p50 5 ms; mean pool wait 70 ms | Effect of the 10-connection pool and of the environment; no slow query |

No N+1 detected: the number of statements per request is fixed (`pg_stat_statements`: calls proportional to requests).

## 8. Optimisations made, with measurements before and after

| Change | Before | After |
|---|---|---|
| **`503` for the exhausted pool** (`ProblemDetailsHandler`): if the cause chain contains `SQLTransientConnectionException`, that is the HikariCP timeout, the response is `503 SERVICE_UNAVAILABLE` with `Retry-After: 1`. A database that refuses connections stays `500`. Test: `ProblemDetailsHandlerTest`, 2 new cases. | A, stress: 53 pool timeouts → 53 `500` | C: 3,478 `503` responses (3,277 on the hot account, 201 to the bystanders), **0 `500`** in the log; the other 3 pool timeouts were not HTTP requests. The client retries with the same key (API §8.4) |
| Pool 10 → 20 | see [§5.5](#55-experiment-pool-size) | Not adopted: it worsens contention |
| Index `(account_id, direction, account_seq)` | 587 ms | 0.57 ms, as an experiment only, removed: write cost not measured |

No index or lock was changed in the application: the only query problem measured (DI-30) first requires measuring the write cost. No accounting invariant was touched.

## 9. Decisions on the requirements

- **NFR-P3** (p95 of `POST /transfers` below 300 ms with 50 VU): **confirmed as a provisional threshold**. Measured 264 ms (pool 10) and 271 ms (pool 20) in this environment, so the margin is small. The threshold applies to transfers between independent accounts; with a hot account the p95 exceeds one second already at 50 transfers per second to that account (§5.4).
- **NFR-P1:** confirmed for the unfiltered statement; for the filters it remains a goal (DI-30).
- **NFR-P2:** confirmed: the analytics read only the user's rows in the period.
- **NFR-P4:** confirmed up to 100 transfers per second (oldest event ≤ 5 s); not met with a saturated pool (§5.2).

## 10. What is missing to close M10

- DI-23: choose and implement the write concurrency limit or the per-account limit, the worker with its own connections, and measure C again.
- DI-30: measure the write cost of the index by direction and decide; implement the translation of the period into sequence numbers.
- Backfill with a watermark (DI-27) and a new measurement of startup on the volume.
- More runs per configuration, to estimate the variance; an experiment on the timeouts (lock 3 s, pool 2 s).
- Java Flight Recorder on scenario B as well; generic plans of prepared statements (after 5 executions JDBC uses the generic plan, which with skewed data can differ from the one measured here).
- Decisions on the points of section 14 of the [domain model](DOMAIN_MODEL.md) and update of the ADRs (0003, 0005, 0009).
- The volume loader is SQL (`infra/perf`), not a class of the `simulation` module as the plan said. It writes transfers, entries, accounts and the projection, but not events, audit records or keys.

## 11. How to run it again

Full instructions in [`infra/perf/README.md`](../infra/perf/README.md). In short:

```bash
docker compose -f infra/perf/compose.yaml up -d --wait         # load database, marked
infra/perf/run-perf-backend.sh                                 # "perf" backend on 8083 (management 8093)
K6=<path to k6> infra/perf/run-scenario.sh b-transfers         # then a-reads, c-contention, d-idempotency
# volume: stop the perf backend, then
docker exec -i bankingsim-perf-perf-db-1 psql -U postgres -d bankingsim -v transfers=2500000 -v batch=250000 < infra/perf/sql/volume-load.sql
docker exec -i bankingsim-perf-perf-db-1 psql -U postgres -d bankingsim < infra/perf/sql/explain.sql
docker compose -f infra/perf/compose.yaml down -v              # deletes only the load data
```

For the pool experiment: `SPRING_DATASOURCE_HIKARI_MAXIMUMPOOLSIZE=20 infra/perf/run-perf-backend.sh`, on a reset database. To start the backend on the volume without the backfill: `BANKINGSIM_ANALYTICS_BACKFILLONSTARTUP=false`.

The raw results of every run stay in `infra/perf/results/` (not versioned): k6 CSVs, counters before and after, expensive statements, checks and tables generated by `infra/perf/analyse.mjs`.
