# Transactional Banking Simulator — Implementation Plan

> **Status:** draft 1.1 · Revised after the independent review of Phase 0.
>
> **Related documents:** [Requirements](PRODUCT_REQUIREMENTS.md) · [Architecture](SOFTWARE_ARCHITECTURE.md) · [Domain model](DOMAIN_MODEL.md) · [API specification](API_SPECIFICATION.md) · [Design issues](DESIGN_ISSUES.md) · [ADRs](adr/README.md)

## Current status

What is implemented and verified by tests that have been run, milestone by milestone. "Partial" lists what is missing; no partial milestone is declared complete.

| Milestone | Status | Implemented | Missing |
|---|---|---|---|
| M0–M4 | Complete | Foundations, ledger, identity, API, front end and demo; front end later redesigned | — |
| M5 | Partial | FR-ID-04, FR-ID-06, FR-ID-07, FR-ID-08; synchronous audit (`V5`) and audit of `404`s (DI-20); current check (DI-19) on the existing endpoints; endpoint matrix; Web Locks (DI-18 in part); security headers on API responses | nginx, rate limiting, security headers for the web application (served by nginx), Docker images, application Compose, OpenAPI check in CI, Playwright through nginx |
| M6 | Partial (core) | Outbox (`V6`), worker according to DI-21, `TransferPosted` v1 (DI-22) | Notifications, RC-16 with a real process stop, cleanup of deliveries, monitor |
| M7 | Not started | — | Operations section, durable jobs (DI-24), reversals |
| M8 | Level 1 almost complete | Projection (`V7`), spending by category, inflows and outflows per month, rebuild and backfill, history generator, analytics page | Rebuild as a durable job (DI-24); real reversals (M7); level 2: budgets and alerts |
| M9 | Partial (almost complete) | Metrics of §12.2 with `MetricsIT` (increment after commit, no identifiers in the scrape, pre-registered series); HikariCP pool, HTTP and JVM; Actuator on management port 8091 bound to 127.0.0.1, only `health` and `prometheus`; liveness and readiness; JSON logs and graceful shutdown; Prometheus and Grafana with the Compose profile `observability` and two versioned dashboards, verified with real traffic | Readiness test with the database down; write semaphore metrics (DI-23: the semaphore does not exist); dashboard with the continuous simulator (FR-SI, not implemented); alerts |
| M10 | Partial | Isolated and marked load environment (DI-31: `infra/perf`, `PerfSeed`, `PerfDatabaseGuardIT`); k6 scenarios A–D with accounting checks after every run; SQL volume loader (5.08 million entries) with the trigger's cost; `EXPLAIN` plans of the statement and of the analytics; pool experiment; JFR without pinning; `503` for the exhausted pool; [measurement report](PERFORMANCE_REPORT.md) | DI-23 (limit on writes or per account, worker with its own connections); index by direction and period in sequence numbers (DI-30); backfill with watermark; repetitions for variance; JFR on B; decisions of Domain §14 and update of the ADRs |
| M11 | Not started | — | Polish |

## 1. Organisation of the work

The project also serves to learn the mechanisms it rests on: Java, Spring Boot, JPA, Hibernate, Flyway, PostgreSQL. For this reason a milestone is not finished when the tests pass: it is finished when it is clear why they pass and what would make them fail.

### 1.1 Cycle of a milestone

1. **Design prerequisites.** The issues in the [register](DESIGN_ISSUES.md) gated on this milestone must be decided before starting.
2. **Short plan.** Files that will be touched, order of the steps, delicate points.
3. **Implementation in small steps.** Each step has its green tests and a commit.
4. **Analysis** of the key mechanisms, on the code just written.
5. **Experiments.** Deliberate changes that break something, to see the mechanism fail. They are reverted immediately after.
6. **Closure.** Check of the completion criteria, update of documents, issue register and ADRs.

### 1.2 Conventions

- **Branches:** one per milestone (`m1-ledger`), merged into `main` when the criteria are met. Tag `demo-core` for the core demo and `v1.0.0` for the release.
- **Commits:** small, in Conventional Commits format (`feat(ledger): …`, `test(ledger): …`, `docs: …`), in English.
- **Flyway migrations:** a single sequence of versions (`V1__`, `V2__`, …), files grouped by module. A migration already merged into `main` is never modified: a new migration is added.
- **ADRs:** from the first implementation commit, an accepted ADR is not rewritten. If a decision changes substantially, a new ADR supersedes the previous one.
- **Abbreviated paths** used in this document:

| Abbreviation | Path |
|---|---|
| `…/` | `backend/src/main/java/io/github/gurmilansdev/bankingsim/` |
| `test/…/` | `backend/src/test/java/io/github/gurmilansdev/bankingsim/` |
| `db/` | `backend/src/main/resources/db/migration/` |
| `fe/` | `frontend/src/` |

### 1.3 Definition of "done"

It applies to every milestone, in addition to the specific criteria.

- `./mvnw verify` green: unit, integration, database constraints, concurrency, architecture.
- Front end (when touched): lint, type check, tests and build green.
- The database is created from scratch with the migrations alone.
- The milestone's concurrency tests force the dangerous interleaving (section 9 of the [domain model](DOMAIN_MODEL.md#9-race-condition-catalogue)) and are also repeated without failures.
- The milestone's acceptance criteria are automated, or verified by hand with a written procedure when automation is not reasonable.
- The register's issues gated on this milestone are resolved (implemented and verified) or postponed with a written reason.
- Documents and ADRs are updated if a decision has changed.
- No secrets in the repository.

## 2. Overview

### 2.1 Phases and levels

- **Phase 1, core demo (M0–M4).** It is an independent milestone, with its own acceptance criteria (section 4) and the `demo-core` tag.
- **Level 1 of v1 (M5–M11).** It is the commitment of the release.
- **Level 2.** Extensions to do if the observed velocity allows it, in a fixed order (section 6). The plan's margin is made of features that can be postponed, not of checks that can be sacrificed.

| Phase | Milestone | Content |
|---|---|---|
| 1 | [M0](#m0--foundations) | Foundations |
| 1 | [M1](#m1--ledger-engine) | Ledger engine |
| 1 | [M2](#m2--identity-and-sessions) | Identity and sessions |
| 1 | [M3](#m3--accounts-transfers-and-idempotency-api) | Accounts, transfers and idempotency API |
| 1 | [M4](#m4--minimal-front-end-and-demo) | Minimal front end and demo |
| ★ | **Core demo** | Section 4 |
| L1 | [M5](#m5--advanced-security-audit-and-nginx) | Advanced security, audit and nginx |
| L1 | [M6](#m6--outbox-and-notifications) | Outbox and notifications |
| L1 | [M7](#m7--essential-operations-and-background-jobs) | Essential operations and background jobs |
| L1 | [M8](#m8--analytics-and-simulator) | Analytics and simulator |
| L1 | [M9](#m9--observability) | Observability |
| L1 | [M10](#m10--volume-and-load) | Volume and load |
| L1 | [M11](#m11--polish) | Polish |
| L2 | — | Extensions, in order of priority |

```mermaid
flowchart LR
    M0 --> M1
    M0 --> M2
    M1 --> M3
    M2 --> M3
    M3 --> M4
    M4 --> M5
    M1 --> M6
    M5 --> M7
    M6 --> M7
    M3 --> M8
    M6 --> M8
    M7 --> M9
    M8 --> M9
    M9 --> M10
    M10 --> M11
```

**Why this order.**

1. **The ledger comes before the API.** The correctness of money is built and demonstrated without HTTP in the way, where tests are simpler and failures easier to read.
2. **Identity comes before the accounts API.** The ownership check requires an authenticated user.
3. **The demo is a vertical slice.** It must work from the interface to the database, not be a set of separate parts.
4. **nginx and advanced security come right after the demo** (M5): renewal across several tabs and cookies must be tested in the browser through the proxy.
5. **Audit precedes the operations section.** An operator action without a trace is not acceptable, not even for a day.
6. **The outbox precedes analytics and notifications**, which are its consumers.
7. **Observability precedes load measurements.** A load test without metrics says that something is slow, not why.
8. **Extensions are at the end**, so what is postponed is a feature and not a check.

### 2.2 Checkpoints

| When | Expected condition | If it is not met |
|---|---|---|
| End of M0 | Testcontainers works on this machine. | The environment is fixed before going on: no work on the domain without tests on real PostgreSQL. |
| End of M1 | Ledger tests and database constraints complete and green. | The demo waits. Neither the ledger tests nor the database constraints are cut. |
| End of M4 | Core demo passed (section 4). | If it is not, the scope of level 1 is revised, starting from M11 and the M7 interface. |
| After the demo | Review of the scope of M5–M11 in the light of M0–M4. | Update of the plan and of level 2. |
| End of M8 | Level 1 analytics complete. | Final decision on level 2 and on the size of the M10 load. |

## 3. Milestones

### M0 — Foundations

**Goal.** A repository that compiles, tests and starts, with the cross-cutting conventions already in place, so that every following milestone adds only domain.

**Design prerequisites.** [DI-06](DESIGN_ISSUES.md#resolved-in-the-phase-0-documentation) (no foreign keys between schemas), DI-07 (Spring Modulith named interfaces), DI-32 (test strategy).

**Features.**

- Maven project generated by Spring Initializr (Spring Boot 4.1.x, Java 21), with the `mvnw` wrapper. Initial dependencies: web, validation, data-jpa, security, oauth2-resource-server, actuator, flyway, PostgreSQL driver, Testcontainers, Spring Modulith.
- `.gitattributes` that normalises line endings (the `mvnw` script must keep LF).
- Docker Compose with PostgreSQL for development; initialisation script that creates the users `bankingsim_owner` and `bankingsim_app`.
- Migration `V1`: module schemas, owned by `bankingsim_owner`, with `USAGE` for `bankingsim_app`. Privileges on objects are granted with explicit `GRANT`s in the migration that creates them.
- Module packages; `@NamedInterface` on the exposed sub-packages of `platform`; architecture test active.
- Error format: `ProblemDetail`, global exception handler, enumeration of application codes.
- `X-Request-Id` filter that populates the logging context; JSON logs.
- `Clock` as a bean; profiles `local`, `test`, `demo`.
- Common base for integration tests: a shared PostgreSQL container; the application connects as `bankingsim_app` and Flyway as `bankingsim_owner`, with explicitly configured credentials.
- Test utility for forced interleavings: a test connection that holds a lock and a wait that observes `pg_stat_activity`.
- Test that verifies the absence of foreign keys between schemas.
- Temporary security chain that denies everything except the health probe.
- CI with GitHub Actions for the backend (green once the repository is published).
- Check of the compatibility with Spring Boot 4.1 of the libraries outside the BOM (springdoc, Spring Modulith) and decision on the fallbacks.

The front-end scaffold is moved to M4, where it is needed.

**Dependencies.** None.

**Files and modules.** `backend/pom.xml`, `mvnw`, `.gitattributes`, `application.yml` and per-profile variants, `…/BankingSimulatorApplication.java`, `…/platform/` (`web`, `time`, `security` with `package-info.java`), `db/V1__create_schemas.sql`, `test/…/ModularityTest.java`, `test/…/support/` (integration test base, interleaving utilities), `infra/compose.yaml`, `infra/postgres/init/`, `.github/workflows/ci.yml`, `.gitignore`, `.editorconfig`, `README.md`.

**Java and Spring concepts.**

- **Maven:** lifecycle (`validate` → `compile` → `test` → `package` → `verify`), dependency scopes, BOM and `dependencyManagement`. It is the equivalent of `package.json` with locked versions or of NuGet's Central Package Management.
- **Starters and auto-configuration:** how Spring decides which beans to create (`@ConditionalOnClass`, `@ConditionalOnMissingBean`) and how to read its report. It is the equivalent of ASP.NET Core's `AddXxx` methods, but triggered by the presence of a library instead of an explicit call.
- **`ApplicationContext`:** beans, component scanning, lifecycle, singleton scope.
- **Configuration:** profiles, order of precedence of properties, `@ConfigurationProperties` with records (the equivalent of `IOptions<T>`).
- **Flyway** with credentials separate from the application's; PostgreSQL privileges granted with explicit `GRANT`s in every migration (`ALTER DEFAULT PRIVILEGES` as an alternative worth knowing).
- **Spring Modulith:** application modules, internal packages, named interfaces.
- **Servlet filters** and logging context (MDC), the equivalent of a middleware.
- **Jackson 3**, used by Spring Boot 4: the packages change compared with many guides still in circulation.

**Tests.**

- Start of the application context.
- Architecture test (Spring Modulith); a deliberate use of an internal class of `platform` makes it fail.
- Migrations applied on an empty database; no foreign keys between schemas.
- The application user has no owner privileges (proof that the test configuration is correct).
- A request to a non-existent route produces an error in the standard format with `requestId`.
- The `X-Request-Id` header received is returned in the response.

**Completion criteria.**

- `./mvnw verify` green locally.
- `docker compose up -d db` starts the database; the application starts with the `local` profile.
- The decision on the libraries outside the BOM is recorded (in the relevant ADR, if there is a fallback).

**Risks.**

- Libraries not yet aligned with Spring Boot 4.1. Fallback: ArchUnit for the boundaries; OpenAPI document written by hand.
- Testcontainers with Docker Desktop on Windows and with the installed Docker Engine version (29.x): compatibility must be checked in the first hour.
- With `@ServiceConnection` the test application would connect as the container's superuser, and the privilege tests would pass for the wrong reason.

**Experiments.**

- Start with `--debug` and read the auto-configuration report: why is there a `DataSource` that nobody declared?
- Remove the PostgreSQL driver from the dependencies and read the startup error.
- Remove `@NamedInterface` from a sub-package of `platform` and see the architecture test fail.

### M1 — Ledger engine

**Goal.** The accounting core, correct under concurrency and protected by the database, before any API.

**Design prerequisites.** DI-01 (double entry in the database), DI-02 (immutable columns), DI-03 (system accounts as payees), DI-04 (scalar reads before the lock), DI-05 (timeout hierarchy). All resolved in the documentation.

**Features.**

- `Money` and account number (`AccountNumber`) with mod 97 check digits.
- Entities `Account`, `Transfer`, `LedgerEntry`. The `debit` and `credit` operations enforce the invariants; immutable columns are `updatable = false`.
- Ledger migration `V2`:
  - tables and `CHECK` constraints;
  - uniqueness of `(id, currency)` on accounts and composite foreign keys from `transfer` and `ledger_entry`;
  - deferred *constraint trigger* `transfer_balanced`;
  - append-only privileges on `transfer` and `ledger_entry`, and column privileges on `account`;
  - system account `WORLD` with `accepts_customer_transfers = false`.
- Internal API of the module (`LedgerPostingApi`) to post `TRANSFER`, `DEPOSIT` and `WITHDRAWAL`, with an optional precondition on the account's sequence number (used by the seed in M4 and by the simulator in M8).
- Flow of [section 6.3 of the domain model](DOMAIN_MODEL.md#63-posting-a-transfer): resolution with projections; a single component that decides the lock order; locks with separate statements; checks under the lock.
- Choice and verification of the mechanism that enforces the transaction's maximum times (section 10.3 of the [architecture](SOFTWARE_ARCHITECTURE.md#103-timeouts)).
- Reconciliation with the four checks, in `REPEATABLE READ`, with outcome `FAILED` and a list of discrepancies.
- Generation of version 7 UUIDs.
- Domain exceptions linked to the error codes.

The idempotency, audit and event steps of the flow are added in M3, M5 and M6.

**Dependencies.** M0.

**Files and modules.** `…/shared/Money.java`, `…/ledger/LedgerPostingApi.java` (public), `…/ledger/domain/` (entities, `AccountNumber`, statuses, exceptions), `…/ledger/application/` (posting service, lock ordering, reconciliation), `…/ledger/persistence/` (repositories with locks, projections, reconciliation queries), `db/V2__ledger.sql`, `test/…/ledger/`.

**Java, Spring, JPA, Hibernate, Flyway and PostgreSQL concepts.**

- **JPA entities and lifecycle:** transient, managed, detached. The **persistence context** and **dirty checking** correspond to EF Core's `DbContext` and change tracker. The `flush` and the order of SQL statements.
- **Identity map of the persistence context:** why a locking query returns an instance already loaded without reloading its state, and why preliminary reads use projections.
- **Spring Data projections** (records or interfaces) versus entities.
- **`updatable = false`** and why Hibernate, by default, updates every column of a modified entity; `@DynamicUpdate` as an alternative.
- **`@Transactional` as an AOP proxy.** Why an internal call within the same class does not open a transaction. Why by default rollback happens only for unchecked exceptions, not for checked ones: it is an important difference from `TransactionScope` in .NET.
- **Propagation** of transactions (`REQUIRED`, `REQUIRES_NEW`, `MANDATORY`).
- **`@Lock(PESSIMISTIC_WRITE)`** and the SQL that Hibernate actually generates.
- **PostgreSQL:** `READ COMMITTED` and the re-read of the row after waiting for a lock; `REPEATABLE READ` as a consistent snapshot; deferrable constraints and *constraint triggers*; composite foreign keys; column privileges; `lock_timeout`, `statement_timeout`, `transaction_timeout`.
- **Flyway:** versioned migrations, checksums, why an applied migration is not modified.
- **Records and value objects;** `equals` and `hashCode` on entities.
- **Sequences and batch inserts** in Hibernate.
- **Concurrent tests:** forced interleavings with locks held by the test; `ExecutorService` with virtual threads and `CountDownLatch` for repetitions.

**Tests.**

- **Unit:** `Money` (scale, overflow, different currencies), account number check digits.
- **Integration:** basic transfer; insufficient funds without any change; error injected halfway through the transaction with full rollback (NFR-C1); invalid amounts and accounts; transfer to `WORLD` rejected (INV-18).
- **Database constraints**, with the application user and a real commit:
  - transfer without a credit, credit with a different amount, debit on an account other than the payer: the commit fails (INV-01, NFR-C6);
  - transfer in a currency different from that of an account: rejected by the composite foreign key (INV-07);
  - `UPDATE` and `DELETE` on `transfer` and `ledger_entry` fail (INV-06);
  - `UPDATE` of an account's currency, holder or number fails (INV-19).
- **Concurrency**, with a reconciliation at the end of each: double spending (RC-01), crossed transfers (RC-02), account loaded before the lock (RC-03).
- **Maximum times:** lock held by the test beyond the limit → `ACCOUNT_BUSY` within the expected time; transaction beyond the maximum duration → rollback without effects.
- **Reconciliation:** balances of two accounts altered by +x/−x by the owner user → outcome `FAILED` with the two discrepancies.

**Completion criteria.**

- All the tests above are green, also in repeated runs.
- The SQL issued for the lock, the mechanism of the maximum times and the order of the `INSERT`s with respect to the foreign keys are observed and recorded in the implementation notes of [ADR-0005](adr/0005-lock-pessimistico-ordinato.md) and [ADR-0003](adr/0003-ledger-partita-doppia.md).
- The reconciliation gives `PASSED` after every concurrency test.

**Risks.**

- Hibernate inserts the entries before the transfer and violates the non-deferred foreign key. Fallback: deferrable foreign key, or ordering of inserts.
- Hibernate's behaviour with locks and wait times different from expected. Fallback: `SET LOCAL` in explicit SQL.
- Time spent perfecting the model. Countermeasure: the model is already fixed in the domain model; that is what gets implemented.

**Experiments.**

- Remove the lock and re-run RC-01 as a plain parallel test: it fails, but **not always**. Then with the forced interleaving: it fails **every time**. This is why the concurrency tests force the order.
- Invert the lock order in a single path and provoke a deadlock; read the `40P01` error in the PostgreSQL log.
- Load the account as an entity before the lock and see the stale balance used in the check.
- Insert from `psql`, as the application user, a transfer with a single entry: the `INSERT` succeeds, the `COMMIT` fails. It is the behaviour of a deferred constraint.
- Remove `updatable = false` from a column and see Hibernate's `UPDATE` rejected by the database.
- Call the transactional method through `this` and verify that no transaction is opened.
- Throw a checked exception inside a transaction and verify that the data stays written.

### M2 — Identity and sessions

**Goal.** Authenticated users with tokens of a verified profile and sessions revocable atomically; everything else denied.

**Design prerequisites.** DI-12 (JWT profile), DI-13 (committed security outcomes), DI-14 (families and security version), DI-15 (limit on hashes).

**Features.**

- FR-ID-01, FR-ID-02, FR-ID-03, FR-ID-05: sign-up, login, renewal with rotation, logout. FR-ID-10: atomic revocation mechanism.
- Migration `V3`: `app_user` with `security_version`, `user_role`, `refresh_token_family`, `refresh_token`.
- Issuing of JWTs according to the profile of [ADR-0008](adr/0008-autenticazione-jwt-refresh-rotation.md) and their validation with the resource server support: RS256 only, `typ`, `iss`, `aud`, mandatory claims, 30-second tolerance.
- Development keys generated by a script into a folder excluded from git; in tests, generated in memory for each context.
- Login: Argon2id verification outside the transaction, bounded by a semaphore; then, in a transaction, `SELECT … FOR SHARE` on the user and check of hash, version and status.
- Renewal: `FOR SHARE` on family and user, consumption with a conditional `UPDATE`, successor in the same family. A token already consumed gets `401 REFRESH_TOKEN_INVALID`; the tolerance between tabs and reuse detection arrive in M5.
- Logout: revocation of the family.
- `Origin` check on renewal and logout; `Cache-Control: no-store` on responses with tokens; `HttpOnly` cookie.
- Authentication use cases that return a result (`sealed interface`), introduced with the failed-attempt counter, which is committed even when the response is `401`. The lockout policy arrives in M5.
- `CurrentUser` abstraction in `platform`, used by the other modules to know the user without depending on Spring Security.
- Final security chain: stateless, default deny, `401` in the standard format.

**Dependencies.** M0.

**Files and modules.** `…/identity/` (public API, `web`, `application`, `domain`, `persistence`), `…/platform/security/` (chain configuration, token validators, `CurrentUser`, role conversion), `db/V3__identity.sql`, `infra/scripts/generate-dev-keys`, `test/…/identity/`.

**Java and Spring concepts.**

- **Spring Security architecture:** `DelegatingFilterProxy` → `FilterChainProxy` → `SecurityFilterChain`, and the order of the filters. It is ASP.NET Core's middleware pipeline, but with multiple chains selected by path.
- **`Authentication` and `SecurityContextHolder`:** the current user lives in a `ThreadLocal`, the equivalent of `AsyncLocal<T>` or `AsyncLocalStorage`.
- **Resource server:** `JwtDecoder`, token validators (issuer, audience, time, type), conversion of claims into authorities (`ROLE_…`); `JwtEncoder` for issuing.
- **Delegating `PasswordEncoder`** and the `{argon2}` prefix in the hash.
- **`sealed interface` and `switch` with pattern matching** (Java 21): closed results of the use cases, checked by the compiler. It is the equivalent of TypeScript's discriminated unions.
- **Concurrency in Java:** `Semaphore` and why, with virtual threads, it is preferable to a `synchronized` block.
- **PostgreSQL:** `FOR SHARE` versus `FOR UPDATE` and how they conflict.
- **`ResponseCookie`**, stateless session policy, reasoning about CSRF; constant-time login.

**Tests.**

- Sign-up → login → `GET /me`.
- Token profile: altered signature, different algorithm or `none`, wrong `typ`, `iss` or `aud`, missing claims, token not yet valid or expired → `401`.
- Renewal rotates the token; the previous token is no longer valid; logout → family revoked.
- Renewal against revocation, with forced order in both directions (RC-23); login against a change of hash and version simulated by the test (RC-24).
- Failed attempt: counter incremented and visible from a new connection, despite the `401` response; parallel attempts → exact counter (RC-12).
- Limit on hashes: logins beyond the limit → immediate `503`.
- `Origin` absent, `null` or different → `403 ORIGIN_NOT_ALLOWED`; `Cache-Control: no-store` present.
- Argon2 format of the hash (NFR-S1); unique email even with parallel sign-ups (RC-09).
- Non-existent email and wrong password produce the same response.
- No endpoint outside `/auth` answers without a token.

**Completion criteria.** The full flow works through MockMvc with the real security chain; no private key in the repository.

**Risks.**

- Many guides on Spring Security describe removed APIs (for example `WebSecurityConfigurerAdapter`). Countermeasure: only the official documentation of the version in use; the exact API of the validators must be checked there.
- Argon2 slows down the test suite. Countermeasure: reduced parameters in the `test` profile.
- The `Secure` cookie on `http://localhost`: the main browsers treat `localhost` as a secure context, but it must be checked on the browser in use.

**Experiments.**

- Print the list of filters of the chain at startup and follow their order.
- Sign a token with the wrong `aud` using the correct key and see it rejected.
- Remove `FOR SHARE` from the renewal and reproduce RC-23 with the forced interleaving.
- Throw an exception instead of returning a result and see the attempt counter go back with the rollback.

### M3 — Accounts, transfers and idempotency API

**Goal.** The core exposed over REST, with saved-response idempotency, outcome checks, ownership checks and cursor pagination.

**Design prerequisites.** DI-08 (saved response), DI-09 (idempotency in the service), DI-10 (retention window), DI-11 (outcome checks, API part).

**Features.**

- Accounts: FR-AC-01 (with the limit of 5 protected by an advisory lock, RC-08), FR-AC-02, FR-AC-03, FR-AC-04.
- Transfers: FR-TR-01, FR-TR-04, FR-TR-05, FR-TR-06; payee check API (FR-TR-07, the interface arrives in M5).
- Idempotency in `platform` (migration `V4`):
  - advisory lock on the key;
  - canonical fingerprint;
  - saved response (status code, `Location`, exact body);
  - the controller always sends the saved body.
- `GET /idempotency-keys/{key}` with outcomes `COMPLETED`, `IN_PROGRESS` and `404` (FR-TR-10, API part).
- Opaque cursors bound to the filters.
- OpenAPI document generated and saved in the repository; TypeScript types generated. The alignment check in CI arrives in M5.

**Dependencies.** M1, M2.

**Files and modules.** `…/ledger/web/` (controllers and DTOs), `…/ledger/application/` (account and transfer use cases), `…/platform/idempotency/`, `…/platform/web/` (cursors, translation of constraint errors), `db/V4__idempotency.sql`, `backend/openapi.json`, `test/…/ledger/web/`, `test/…/platform/idempotency/`.

**Java and Spring concepts.**

- **Request lifecycle in Spring MVC:** `DispatcherServlet`, `HandlerMapping`, argument resolvers, `HttpMessageConverter`. It is the path that routing, model binding and formatters cover in ASP.NET Core.
- **Bean Validation:** `@Valid`, custom constraints (`ConstraintValidator`), errors collected per field.
- **DTOs as records;** why entities are never serialised.
- **Sending an already serialised body** (`ResponseEntity` with the saved JSON) and still documenting its schema for springdoc.
- **Exception translation:** from the violation of an SQL constraint to `DataIntegrityViolationException`, up to an application code.
- **Native SQL** with `JdbcClient`; PostgreSQL **advisory locks** (`pg_advisory_xact_lock`) for idempotency and *write skew*.
- **Cursor pagination** and composite indexes.
- **springdoc:** how the OpenAPI document is derived from controllers and annotations.

**Tests.**

- **Idempotency:**
  - repetition in sequence (RC-04);
  - 20 identical requests in parallel, one transfer and 19 replays with a body identical byte for byte (RC-05, INV-11, INV-21);
  - same key with different content → `422`;
  - an error does not consume the key;
  - account opened, used, opening repeated → original body with balance `0.00`;
  - transfer, change of the payer's name, replay → original names;
  - key expired but not yet removed (clock +25 hours) → replay; after the cleanup → new execution.
- **Outcome checks:**
  - key lock held by the test → `IN_PROGRESS` (RC-25);
  - test filter that discards the response after the commit → `COMPLETED` with the same `Location`, then a new `POST` with the same key is a replay, and there is only one transfer;
  - key never used → `404`;
  - another user's key → `404`.
- **Ownership:** for every endpoint with an identifier, another user's resource returns `404` (NFR-S3).
- **Accounts:** parallel openings, at most 5 accounts (RC-08, INV-13); forced collision of the account number (RC-10).
- **Statement:** no duplicates or gaps with inserts between one page and the next (RC-20); invalid cursor → `400`.
- **Validation:** format of the errors per field; amount with too many decimals rejected; `WORLD` as payee → `canReceive: false` and `422`.

**Completion criteria.** The acceptance criteria of US-03, US-04, US-05 and US-06 (server part) are automated; OpenAPI document and TypeScript types are saved and aligned.

**Risks.**

- A controller that returns already serialised JSON loses the schema in the OpenAPI document. Countermeasure: schema declared explicitly in the annotations.
- springdoc compatibility (fallback decided in M0).

**Experiments.**

- Send the same request twice with `curl` and compare the SHA-256 fingerprints of the two bodies.
- Launch 20 requests in parallel with a small script and count the transfers in the database.
- Open a transaction in `psql`, take the key's advisory lock and call the check: `IN_PROGRESS`. Close the transaction and call it again.
- With 100,000 test movements, compare the execution plan of offset pagination with that of cursor pagination at increasing depth.

### M4 — Minimal front end and demo

**Goal.** The vertical slice usable from the interface, with recovery of uncertain outcomes, and the core demo.

**Design prerequisites.** DI-11 (outcome checks, client part), DI-16 (idempotent seed).

**Features.**

- Front-end scaffold: Vite, React, TypeScript, Tailwind, shadcn/ui, TanStack Query, development proxy to `/api`.
- Pages: login and sign-up, list of accounts, statement with progressive loading, transfer with confirmation. The payee check in the interface arrives in M5.
- HTTP client: access token in memory; a single renewal at a time in the same tab; idempotency key generated at confirmation and reused in the attempts.
- Uncertain outcomes, according to the [API specification](API_SPECIFICATION.md#84-client-obligations):
  - minimal record in `localStorage` (`key`, `operation`, `createdAt`);
  - "outcome to be checked" state and check through the backend, with a 60-second settling window and a 23-hour limit;
  - warning with explicit confirmation before a new transfer while an outcome is to be checked.
- Error messages in Italian derived from the application code.
- Amounts handled as strings or as `BigInt` in minor units, never as `number`; formatting with `Intl.NumberFormat`, which accepts decimal strings.
- Minimal demo data (FR-SI-01), created with the `demo` profile by an `ApplicationRunner`. Each step is idempotent by natural key and protected by the same locks as ordinary operations: email uniqueness; advisory lock per user before opening the accounts; initial deposit with the precondition "account sequence number equal to zero", checked under the account's lock.
- In the `demo` profile, reconciliation run at startup after the seed, with the outcome in the log.
- Demo script in the README.

Docker images and nginx arrive in M5.

**Dependencies.** M3.

**Files and modules.** `frontend/` (scaffold), `fe/features/auth/`, `fe/features/accounts/`, `fe/features/transfers/`, `fe/shared/api/`, `fe/shared/money/`, `fe/shared/pending-operations/`, `…/simulation/` (demo data), `README.md`.

**Java and Spring concepts.**

- `ApplicationRunner` and activation conditional on the profile.
- Idempotency of a multi-step process without a global lock: natural keys plus the domain's existing locks.

**Front-end concepts.** Caching and invalidation with TanStack Query; progressive loading with a cursor; a small state machine for the operations to be checked; fake timers in tests.

**Tests.**

- **Vitest:**
  - conversion and formatting of amounts, even very large ones, without loss of precision;
  - validation of the transfer form;
  - a single renewal for several simultaneous `401`s;
  - state machine of the operations to be checked, with every row of the API specification's table, including the 60-second and 23-hour thresholds;
  - the record in `localStorage` contains only the three allowed fields.
- **Backend:** two simultaneous seeds; seed interrupted after each step and repeated; balance totals equal to the expected ones (RC-26).
- **Manual check** with the demo script.

**Completion criteria.** The core demo criteria (section 4.1) are met. Tag `demo-core`.

**Risks.** Interface polish absorbs time. Countermeasure: default shadcn/ui components, a tidy but not customised look; loading with a "load more" button instead of infinite scrolling, if needed.

### M5 — Advanced security, audit and nginx

**Goal.** Close the security requirements, make every relevant action traceable and put the application behind the proxy.

**Design prerequisites.** DI-13 (M5 part), DI-18 (renewal across tabs), DI-19 (current check of authorisations), DI-20 (audit of masked `404`s).

**Features.**

- FR-ID-04: reuse detection, with a 10-second tolerance and `401 REFRESH_TOKEN_ROTATED` without `Set-Cookie`. Beyond the tolerance, revocation of the family committed with the result of the use case.
- FR-ID-06: temporary lockout after 5 failed attempts.
- FR-ID-07: password change with increment of the security version. FR-ID-08: profile change.
- FR-AU-01: `audit` module (migration `V5`) according to [ADR-0012](adr/0012-audit-sincrono-e-immutabilita.md). The ledger's posting flow writes the audit (step 7).
- Audit of `404`s on accounts and transfers (DI-20).
- Security version check filter on `/ops/**` and on the `POST`s that move money or open accounts (DI-19).
- Coordination of the renewal across tabs with the Web Locks API (DI-18).
- Interface for the payee check (FR-TR-07).
- Docker images (two-stage backend, front end served by nginx); nginx with same origin, rate limits, security headers and timeouts consistent with section 10.3 of the architecture; complete Docker Compose.
- CI: OpenAPI contract alignment check and image build.
- Logs without secrets (NFR-S5).
- First version of the role × endpoint matrix: the test lists every registered endpoint and fails for those not classified.

**Dependencies.** M3, M4.

**Java and Spring concepts.**

- **`MANDATORY` and `REQUIRES_NEW` propagation:** `REQUIRES_NEW` suspends the current transaction and opens another on **a second connection**. Under load it can exhaust the pool; for this reason negative outcomes of business operations are recorded after the rollback, and not inside the failed transaction.
- **Spring Security events:** `AuthenticationEntryPoint`, `AccessDeniedHandler`, authentication events.
- **Method security:** `@PreAuthorize`, SpEL expressions, the `ROLE_` prefix.
- **Listing the endpoints** through `RequestMappingHandlerMapping`; parameterised tests (`@ParameterizedTest`).

**Tests.**

- RC-11 with tolerance; reuse beyond the tolerance → family revoked, verified from a new connection.
- Lockout after 5 attempts.
- Criteria of US-02 and US-14.
- Immutability of the audit (INV-16).
- An operator's token kept, then role revocation or disabling → `401` on deposit, withdrawal, reversal and role management (NFR-S8).
- Another user's account and a non-existent account: same `404` response and same audit entry.
- Playwright with two tabs through nginx: simultaneous renewal, reversed order of responses, delayed winning response.
- No secrets in the logs of the authentication endpoints.
- Role matrix for the existing endpoints.

**Completion criteria.** NFR-S1…S8 have an automated test; NFR-S7 also has a manual verification procedure on the proxy.

**Risks.** Incorrect use of `REQUIRES_NEW` that exhausts the pool; audit volume equal to that of transfers (accepted, measured in M10); nginx and cookie configuration.

### M6 — Outbox and notifications

**Goal.** Reliable asynchronous processing and the first real consumer.

**Design prerequisites.** DI-21 (worker protocol), DI-22 (event contract), DI-23 (worker part).

**Features.**

- Outbox in `platform` (migration `V6`): `OutboxPublisher` usable only inside an active transaction; registry of consumers (`OutboxHandler` with a stable name); one delivery per consumer.
- Worker according to DI-21: one transaction per delivery, which acquires, processes and completes it; failures recorded with a conditional update; increasing wait; `DEAD` after 10 attempts; at most 1–2 connections.
- `TransferPosted` version 1, published by the ledger (step 7), with the payload defined in DI-22.
- `notifications` module (migration `V7`): consumer that creates `TRANSFER_RECEIVED` and `TRANSFER_SENT` (FR-NO-01); notifications API (FR-NO-02); security notification (FR-NO-03).
- Front end: notification icon with periodic polling and refresh when returning to the tab.
- Cleanup jobs with an advisory lock, through a utility in `platform` reused in M7.

**Dependencies.** M1 (ledger events). The security consumer uses M5.

**Java and Spring concepts.**

- **`@Scheduled`** and the scheduler; with virtual threads enabled, scheduled jobs run on virtual threads.
- **Programmatic transactions** with `TransactionTemplate`, and when to prefer them to `@Transactional`.
- **Collection injection** (`List<OutboxHandler>`): Spring collects every bean of a type, like `IEnumerable<T>` in the .NET container.
- **Savepoints and persistence context:** why a rollback to a savepoint does not bring back Hibernate's state.
- **Graceful shutdown of the worker** (`SmartLifecycle`); *at-least-once* delivery and effects applied once.

**Tests.** Rollback without an event (INV-17); real process stop halfway through a delivery (NFR-R1, RC-16); consumer that always fails and ends in `DEAD` with a test clock (NFR-R2); two workers on the same queue (RC-15); failure recorded after someone else's completion (RC-27); event delivered again without duplicates (RC-18); serialisation contract of `TransferPosted` v1; criteria of US-10.

**Completion criteria.** The delivery delay is visible in the logs; [ADR-0007](adr/0007-transactional-outbox.md) is updated with the verified polling interval.

**Risks.** Timing-dependent tests (countermeasure: scheduler disabled in tests and worker invoked directly; Awaitility where waiting is needed); worker transactions that hold connections.

**Experiments.**

- Stop the application with pending deliveries and verify that they are processed on restart.
- Start two workers and observe with `pg_locks` the rows locked by each.
- Pick up the deliveries in bulk in one transaction and process them in separate transactions: observe a second worker taking the same rows.

### M7 — Essential operations and background jobs

**Goal.** The back-office tools, each authorised and traced, and on-demand jobs that survive a restart.

**Design prerequisites.** DI-24 (background jobs), DI-25 (contracts of the operations section).

**Level 1 features.**

- FR-ID-09: roles, enabling and disabling of users, with increment of the security version.
- FR-AC-05: freezing and unfreezing of accounts (RC-06).
- FR-TR-08: deposits and withdrawals via the API; FR-TR-09: reversal (RC-07); `GET /ops/transfers/{id}`.
- FR-OP-01: search of users and accounts. FR-OP-02: audit consultation. FR-OP-03: outbox monitor and retry.
- FR-OP-04: on-demand reconciliation through a durable job (DI-24) and scheduled, with a single instance at a time (RC-19).
- Essential interface: account search, freeze and unfreeze, deposits and withdrawals, outcome of reconciliations.

**Level 2.** Interface for users and roles, audit filters, outbox monitor.

**Dependencies.** M5, M6.

**Java and Spring concepts.** Method authorisation by role; asynchronous execution with `TaskExecutor` and the `202 Accepted` pattern with a durable status resource; advisory locks for scheduled jobs and ShedLock as an alternative worth knowing; indexes for prefix search (`text_pattern_ops`).

**Tests.** RC-06, RC-07, RC-19; criteria of US-11, US-12, US-13, US-15; complete role matrix; every `Location` returned answers `200` to the actor who created the resource; process stop after the `202` and during a job; every operational action appears in the audit.

**Completion criteria.** Complete and green role matrix; no `/ops` endpoint that changes state without an audit entry.

**Risks.** The operations interface grows. Countermeasure: only the level 1 screens; the others stay in level 2.

### M8 — Analytics and simulator

**Goal.** Give data and value to the analytics features.

**Design prerequisites.** DI-27 (rebuild and backfill, including analytics reading the ledger), DI-28 (reversals in analytics), DI-29 (idempotent history generator); DI-26 (budget alerts) for level 2.

**Level 1 features.**

- Projection of movements (migration `V8`): consumer of `TransferPosted` for customer accounts, with an own-account transfer flag (FR-AN-03) and reversal semantics (DI-28).
- Spending by category (FR-AN-01), in native SQL with the `Europe/Rome` time zone.
- Rebuild of the projection through a durable job (FR-OP-05, DI-27, RC-22).
- Simulator (FR-SI-02): `CP:*` counterparties; history generator over several months through the ledger's internal API, with a fixed seed, only on accounts without movements and in chronological order (DI-29).
- Front end: spending by category page.

**Level 2.** Monthly trend (FR-AN-02); budgets with optimistic locking and uniqueness (FR-AN-04, RC-13, RC-14) and threshold alerts without omissions or duplicates (FR-AN-05, RC-17, DI-26).

**Dependencies.** M3, M6.

**Java and Spring concepts.** `JdbcClient` and SQL with window functions; `date_trunc` with a time zone; `@Version` and the translation of `OptimisticLockException` into `409`; read-only projections and their rebuild; `Clock` and seeded `Random` for reproducible data.

**Tests.** FR-AN-03; criteria of US-08; time zone boundary (23:30 UTC on 31 October belongs to November); payment and reversal in the same month, in different months, on an own-account transfer and on a deposit; rebuild with a missing, wrong and extraneous row and pending events; generator run twice without duplicates. For level 2: criteria of US-09, RC-13, RC-14, RC-17.

**Completion criteria.** A demo user has six months of plausible history; the spending page shows real data; the rebuild produces the same projection as the incremental update.

**Risks.** Time zone errors in the aggregations; generator slow because it goes through the full posting path (accepted: the M10 volume loader uses a different path).

### M9 — Observability

**Goal.** Understand what the system does without reading the code.

**Design prerequisites.** DI-23 (metrics of the pool and of the concurrency limits).

**Features.**

- Metrics of [section 12.2 of the architecture](SOFTWARE_ARCHITECTURE.md#122-metrics) and of the connection pool.
- Actuator on a separate management port; *liveness* and *readiness* health groups (NFR-O3).
- Prometheus and Grafana in Docker Compose, with versioned dashboards: one technical and one business (NFR-O2).
- Final configuration of JSON logs (NFR-O1) and graceful shutdown (NFR-R3).
- Observable outbox delay (NFR-P4).

**Dependencies.** M7, M8.

**Java and Spring concepts.** Micrometer (`MeterRegistry`, `Counter`, `Timer`, `Gauge`, tags and cardinality); Observation API; exposure of the Actuator endpoints; health indicators and groups; Prometheus's *pull* model.

**Tests.** The metrics exist and are incremented; *readiness* fails with the database down; log lines contain the request and user identifiers.

**Completion criteria.** With the simulator running, the dashboard shows transfers per second, 95th percentile duration, lock wait, pool usage, outbox delay and reconciliation outcome.

**Risks.** High-cardinality tags: never the user or account identifier as a tag.

### M10 — Volume and load

**Goal.** Replace the assumptions about performance with measurements.

**Design prerequisites.** DI-23 (saturation scenario), DI-30 (filtered statement), DI-31 (isolated bulk loading).

**Features.**

- Volume loader (FR-SI-03) on a dedicated database marked as such (DI-31): at least 5 million consistent entries, followed by a reconciliation and a check of the totals.
- Execution plans (`EXPLAIN (ANALYZE, BUFFERS)`) for the statement at different depths, also with rare filters, empty ranges and skewed distributions (NFR-P1, DI-30), and for the analytics queries (NFR-P2).
- k6 scenarios:
  - mostly reads;
  - transfers spread over many accounts;
  - transfers concentrated on a heavily used account;
  - retries with the same key;
  - simultaneous saturation of hot account, logins and worker, also measuring the requests on independent accounts (DI-23).
- Experiments on pool size, concurrency limits and maximum times; cost of the deferred trigger.
- Recording with Java Flight Recorder to look for virtual thread *pinning*.
- Measurement report `docs/PERFORMANCE_REPORT.md`: hardware, dataset, scenarios, results, limits, conclusions.
- Decision on the open points of [section 14 of the domain model](DOMAIN_MODEL.md#14-points-to-decide-with-measurements-or-during-implementation), with an update of the ADRs.

**Dependencies.** M9.

**Java and Spring concepts.** JDBC batch inserts and `COPY` through the PostgreSQL driver; table statistics and autovacuum; reading execution plans; HikariCP sizing; Java Flight Recorder and JDK Mission Control; latency percentiles and *coordinated omission* (why k6's arrival-rate executors are used).

**Tests.** Reconciliation `PASSED` and expected totals after the load and after every load scenario; the loader refuses to start on a database that is not marked.

**Completion criteria.** The report contains only measured numbers, each with its environment; the NFR-P3 threshold is confirmed or revised with a written reason.

**Risks.** Docker Desktop on Windows limits resources and alters the results (to be stated in the report); slow loading; the temptation to optimise beyond what is needed.

### M11 — Polish

**Goal.** Close v1.

**Level 1 features.**

- End-to-end tests with Playwright: login, transfer, check in the statement.
- Accessibility checklist (NFR-U1).
- Complete README: startup, demo, map of the documents. ADRs and issue register in their final state.

**Level 2.** Two instances of the application behind nginx, with the same keys: the functional suite passes against two instances (NFR-SC1); outbox and scheduled jobs without double processing (NFR-SC2).

**Dependencies.** M10.

**Completion criteria.** Every level 1 requirement implemented; every requirement not implemented is marked as "postponed" with a reason; CI green; tag `v1.0.0`.

## 4. The core demo

### 4.1 Acceptance criteria

The demo is passed when **all** the following points are true.

1. From a clean clone, following the README: `docker compose up -d db`, backend with the `demo` profile, front end with `npm run dev`.
2. `./mvnw verify` is green locally, including the database constraint tests, the M1–M4 concurrency tests and the reconciliation.
3. The seed, run twice, produces the same users, the same accounts and the same balances.
4. From the interface: login as a demo customer, list of accounts, transfer, new balance and movement in the statement.
5. The same request sent twice with the same key (with `curl`) produces two bodies with the same SHA-256 fingerprint, the second with `Idempotent-Replayed: true`, and a single movement.
6. A transfer above the balance produces an understandable error and no balance changes.
7. The request for another user's account returns `404`.
8. With the backend stopped while a transfer is being sent, the interface shows "check unavailable". After the restart the check goes from "check in progress" to "not executed" after 60 seconds; no transfer is sent without a new confirmation. The "executed but response lost" case is covered by the M3 automated test.
9. The browser's `localStorage` contains only the minimal record (`key`, `operation`, `createdAt`).
10. In the `demo` profile the reconciliation runs at startup and its outcome, `PASSED`, appears in the log.

### 4.2 Script

1. Startup according to the README.
2. Login as a demo customer: two accounts with a balance.
3. Transfer of €30.00 to the other demo customer; new balance and movement.
4. Replay with `curl` and comparison of the fingerprints.
5. Transfer above the balance.
6. Request for another user's account.
7. Transfer with the backend stopped, restart, outcome check.
8. Run `./mvnw verify` and read the concurrency and reconciliation tests.

### 4.3 Outside the demo

Payee check in the interface, nginx and rate limits, Docker images, OpenAPI contract check in CI, refresh token reuse detection, lockout after failed attempts. They all arrive in M5.

### 4.4 If the demo is late

The checkpoints of section 2.2 apply. **Not sacrificed:** concurrency tests, database constraints, idempotency with saved response, ownership checks, authentication. If needed, the interface is simplified (loading with a button, essential screens) or the demo slips.

## 5. Cross-cutting risks

| Risk | Probability | Impact | Countermeasure |
|---|---|---|---|
| The scope exceeds the time. | High | High | Levels 1 and 2, order of renunciation (section 6), checkpoints (section 2.2), review of the scope after the demo. |
| Libraries not aligned with Spring Boot 4.1. | Medium | Medium | Check in M0, fallbacks already defined. |
| Testcontainers and Docker Desktop on Windows. | Medium | High | Check in the first hour of M0; the suite also runs in CI on Linux. |
| Unstable concurrency tests. | Medium | High | Forced interleavings with locks held by the test; assertions on the final state. |
| Unexpected Hibernate behaviour (order of inserts, state not reloaded after a lock). | Medium | Medium | SQL visible in the development logs; dedicated tests; projections before the lock. |
| The code grows faster than understanding. | Medium | High | Analysis and experiments mandatory at the end of each milestone (section 1.1). |
| Load results distorted by the environment. | High | Low | Environment stated in the report; comparisons only within the same environment. |

## 6. Level 2 and order of renunciation

**Level 2 priorities**, in the order in which they are built if there is time:

1. Running with two instances (M11).
2. Monthly trend (FR-AN-02, M8).
3. Complete operations interface (M7).
4. Budgets and alerts (FR-AN-04, FR-AN-05, M8).

**Order of renunciation**, consistent with the [requirements](PRODUCT_REQUIREMENTS.md#92-release-v1): the last item of level 2 is dropped first, then the one above; if that is not enough, the M10 volume loader goes down from 5 to 1 million entries. The accounting core, idempotency, security and audit are not reduced. A postponed requirement is marked as "postponed" with a reason, never as "satisfied".
