# Transactional Banking Simulator

A double-entry ledger with concurrent transfers, idempotency and transactional consistency.

[![Java 21](https://img.shields.io/badge/Java-21-2f5d50)](backend/pom.xml)
[![Spring Boot 4.1](https://img.shields.io/badge/Spring%20Boot-4.1-2f5d50)](backend/pom.xml)
[![PostgreSQL 18](https://img.shields.io/badge/PostgreSQL-18-2f5d50)](infra/compose.yaml)
[![React 19](https://img.shields.io/badge/React-19-2f5d50)](frontend/package.json)
[![TypeScript](https://img.shields.io/badge/TypeScript-6.0-2f5d50)](frontend/package.json)
[![License: MIT](https://img.shields.io/badge/License-MIT-2f5d50)](LICENSE)

**[Quick start](#quick-start)** · **[Engineering highlights](#engineering-highlights)** ·
**[Architecture](docs/ARCHITECTURE_OVERVIEW.md)** · **[Performance report](#performance-engineering)** ·
**[Documentation](docs/README.md)** · **[Screenshots](docs/GALLERY.md)**

![Dashboard of the simulator: available balance, accounts, spending by category and the latest movements](docs/assets/screenshots/dashboard.webp)

> **An independent demonstration project, not a bank.**
> - It is not a bank and offers no financial service.
> - It handles no real money: every balance and transfer lives in a local database.
> - It is not affiliated with any bank or financial institution.
> - Its demonstrations and tests use synthetic data only.
> - It is not intended for production financial use.

## What it is

The Transactional Banking Simulator is a web application, a React front end on a Spring Boot backend
and PostgreSQL. It simulates the core of a bank's transfer system to work through the problems that
make financial software harder than a CRUD application:

- **Money must never be created, lost or moved twice.** Every transfer is a pair of ledger entries
  that must balance, and PostgreSQL rejects the commit if they do not.
- **Concurrent requests must not break the rules.** Two payments racing for the same balance, or two
  transfers in opposite directions, must queue up correctly: no overdraft, no deadlock.
- **Networks fail at the worst moment.** A transfer whose response is lost must be checked, never
  blindly sent again.
- **The behaviour under load must be measured, not assumed.** Load tests found a real bottleneck and a
  real defect; both are documented.

## At a glance

- **Double-entry ledger.** Every transfer is one debit and one credit entry that must sum to zero;
  the database checks it again at commit.
- **Transactional consistency.** The entries, the new balances, the idempotency record and the
  outbox event of a transfer are written in one PostgreSQL transaction, or not at all.
- **Deterministic locking.** Both accounts are locked in a fixed order, so crossed transfers queue up
  instead of deadlocking.
- **Idempotent transfers.** A retry with the same `Idempotency-Key` gets the first response back
  instead of moving the money again.
- **Concurrency handling.** Lock and statement timeouts end in a clean `503`, and the tests force the
  dangerous interleavings instead of hoping for them.
- **Account reconciliation.** A read-only check re-derives every balance from the entries and
  verifies that each currency sums to zero.
- **Automated testing.** Unit, integration (on real PostgreSQL), front-end and end-to-end suites,
  with static analysis on every build.
- **Observability.** Micrometer metrics, Prometheus, two Grafana dashboards generated from code, and
  structured JSON logs with a request id.
- **Security hardening.** Argon2id, short-lived tokens with rotating refresh tokens, least-privilege
  database roles, security headers and a request size limit.

The project was designed before it was coded: requirements, domain model, API specification,
architecture, 14 architecture decision records (ADRs) and a register of open design issues. The work
then followed a sequence of milestones (M0–M11), each with its own tests and acceptance criteria.

The user interface is in Italian; the code, the commits and this README are in English, and the design
documents are in Italian.

## Screenshots

| Transfer: the payee is checked before confirming | Receipt with the operation identifier |
|---|---|
| ![Second step of a transfer: payee shown by masked name, amount, balance before and after](docs/assets/screenshots/transfer-payee-check.webp) | ![Transfer receipt with operation identifier, date, accounts and description](docs/assets/screenshots/transfer-receipt.webp) |
| **Statement: entry number and running balance** | **Spending analytics from the movement projection** |
| ![Account statement as a ledger, newest first, with filters by direction and period](docs/assets/screenshots/transaction-history.webp) | ![Spending by category for the month and income versus spending over six months](docs/assets/screenshots/spending-analytics.webp) |

<p>
  <img src="docs/assets/screenshots/mobile-dashboard.webp" alt="Dashboard on a phone" width="240">
  &nbsp;
  <img src="docs/assets/screenshots/mobile-analytics.webp" alt="Spending analytics on a phone" width="240">
</p>

All screenshots are of the running application with its synthetic demo data. More in the
[gallery](docs/GALLERY.md).

## Features

What a user can do, as implemented and covered by tests:

- **Sign up and sign in.** The session survives a page reload, and expires and renews without the
  user noticing. Profile name and password can be changed.
- **Accounts.** Accounts are listed with their balances, and the user can open a new one.
- **Transfers in four steps.**
  1. Enter the details: a mistyped account number is caught before anything is sent.
  2. Check the payee, shown by masked name ("Bob B.").
  3. Confirm.
  4. Get a receipt with the operation identifier.
- **Statement.** The ledger of an account, newest first, with entry numbers and the running balance,
  filtered by direction and period and paginated by cursor.
- **Spending analytics.** Spending by category for each month, and income against spending over six
  months, computed from the user's own movements.
- **Responsive interface.**
  - Desktop has a sidebar that can be reduced to icons.
  - Tablet has a rail.
  - Phone has a bottom bar.
  - The whole application can be used from the keyboard.
- **Demo data.** Three demo users; one has six months of generated history, posted through the
  ordinary ledger path.

Not built, although planned in the design documents:
- notifications;
- budgets;
- reversals and the operator section;
- the nginx reverse proxy with rate limiting;
- container images for the application.

See [known limitations](#known-limitations).

## Engineering highlights

Each item states the problem, what the code does, and where the evidence is.

### A double-entry ledger that the database itself protects

- **Problem.** A bug in application code must not be able to create money or leave a transfer
  half-written.
- **What the code does.**
  - Every transfer is one DEBIT and one CREDIT entry; account balances are materialised next to them.
  - PostgreSQL enforces the rules a second time:
    - a deferred constraint trigger rejects at commit any transfer whose entries do not balance;
    - composite foreign keys forbid mixing currencies;
    - a `CHECK` constraint keeps customer balances above their minimum.
  - The application's database role can only `INSERT` into transfers and entries: it can never
    `UPDATE` or `DELETE` history.
- **Evidence.** `LedgerConstraintsIT` and `DatabasePrivilegesIT`.
- **Read more.** [ADR-0003](docs/adr/0003-ledger-partita-doppia.md),
  [ADR-0004](docs/adr/0004-importi-in-unita-minori.md) (amounts as integers in minor units).

### Account reconciliation

- **Problem.** A materialised balance is only trustworthy if it can be checked against the entries
  that produced it.
- **What the code does.** `ReconciliationService` runs in one read-only `REPEATABLE READ`
  transaction: it re-derives every balance from the entries, checks the running-balance chain of each
  account and that the balances of each currency sum to zero, and records the result. It runs at the
  end of the demo and load-test seeds; it has no schedule or endpoint yet.
- **Evidence.** `ReconciliationIT`; every load-test scenario ended with reconciliation `PASSED`.

### Deterministic account locking

- **Problem.** Two payments racing for the same balance; two transfers in opposite directions.
- **What the code does.** Both accounts are locked with `SELECT … FOR UPDATE` in a fixed order (by
  UUID), and the balance is checked under the lock. A transaction waits at most 3 s for a lock and 5 s
  for a statement; past that it fails cleanly with `503 ACCOUNT_BUSY`.
- **Evidence.** `LedgerConcurrencyIT` forces the dangerous interleavings:
  - `twoPaymentsQueuedOnTheSameAccountCannotBothSpendTheBalance`;
  - `manyParallelPaymentsSpendExactlyTheBalance`;
  - `crossedTransfersQueueUpInsteadOfDeadlocking`.
- **Read more.** [ADR-0005](docs/adr/0005-lock-pessimistico-ordinato.md).

### Idempotent transfers, and lost responses handled in the browser

- **Problem.** A transfer can commit on the server while its response is lost. Retrying blindly pays
  twice.
- **What the code does.**
  - Every transfer carries an `Idempotency-Key`. The response is saved in the same transaction as the
    transfer.
  - A retry with the same key and the same request gets the saved response back, byte for byte, with
    `Idempotent-Replayed: true`.
  - The same key with a different request is refused with `422`.
  - Concurrent duplicates wait for the first one and then receive its replay.
  - In the browser, the key is stored before sending. After a lost response the page asks the server
    what happened (`GET /api/v1/idempotency-keys/{key}`) instead of sending again.
- **Evidence.**
  - `BankingApiIT.twentyIdenticalRequestsInParallelMakeOneTransfer`;
  - Playwright scenarios for a lost response, no response at all, and a double click;
  - the load test: 1,045 keys sent 9 times each made exactly 1,045 transfers.
- **Read more.** [ADR-0006](docs/adr/0006-idempotenza.md).

### Authentication with short-lived tokens and rotating refresh tokens

- **What the code does.**
  - Passwords are hashed with Argon2id, at most 4 hashes at a time; past that the server answers
    `503` instead of queueing CPU work.
  - Access tokens are RS256 JWTs valid for 10 minutes, kept only in memory in the browser.
  - The refresh token lives in an `HttpOnly`, `Secure`, `SameSite=Strict` cookie, is rotated on every
    use, and only its hash is stored.
  - Reuse of an old refresh token revokes the whole session.
  - The sign-in locks for 15 minutes after 5 consecutive failures.
  - A token issued before a password change can still read data but can no longer move money.
- **Evidence.**
  - `RefreshReuseIT`, `LoginLockoutIT` and `SessionConcurrencyIT`.
  - `EndpointMatrixIT`: every registered endpoint must be classified by who may call it. A protected
    one must refuse a request without a token, and one that changes data must also refuse an outdated
    token.
  - Playwright scenarios for two tabs renewing at once.
- **Read more.** [ADR-0008](docs/adr/0008-autenticazione-jwt-refresh-rotation.md).

### Security hardening

- **What the code does.**
  - The application connects to PostgreSQL as a role that owns nothing and has only the grants
    written in the migrations.
  - Every API response carries a restrictive Content Security Policy, `Referrer-Policy: no-referrer`,
    `X-Content-Type-Options: nosniff` and `X-Frame-Options: DENY`.
  - Request bodies over 64 KB are refused with `413`, whether their length is declared or not.
  - Errors are RFC 9457 problem details with a stable code and a request id, never a stack trace.
  - The demo profile, whose password is published, refuses to start on anything but a loopback
    address.
- **Evidence.** `SecurityIT`, `RequestSizeLimitIT`, `EndpointMatrixIT`, `DatabasePrivilegesIT` and
  `DemoSeedExposureTest`.

### Transactional outbox and an asynchronous projection

- **Problem.** The analytics need every movement without slowing down or endangering the transfer.
- **What the code does.**
  - The transfer writes an event to an outbox table in its own transaction.
  - A worker delivers it to the analytics projection: one transaction per delivery, `FOR UPDATE SKIP
    LOCKED`, retries with backoff, and `DEAD` after 10 attempts.
  - The projection ignores duplicates.
  - Money is strictly consistent; the analytics are eventually consistent, normally within seconds.
- **Evidence.** `OutboxIT`, including two workers on the same queue handling each delivery once.
- **Read more.** [ADR-0007](docs/adr/0007-transactional-outbox.md).

### A modular monolith with verified boundaries

- **What the code does.** One deployable, divided into modules: `identity`, `ledger`, `analytics`,
  `audit`, `platform` and `simulation`, each with its own PostgreSQL schema. Spring Modulith checks the
  boundaries on every build (`ModularityTest`). For example, the ledger shows account holders' names
  through a port, without depending on the identity module.
- **Read more.** [ADR-0001](docs/adr/0001-modular-monolith.md) and the
  [architecture overview](docs/ARCHITECTURE_OVERVIEW.md).

### Tests on a real database

- **What the code does.** Integration tests run on PostgreSQL 18.7 in a container (Testcontainers),
  with the same least-privilege roles as the application, never on an in-memory substitute. Concurrency
  tests use lock-holding helpers to force a specific interleaving instead of hoping for one.
- **Read more.** [ADR-0013](docs/adr/0013-test-con-postgresql-reale.md).

## Architecture

```mermaid
flowchart LR
    B["Browser<br/>React 19 SPA"] -- "/api, same origin" --> V["Vite dev server<br/>proxy"]
    V --> S["Spring Boot 4.1<br/>Spring Security, JWT"]
    subgraph Backend["One process: modular monolith"]
        S --> L["ledger"]
        S --> I["identity"]
        S --> A["analytics"]
        L --> O["outbox"]
        W["outbox worker"] --> A
    end
    L --> DB[("PostgreSQL 18")]
    I --> DB
    A --> DB
    O --> DB
    W --> DB
    P["Prometheus"] -- "scrape, 127.0.0.1:8091" --> Backend
    G["Grafana"] --> P
```

One Spring Boot process and one PostgreSQL database: no message broker, no cache, no API gateway. The
[architecture overview](docs/ARCHITECTURE_OVERVIEW.md) has the module graph and the sequence of a
transfer, of the idempotency check, of authentication and of the outbox.

## Technology

| Area | Technology |
|---|---|
| Front end | React 19.3, TypeScript 6.0, Vite 8, Tailwind CSS 4, TanStack Query 5, React Router 8; charts in plain SVG |
| Backend | Java 21 (virtual threads), Spring Boot 4.1.2 (Spring Framework 7.0, Spring MVC), Spring Modulith 2.1 |
| Persistence | PostgreSQL 18.7, Spring Data JPA with Hibernate 7.4, native SQL for reports, Flyway 12, HikariCP |
| Security | Spring Security 7.1 (OAuth2 resource server, Argon2id via Bouncy Castle), Nimbus JOSE + JWT |
| Testing | JUnit 6, Testcontainers 2, AssertJ, Vitest 5, Playwright 1.64 |
| Observability | Spring Boot Actuator, Micrometer 1.17, Prometheus 3.5, Grafana 12.1 |
| Performance | k6 2.3, `pg_stat_statements`, `EXPLAIN (ANALYZE, BUFFERS)`, Java Flight Recorder |
| Infrastructure | Docker Compose (database, Prometheus, Grafana), GitHub Actions |

## Quick start

These steps were checked from a clean copy of the repository on Windows 11 with Docker Desktop.

**Prerequisites**

- JDK 21.
- Node.js 24.
- Docker with Compose (Docker Desktop on Windows and macOS).
- `bash` and `openssl` for the helper scripts (on Windows, Git Bash provides both).

Maven is not needed: the backend ships the Maven Wrapper.

```bash
git clone https://github.com/gurmilans-dev/transactional-banking-simulator.git
cd transactional-banking-simulator

# 1. Local settings. Development-only placeholders: change the passwords if you like.
cp infra/.env.example infra/.env

# 2. The database (PostgreSQL 18 in Docker, bound to 127.0.0.1:5432).
docker compose -f infra/compose.yaml --env-file infra/.env up -d --wait db

# 3. The backend with the "demo" profile (http://127.0.0.1:8080). The first start generates local
#    JWT signing keys in infra/keys/ (ignored by Git), migrates the database and seeds the demo data.
infra/scripts/run-demo-backend.sh

# 4. In another terminal: the front end on http://localhost:5173 (it proxies /api to the backend).
cd frontend
npm ci
npm run dev
```

Open <http://localhost:5173> and sign in. The demo users exist only in your local database, and
their password is published here on purpose:

| User | Password | What to look at |
|---|---|---|
| `alice@bankingsim.demo` | `demo-password-only` | Dashboard, statement, a transfer to Bob |
| `bob@bankingsim.demo` | `demo-password-only` | The transfer received from "Alice R." |
| `giulia@bankingsim.demo` | `demo-password-only` | Spending analytics over six months of generated history |

Bob's account number for a transfer is printed in the backend log (`Demo account numbers: …`).

**Stop.** Press Ctrl+C in both terminals, then run
`docker compose -f infra/compose.yaml --env-file infra/.env down`. Add `-v` to delete the data as
well.

**Monitoring (optional).**

```bash
docker compose -f infra/compose.yaml --env-file infra/.env --profile observability up -d
# Grafana http://127.0.0.1:3300 (dashboards readable without signing in), Prometheus http://127.0.0.1:9090
docker compose -f infra/compose.yaml --env-file infra/.env --profile observability down
```

Health and metrics are on the management port only: <http://127.0.0.1:8091/actuator/health/readiness>
and <http://127.0.0.1:8091/actuator/prometheus>.

<details>
<summary><b>Troubleshooting and other ports</b></summary>

- **Port 5432 is taken.** Set `BANKINGSIM_DB_PORT` in `infra/.env`.
- **A changed password has no effect.** The database passwords take effect only when the volume is
  created: `docker compose … down -v`, then `up` again.
- **Refresh and logout fail.** The front end must be the only server on port 5173 (`strictPort`): the
  backend accepts refresh and logout only from `http://localhost:5173`.
- **Run on other ports.** Keep three values aligned, for example 5180:
  `BANKINGSIM_ALLOWED_ORIGIN=http://localhost:5180 infra/scripts/run-demo-backend.sh`, then
  `BANKINGSIM_WEB_PORT=5180 npm run dev` and `BANKINGSIM_E2E_URL=http://localhost:5180`.
- **Run a second stack beside the first** (for example, to run the end-to-end tests without touching
  your demo data):
  `SERVER_PORT=8081 BANKINGSIM_MANAGEMENT_PORT=8092 BANKINGSIM_ALLOWED_ORIGIN=http://localhost:5181 infra/scripts/run-demo-backend.sh`
  and `BANKINGSIM_WEB_PORT=5181 BANKINGSIM_API_URL=http://localhost:8081 npm run dev`.
  Each backend needs its own management port.
- **The analytics pages say "Analisi non disponibili su questo server".** The backend was started
  before the analytics existed: restart it after pulling new code.
- **Front-end tests fail from Git Bash on Windows** with
  "Cannot read properties of undefined (reading 'config')". The drive letter changes case and Vitest
  loads its runner twice: run them from PowerShell or `cmd`. CI runs on Linux.
- **Run without demo data.** Use the `local` profile:
  `cd backend && ./mvnw spring-boot:run -Dspring-boot.run.profiles=local`. It needs keys from
  `infra/scripts/generate-dev-keys.sh`.
- **The backend listens on 127.0.0.1 only.** To reach it from elsewhere on purpose, set
  `BANKINGSIM_SERVER_ADDRESS`. The demo profile refuses to start that way: its password is public
  (replace it with `BANKINGSIM_DEMO_PASSWORD` if you really mean to).
- **Prometheus shows the backend as DOWN on Linux.** Containers cannot reach a port bound to the
  host's `127.0.0.1` there (Docker Desktop allows it). See [development notes](docs/DEVELOPMENT.md#observability).

More in the [development notes](docs/DEVELOPMENT.md): profiles, ports, front-end structure,
dashboards as code.

</details>

## Testing

| Suite | What it covers | Command | Result |
|---|---|---|---|
| Backend unit and architecture | domain rules, money, error mapping, metric labels, module boundaries | `cd backend && ./mvnw test` | 160 passed |
| Backend integration | ledger constraints and concurrency, idempotency, authentication and sessions, privileges, security headers and request size limit, outbox, analytics, metrics, migrations; on real PostgreSQL | `cd backend && ./mvnw verify` (runs both) | 215 passed |
| Front end unit | money and account-number parsing, the transfer send protocol, uncertain outcomes, token renewal, analytics | `cd frontend && npm run lint && npm run typecheck && npm test` | 48 passed |
| End to end (Chromium) | the demo script, lost responses, double clicks, expired sessions, keyboard use, two tabs, every screen at 1440, 768 and 390 px | `cd frontend && npx playwright install chromium` once, then `BANKINGSIM_E2E_URL=http://localhost:5173 npx playwright test` | 18 passed |

- The end-to-end suite needs the running stack and writes transfers on the demo accounts: run it on a
  development database. With `BANKINGSIM_E2E_SHOTS=<directory>` it saves a screenshot of each screen.
- These are counts of passing tests, not a coverage measure: no code coverage is collected.
- Static analysis runs with the builds: `javac` lint and [Error Prone](https://errorprone.info/) on
  every backend compilation, where a warning fails the build, and ESLint with type information in the
  front end (`npm run lint`).
- CI ([`.github/workflows/ci.yml`](.github/workflows/ci.yml)) runs the static analysis and the backend
  and front-end suites on every pull request and every push to `main`. The end-to-end suite is not in CI.

## Performance engineering

The load tests (milestone M10) ran in a separate Compose project with its own marked database, so the
seed refuses to write to any other database. Every scenario ended with 12 accounting checks.

**Environment.** These are observations from one environment, not a capacity claim:
- one laptop: AMD Ryzen AI 7 350, 31 GB RAM, Windows 11;
- Docker Desktop with WSL2, PostgreSQL 18.7 with its default configuration;
- k6 2.3.0 running on the same machine;
- one run per configuration.

| What was measured | Result |
|---|---|
| Independent transfers, 50 virtual users, closed loop | **270.6 transfers/s, p95 264 ms**, p99 351 ms, 0 unexpected responses |
| Concurrent €1 transfers draining a €100 account | exactly 100 accepted, the other 501 refused for insufficient funds, final balance €0.00, never negative |
| 1,045 idempotency keys, each sent 9 times (8 in parallel) | 1,045 transfers; 8,359 replays, byte-identical to the first response |
| 1,800 crossed transfers between two accounts | no deadlock |
| Accounting checks after every scenario, up to 5.08 million entries | 0 violations; reconciliation `PASSED` |

**What the tests found**, which matters more than the throughput:

- **A hot account starves independent requests (DI-23, open).** Transfers queued on one account's
  lock each hold a pooled connection. At 50 transfers/s to one account, transfers between unrelated
  accounts reached a p95 of 1.6 s. During a burst, 64% of those unrelated transfers got `503`. A
  bigger pool (20) made it worse. The fix, a concurrency limit on writes, is designed but not built.
- **A defect, fixed.** An exhausted connection pool answered `500` instead of `503` with
  `Retry-After`. It now answers `503`; the client retries with the same key.
- **A rare statement filter costs 587 ms** on an account with 2 million entries (DI-30). A candidate
  index brought it to 0.57 ms. It is not adopted yet, because its write cost is not measured.
- **The analytics backfill re-reads the whole ledger at startup**: about 71 minutes at 5 million
  entries (DI-27, open).

Full method, numbers and limits: [performance report](docs/PERFORMANCE_REPORT.md) (in Italian). The k6
scenarios and how to run them again: [`infra/perf/`](infra/perf/README.md).

## Observability

![Grafana operations dashboard: transfers posted, amounts, refusals by reason, replays, outbox queue](docs/assets/screenshots/grafana-operations.webp)

The roles of the three tools:
- **Micrometer** counts inside the backend.
- **Prometheus** scrapes the backend every 15 seconds and stores the series.
- **Grafana** queries Prometheus and draws two dashboards, technical and operations. The dashboards
  are generated from code and versioned in the repository.

What is measured:
- HTTP traffic, latency and errors;
- the JVM and the HikariCP connection pool;
- transfers posted and refused, by reason;
- lock waits and posting duration;
- outbox queue, lag and dead deliveries;
- reconciliation results;
- sign-ins by outcome and refresh-token reuse.

How the metrics are kept honest:
- Business counters are incremented only after the transaction commits, so a rolled-back transfer is
  never counted.
- No metric label ever holds a user, an account or an amount.
- Actuator exposes only `health` and `prometheus`, on a management port bound to `127.0.0.1`.

Not built: alerting, distributed tracing, log aggregation. Logs are structured JSON with a request id.
The dashboards above show synthetic local traffic.

## Design trade-offs

- **Modular monolith, not microservices.** One team and one database: transactions across modules stay
  local and atomic, and the boundaries are still enforced by a test. Extracting a module later would
  start from an explicit boundary ([ADR-0001](docs/adr/0001-modular-monolith.md)).
- **PostgreSQL for everything**, including the event queue: one system to operate and back up, at the
  cost of a dedicated broker's throughput ([ADR-0002](docs/adr/0002-postgresql-unico-data-store.md)).
- **Pessimistic, ordered locks** rather than optimistic retries: correctness is simple to reason about,
  and the cost shows up as contention on hot accounts, which the load test measured
  ([ADR-0005](docs/adr/0005-lock-pessimistico-ordinato.md)).
- **Strict consistency for money, eventual consistency for analytics.** Charts may lag by seconds;
  balances never do ([ADR-0007](docs/adr/0007-transactional-outbox.md)).
- **JPA for the domain, native SQL for reports**, and Flyway as the only source of schema changes
  ([ADR-0010](docs/adr/0010-jpa-hibernate-e-flyway.md)).

All 14 decisions, with the alternatives considered: [ADR index](docs/adr/README.md).

## Known limitations

This is a learning and portfolio project. These limits are known and documented:

| Limitation | Status | Where |
|---|---|---|
| A hot account can exhaust the connection pool and slow unrelated requests | Measured; fix designed, not built | DI-23, [performance report](docs/PERFORMANCE_REPORT.md) |
| Rare statement filters on very long histories are slow | Measured; candidate index proposed | DI-30 |
| The analytics backfill re-reads the whole ledger at every start | Measured; watermark not built | DI-27 |
| An attacker who knows an email can keep that sign-in locked; the lockout reveals that the account exists | Documented; rate limiting planned with nginx | DI-34 |
| No nginx reverse proxy, so no rate limiting and no Content Security Policy for the web application, and no container images of the application. The API itself sends security headers and refuses request bodies over 64 KB | Planned (M5), not built | [implementation plan](docs/IMPLEMENTATION_PLAN.md) |
| No notifications, budgets, reversals or operator section | Planned (M6–M8), not built | implementation plan |
| No generated OpenAPI document; the contract is the written specification | Planned | [ADR-0011](docs/adr/0011-contratto-api.md) |
| Idempotency records have an expiry date but no cleanup job | Not built | — |
| Reconciliation runs only when the demo or load-test data is seeded, with no schedule or endpoint | Partial | M7 |
| Load tests: one laptop, one run per configuration, variance not estimated | Methodological limit | performance report §2 |

Milestone status: M0–M4 complete; M5, M6, M8, M9 and M10 partial; M7 and M11 not started. The
[implementation plan](docs/IMPLEMENTATION_PLAN.md) lists what each one is missing, and the
[design issue register](docs/DESIGN_ISSUES.md) records every open question.

## Documentation

The design documents are in Italian. The [documentation index](docs/README.md) describes each one in
English.

| Document | Content |
|---|---|
| [Architecture overview](docs/ARCHITECTURE_OVERVIEW.md) (English) | Modules, a transfer step by step, database rules, idempotency, sessions, outbox |
| [Development notes](docs/DEVELOPMENT.md) (English) | Profiles, ports, front-end structure, dashboards as code, conventions |
| [Product requirements](docs/PRODUCT_REQUIREMENTS.md) | What the system does and does not do |
| [Software architecture](docs/SOFTWARE_ARCHITECTURE.md) | Modules, persistence, security, concurrency, observability |
| [Domain model](docs/DOMAIN_MODEL.md) | Entities, invariants, database schema, race conditions |
| [API specification](docs/API_SPECIFICATION.md) | REST conventions, error format, endpoints |
| [Implementation plan](docs/IMPLEMENTATION_PLAN.md) | Milestones and their status |
| [Design issues](docs/DESIGN_ISSUES.md) | Open and resolved design questions |
| [ADRs](docs/adr/README.md) | The 14 architecture decision records |
| [Performance report](docs/PERFORMANCE_REPORT.md) | M10: load tests, measured numbers, environment, limits |

## Repository layout

```
backend/   Spring Boot application (Maven Wrapper included)
frontend/  React + TypeScript single-page application (Vite, Tailwind CSS, TanStack Query)
infra/     Docker Compose, database init script, helper scripts, Prometheus and Grafana, load tests
docs/      design documents, ADRs, performance report, screenshots
.github/   CI workflow and Dependabot configuration
```

## Security

Every credential in the repository is a local placeholder, a test value, or the published password of
the synthetic demo users. The JWT signing keys are generated locally and ignored by Git. To report a
vulnerability, see [SECURITY.md](SECURITY.md).

## Contributing

Issues and pull requests are welcome; see [CONTRIBUTING.md](CONTRIBUTING.md) for the checks to run and
the conventions of the code base.

## License

Released under the [MIT License](LICENSE). The Maven Wrapper scripts (`backend/mvnw`,
`backend/mvnw.cmd`) come from Apache Maven and keep their Apache-2.0 headers; dependencies keep their
own licenses, summarised in [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md).
