# Architecture overview

An English summary of how Transactional Banking Simulator is built, for readers who do not read Italian. The detailed
design documents and the ADRs are in Italian; each section below links to them. Every diagram is
drawn from the code, and the class names are real.

- [1. The system at a glance](#1-the-system-at-a-glance)
- [2. Modules and their boundaries](#2-modules-and-their-boundaries)
- [3. A transfer, from click to commit](#3-a-transfer-from-click-to-commit)
- [4. The database as the last line of defence](#4-the-database-as-the-last-line-of-defence)
- [5. Idempotency and uncertain outcomes](#5-idempotency-and-uncertain-outcomes)
- [6. Authentication and sessions](#6-authentication-and-sessions)
- [7. Events after the commit: outbox and analytics](#7-events-after-the-commit-outbox-and-analytics)
- [8. Observability](#8-observability)
- [9. What is not built](#9-what-is-not-built)

## 1. The system at a glance

One Spring Boot process, one PostgreSQL database, one React single-page application. There is no
message broker, no cache and no API gateway: PostgreSQL is the only data store, including for the
event queue ([ADR-0002](adr/0002-postgresql-unico-data-store.md), [ADR-0007](adr/0007-transactional-outbox.md)).

```mermaid
flowchart LR
    subgraph Browser
        UI["React 19 + TypeScript<br/>single-page application"]
    end

    subgraph Dev["Vite dev server (port 5173)"]
        PROXY["/api proxy<br/>same origin"]
    end

    subgraph App["Spring Boot 4.1 process (127.0.0.1:8080)"]
        SEC["Spring Security<br/>JWT RS256 resource server"]
        MODS["Modules: identity, ledger,<br/>analytics, audit, platform, simulation"]
        WORKER["Outbox worker<br/>(scheduled, every 1 s)"]
        MGMT["Actuator: health, prometheus<br/>(127.0.0.1:8091)"]
    end

    DB[("PostgreSQL 18<br/>one schema per module")]
    PROM["Prometheus"]
    GRAF["Grafana"]

    UI --> PROXY --> SEC --> MODS
    MODS --> DB
    WORKER --> DB
    PROM -- "scrapes every 15 s" --> MGMT
    GRAF -- "PromQL" --> PROM
```

- The browser talks only to its own origin; the Vite dev server forwards `/api` to the backend
  ([ADR-0014](adr/0014-stessa-origine-e-docker-compose.md); the nginx reverse proxy planned there is
  not built yet).
- Requests run on virtual threads with Spring MVC ([ADR-0009](adr/0009-spring-mvc-virtual-threads.md)).
- Every port of the local stack is bound to `127.0.0.1`: the application, the management port, the
  database, Prometheus and Grafana.

## 2. Modules and their boundaries

A modular monolith: one deployable, with module boundaries that a test checks
([ADR-0001](adr/0001-modular-monolith.md)). `ModularityTest` runs Spring Modulith's verification on
every build, so a module that reaches into another module's internals fails the build.

```mermaid
flowchart TD
    platform["platform<br/>web, security, time, idempotency,<br/>outbox, directory, metrics"]
    audit["audit"]
    identity["identity"]
    ledger["ledger"]
    analytics["analytics"]
    simulation["simulation<br/>demo and load-test seeds"]

    identity --> audit
    identity --> platform
    ledger --> audit
    ledger --> platform
    analytics --> ledger
    analytics --> platform
    simulation --> identity
    simulation --> ledger
    simulation --> platform
```

The arrows are the imports between modules in the production code. Every module except `audit` also
uses `shared` (`Money`, UUID version 7); those arrows are left out. `audit` depends on no other module.

| Module | Owns | Notes |
|---|---|---|
| `identity` | users, sessions, refresh tokens (`identity.*`) | Argon2id hashing, lockout, token rotation |
| `ledger` | accounts, transfers, entries, reconciliation (`ledger.*`) | the only writer of money |
| `analytics` | the movement projection (`analytics.*`) | fed by events, never by direct writes |
| `audit` | the append-only audit log (`audit.*`) | written in the same transaction as the action |
| `platform` | idempotency records, outbox (`platform.*`) | technical services shared by the modules, behind named interfaces |
| `simulation` | no data of its own | demo seed, six months of generated history, load-test users |
| `notifications` | — | an empty placeholder: notifications are not built |

The ledger needs the account holders' names but must not depend on `identity`: it asks a port,
`AccountHolders`, declared in `platform.directory` and implemented by `identity` (design issue DI-33).
Detail: [software architecture §5](SOFTWARE_ARCHITECTURE.md), in Italian.

## 3. A transfer, from click to commit

`POST /api/v1/transfers` with an `Idempotency-Key` header. Everything below happens in **one database
transaction**: the money moves, the audit row, the outbox event and the saved response all commit
together, or none of them does.

```mermaid
sequenceDiagram
    autonumber
    actor U as User
    participant FE as TransferPage.tsx
    participant API as Security + TransfersController
    participant I as IdempotencyService
    participant PS as PostingService
    participant DB as PostgreSQL

    U->>FE: confirm the transfer
    FE->>FE: new idempotency key, saved locally as pending
    FE->>API: POST /api/v1/transfers, Bearer JWT, Idempotency-Key
    API->>I: execute(user, key, request)
    I->>DB: BEGIN, transaction-scoped advisory lock on user and key
    I->>DB: saved response for this key? none
    I->>PS: post(transfer)
    PS->>DB: lock_timeout 3 s, statement_timeout 5 s
    PS->>DB: SELECT ... FOR UPDATE on both accounts, in UUID order
    PS->>PS: both active? enough balance? (checked under the locks)
    PS->>DB: INSERT transfer, DEBIT entry, CREDIT entry, UPDATE two balances
    PS->>DB: INSERT audit event, INSERT outbox event and delivery
    I->>DB: INSERT the response, keyed by user and key
    I->>DB: COMMIT, the deferred trigger checks that the transfer balances
    API-->>FE: 201 Created
    FE->>FE: clear the pending key, show the receipt
```

- **Ordered locks.** Both accounts are locked in a fixed order (`AccountLockOrder`), so two transfers
  in opposite directions queue up instead of deadlocking ([ADR-0005](adr/0005-lock-pessimistico-ordinato.md)).
  `LedgerConcurrencyIT.crossedTransfersQueueUpInsteadOfDeadlocking` forces that interleaving.
- **Checks under the lock.** The balance is read after the lock is taken, so two payments queued on
  the same account cannot both spend it
  (`LedgerConcurrencyIT.twoPaymentsQueuedOnTheSameAccountCannotBothSpendTheBalance`).
- **Time limits.** A transaction waits at most 3 s for a lock (`503 ACCOUNT_BUSY`) and 5 s for a
  statement; both are set per transaction with `set_config(…, true)`.
- **Amounts** are integers in minor units, never floating point ([ADR-0004](adr/0004-importi-in-unita-minori.md)).

Detail: [domain model](DOMAIN_MODEL.md) (invariants and the race-condition catalogue),
[ADR-0003](adr/0003-ledger-partita-doppia.md).

## 4. The database as the last line of defence

The Java code enforces the rules; PostgreSQL enforces them again, so a bug cannot silently corrupt the
ledger.

| Rule | How PostgreSQL enforces it | Test |
|---|---|---|
| Every transfer has one DEBIT and one CREDIT of the same amount | a deferred constraint trigger checks each transfer at commit | `LedgerConstraintsIT.aTransferWithoutItsCreditIsInsertedButCannotBeCommitted` |
| A transfer never mixes currencies | composite foreign keys on `(account id, currency)` | `aTransferInAnotherCurrencyIsRejectedByTheCompositeForeignKey` |
| History is append-only | the application role has `SELECT, INSERT` on transfers and entries, no `UPDATE` or `DELETE` | `transfersAndEntriesCanNeverBeChangedNorDeleted` |
| Only some account columns change | column-level `UPDATE` privileges (balance, sequence, status, closing time) | `theIdentityOfAnAccountCanNeverChange` |
| A customer balance stays above its minimum | `CHECK` constraint, besides the check under the lock | `theBalanceOfACustomerAccountCannotGoBelowItsMinimum` |

Three database roles: the superuser only creates the other two; `bankingsim_owner` runs the Flyway
migrations; the application connects as `bankingsim_app`, which owns nothing and has only the grants
written in the migrations (`DatabasePrivilegesIT`, [ADR-0013](adr/0013-test-con-postgresql-reale.md)).

A reconciliation (`ReconciliationService`) re-derives every balance from the entries, checks the
running-balance chain and that the balances of each currency sum to zero. It runs at the end of the
demo and load-test seeds; there is no scheduled job or endpoint for it yet.

## 5. Idempotency and uncertain outcomes

A transfer request can time out after the server committed it. The client cannot know, and a blind
retry would pay twice. The design:

```mermaid
flowchart TD
    A["POST with Idempotency-Key"] --> B{"Response saved<br/>for this user and key?"}
    B -- "yes, same request" --> C["Replay the saved response,<br/>byte for byte,<br/>Idempotent-Replayed: true"]
    B -- "yes, different request" --> D["422 IDEMPOTENCY_KEY_REUSED"]
    B -- no --> E["Execute and save the response<br/>in the same transaction"]
    E --> F{"Committed?"}
    F -- yes --> G["201 Created"]
    F -- "no, failed" --> H["Nothing saved:<br/>the key can be used again"]
```

- The key is scoped to the user and the operation; the request is compared by a SHA-256 hash of its
  canonical JSON. Concurrent requests with the same key wait on a transaction-scoped advisory lock and
  then receive the replay ([ADR-0006](adr/0006-idempotenza.md)).
- `BankingApiIT.twentyIdenticalRequestsInParallelMakeOneTransfer` and the load test (1,045 keys sent 9
  times each: 1,045 transfers) check it.
- **In the browser** the key is created before sending and kept in `localStorage` as a pending
  operation. After a lost response the page asks `GET /api/v1/idempotency-keys/{key}` what happened
  instead of sending again; an unresolved outcome is checked again for up to 23 hours
  (`pendingOperations.ts`). A double click on the confirmation sends one request. Both are covered by
  Playwright scenarios.

## 6. Authentication and sessions

[ADR-0008](adr/0008-autenticazione-jwt-refresh-rotation.md), in Italian.

- **Passwords:** Argon2id (19 MiB, 2 iterations), at most 4 hashes at a time; beyond that the server
  answers `503` at once instead of queueing CPU work.
- **Access token:** a JWT signed with RS256, valid for 10 minutes, kept in memory by the front end
  (never in `localStorage`).
- **Refresh token:** a random 256-bit value in an `HttpOnly`, `Secure`, `SameSite=Strict` cookie
  scoped to `/api/v1/auth`; only its hash is stored. Every use rotates it. A token used again more than
  10 seconds after its rotation is treated as stolen and the whole session is revoked
  (`RefreshReuseIT`).
- **Several tabs:** the front end renews the session in one tab at a time with the Web Locks API.
- **Lockout:** 5 consecutive failed sign-ins lock the sign-in for 15 minutes (`LoginLockoutIT`).
- **Current authorisation:** a token issued before a password change can still read, but can no longer
  move money (`BankingApiIT.anOutdatedAccessTokenReadsButNoLongerMovesMoney`).
- **Refresh and logout** accept only the configured front-end origin. CSRF tokens are not used: the API
  authenticates with a bearer token, and the only cookie is `SameSite=Strict` with an origin check.

## 7. Events after the commit: outbox and analytics

The spending analytics are a projection, updated asynchronously. Consistency is strict for money and
eventual for the analytics: a new movement appears in the charts within a couple of seconds.

```mermaid
sequenceDiagram
    autonumber
    participant PS as PostingService
    participant OB as platform.outbox tables
    participant W as OutboxWorkerService
    participant MP as MovementProjector
    participant M as analytics.movement

    PS->>OB: INSERT event TransferPosted v1 and one delivery per consumer
    Note over PS,OB: same transaction as the transfer
    loop every second
        W->>OB: SELECT ... FOR UPDATE SKIP LOCKED LIMIT 1
        W->>MP: handle the event
        MP->>M: INSERT ... ON CONFLICT (entry_id) DO NOTHING
        W->>OB: mark the delivery DONE, COMMIT
    end
```

- An event exists only if its transaction commits (`OutboxIT.anEventExistsOnlyIfItsTransactionCommits`).
- One transaction per delivery; a failure is retried later with a growing wait, and after 10 attempts
  the delivery is `DEAD` (`aConsumerThatAlwaysFailsEndsInDeadAfterTenAttempts`).
- Two workers never handle the same delivery twice (`twoWorkersOnTheSameQueueHandleEachDeliveryOnce`),
  and the projection is idempotent by entry identifier, so a redelivery changes nothing.
- At startup the backend adds to the projection any entry it is missing (a backfill). It re-reads the
  whole ledger: about 71 minutes at 5 million entries in the load test, a known limitation (DI-27).

## 8. Observability

- **Micrometer** counts in the backend: transfers posted and refused (by reason), amounts, lock waits,
  posting duration, outbox lag and deliveries, sign-ins by outcome, refresh-token reuse, plus the
  standard HTTP, JVM and HikariCP metrics. Business counters are incremented **after the commit**, so
  a rolled-back transfer is never counted (`MetricsIT`). No label ever holds a user, an account or an
  amount, nor a local folder: the disk gauges name the directory relative to the working directory.
- **Spring Boot Actuator** exposes only `health` (liveness and readiness) and `prometheus`, on a
  management port bound to `127.0.0.1`. The application port has no `/actuator`.
- **Prometheus** scrapes every 15 seconds; **Grafana** shows two dashboards, technical and operations,
  generated from code (`infra/observability/grafana/generate-dashboards.mjs`) and versioned.
- Not built: alerting, distributed tracing, log aggregation. Logs are JSON (Elastic Common Schema) on
  standard output, with a request id.

## 9. What is not built

Planned in the design documents, not implemented: notifications, budgets and alerts, reversals and the
operator section, the nginx reverse proxy with rate limiting and security headers, container images
for the application, the generated OpenAPI document. The current status of each milestone is at the
top of the [implementation plan](IMPLEMENTATION_PLAN.md), and every open question is in the
[design issue register](DESIGN_ISSUES.md).
