# Transactional Banking Simulator — Software Architecture

> **Status:** draft 1.1 · Revised after the independent review of Phase 0.
>
> **Related documents:** [Requirements](PRODUCT_REQUIREMENTS.md) · [Domain model](DOMAIN_MODEL.md) · [API specification](API_SPECIFICATION.md) · [Implementation plan](IMPLEMENTATION_PLAN.md) · [Design issues](DESIGN_ISSUES.md) · [ADRs](adr/README.md)

## 1. Summary

Transactional Banking Simulator is a **modular monolith**: a single Spring Boot application, divided into modules whose boundaries are verified by a test, which uses **PostgreSQL** as its only data store. The front end is a React SPA served by nginx, which also acts as the reverse proxy to the API: browser and API share the same origin.

Six choices shape the system:

1. A transfer is a **local ACID transaction** that writes immutable double-entry ledger entries and updates the balances. The double-entry structure is **verified by the database at commit**.
2. Concurrency on accounts is governed by **pessimistic row locks acquired in a deterministic order**.
3. Sensitive operations are **idempotent** thanks to a key recorded in the same transaction, together with the response to replay. The client can **check the outcome** of an uncertain operation without repeating it.
4. Everything that happens "after" a transfer (notifications, analytics) goes through a **transactional outbox** on PostgreSQL, without a message broker.
5. Authentication uses **short-lived JWTs** and rotating opaque refresh tokens.
6. The execution model is **Spring MVC with virtual threads**: blocking code, one thread per request.

Every choice has an ADR with alternatives and consequences. This document explains how the choices fit together.

## 2. Architectural drivers

### 2.1 Qualities in order of priority

When two qualities conflict, the higher one wins.

1. **Correctness of financial data.** No wrong balance, no double execution.
2. **Security.** Isolation between users, traceability of actions.
3. **Understandability.** Whoever reads the code must be able to follow the path of a request and understand why it works. The project is also a learning exercise, so an explicit mechanism is preferred to a hidden one.
4. **Operability.** Observable system state, diagnosable failures.
5. **Performance.** Designed with care, stated only after measurement.

### 2.2 Constraints

- Limited time, a single person.
- A working core demo before the advanced features.
- Running on a single development machine (Windows 11, Docker Desktop).
- Reference stack: Java, Spring, React, SQL.

These constraints explain most of the "no"s in this document: every extra component has to be installed, configured, understood and kept alive.

## 3. Overview

```mermaid
flowchart LR
    B["Browser<br/>React SPA"] -->|"HTTP(S), same origin"| N["nginx<br/>static files + reverse proxy"]
    N -->|"/api/*"| A1["Spring Boot<br/>instance 1"]
    N -->|"/api/*"| A2["Spring Boot<br/>instance 2 (optional)"]
    A1 --> DB[("PostgreSQL")]
    A2 --> DB
    P["Prometheus"] -->|"metrics scrape"| A1
    P --> A2
    G["Grafana"] --> P
```

| Component | Responsibility | State it keeps |
|---|---|---|
| React SPA | User interface; keeps the access token in memory. | None that survives closing the tab. |
| nginx | Serves the static files, forwards `/api/*`, rate-limits the authentication endpoints, balances between instances. | None. |
| Spring Boot application | REST API, domain rules, outbox worker, scheduled jobs. | None between one request and the next. |
| PostgreSQL | The only data store: domain, outbox, idempotency, audit. | All the state of the system. |
| Prometheus and Grafana | Collection and display of metrics. | Time series, not critical. |

All the state lives in the database. It is the property that makes the application instances interchangeable and the system simple to reason about; it is also the reason why the database is the point where the system will stop scaling.

## 4. Architectural style: modular monolith

**Problem.** Seven functional areas must stay separate, but a transfer must update accounts, movements, idempotency and audit atomically.

**Choice.** A single process and a single database, with modules that communicate through public interfaces and events. In a monolith atomicity costs a local transaction.

| Alternative | Why it was not chosen |
|---|---|
| Microservices | The transfer would cross several services: sagas and compensations would be needed to get what a local transaction gives for free. With one person and limited time, the effort would go into infrastructure, not into Java and Spring. |
| Monolith with global layers (`controller`, `service`, `repository`) | No boundary between functional areas: any class can use any other and the separation is lost within days. |
| Maven multi-module | The boundaries would be guaranteed by the compiler, but with more build ceremony. It remains a possible evolution if the architecture test were not enough. |

**Accepted drawbacks.** The boundaries are protected by a test and not by the compiler. The application is released and scaled as a whole.

**Verification.** A test run in CI analyses the dependencies between packages and fails if a module uses another's internals or if a cycle appears. Details in [ADR-0001](adr/0001-modular-monolith.md).

## 5. Modules and responsibilities

### 5.1 List of modules

Every module is a top-level package under `io.github.gurmilansdev.bankingsim` and owns a PostgreSQL schema with the same name.

| Module | Responsibility | Data owned |
|---|---|---|
| `shared` | Basic types without dependencies: `Money`, currency, spending category, identifiers. | None. |
| `platform` | Common technical capabilities: outbox, idempotency, error format, request identifier, current user, clock. | `outbox_event`, `outbox_delivery`, `idempotency_record`. |
| `identity` | Users, credentials, roles, issuing and renewing tokens. | `app_user`, `user_role`, `refresh_token`. |
| `ledger` | Accounts, transfers, ledger entries, reconciliation. It is the consistency boundary of money. | `account`, `transfer`, `ledger_entry`, `reconciliation_run`. |
| `analytics` | Projection of the movements for analysis, budgets, thresholds. | `movement`, `budget`, `budget_alert`. |
| `notifications` | In-app notifications. | `notification`. |
| `audit` | Append-only audit log. | `audit_event`. |
| `simulation` | Fictitious counterparties, demo data, history generator, volume loader. | None (uses the APIs of the other modules). |

There is no "ops" module. The operational functions are endpoints under `/api/v1/ops/` exposed by the module that owns the data: user search lives in `identity`, account blocking in `ledger`, the outbox monitor in `platform`. A single operations module would have to know the internals of all the others.

### 5.2 Allowed dependencies

```mermaid
flowchart TD
    simulation --> identity
    simulation --> ledger
    notifications --> identity
    notifications --> ledger
    notifications --> analytics
    analytics --> ledger
    identity --> audit
    ledger --> audit
    audit --> platform
    platform --> shared
```

Every module can use `platform` and `shared`; the diagram shows only the dependencies between domain modules. There are four rules:

1. **No cycles.** The arrows only point down.
2. **Only the public API.** A module exposes the types of its root package (interfaces, events, exchange records). Everything in the sub-packages is internal, except the sub-packages explicitly declared as Spring Modulith *named interfaces* (`@NamedInterface` in their `package-info.java`). This is the case for the sub-packages of `platform` used by the other modules: `platform.directory`, `platform.idempotency`, `platform.outbox`, `platform.web`, `platform.security`, `platform.time`. Each one is declared together with the first type it exposes: in M0 `web`, `security` and `time`, in M3 `idempotency`, in M5 `directory` (DI-33). Without this declaration the architecture test would consider them internal and forbid their use. The other modules declare the dependency as `platform :: *`: only the declared packages are allowed, while the root package of `platform`, which contains no API, and the undeclared sub-packages stay inaccessible. A new named interface widens the public surface of `platform` for every module, so it requires an architectural review.
3. **Reactions go through events.** When `ledger` posts a transfer it does not call `notifications` or `analytics`: it publishes `TransferPosted` to the outbox. It is the downstream modules that depend on the event.
4. **Synchronous writes between modules only towards `audit` and `platform`.** They are the only ones that must be in the same transaction as the business action.

`ledger` does not depend on `identity`: it knows the user only as an identifier, received from the security context through `platform`.

**Account holders' names (DI-33, revision approved in M5).** The ledger's responses show the account holder's name, which belongs to `identity`. The port `platform.directory.AccountHolders` makes this possible without a `ledger → identity` dependency: `platform` declares the interface, `identity` implements it, `ledger.web` uses it. It is deliberately narrow: from identifiers to display names, already masked for anyone who is not the caller, with a single query per response; no email, no search by name, no endpoint. The masking lives in `identity`, so another user's full name never leaves that module, and the `ledger` schema contains no personal data. The cost: the ledger's reads depend at runtime on the implementation in `identity`, and every response with customer parties makes one more read on `identity.app_user`.

### 5.3 Internal structure of a module

```
io.github.gurmilansdev.bankingsim.ledger                 public API: interfaces, events, exchange records
io.github.gurmilansdev.bankingsim.ledger.web             REST controllers and HTTP DTOs
io.github.gurmilansdev.bankingsim.ledger.application     use cases; the transactional boundaries live here
io.github.gurmilansdev.bankingsim.ledger.domain          entities, value objects, rules and invariants
io.github.gurmilansdev.bankingsim.ledger.persistence     repositories and queries
```

The internal dependencies go from `web` to `application`, from `application` to `domain` and `persistence`. The domain knows nothing about HTTP.

**Decision: the domain entities are JPA entities.** There is no domain model separate from the persistence model with mappers in between, as a full hexagonal architecture would want. That separation doubles the classes and protects against a change of persistence technology that is not planned here. The drawback is that the domain carries JPA annotations and is subject to some Hibernate rules (no-argument constructor, care with `equals`). The business rules still live in the entities and the domain services, not in the controllers.

**Rules on transactions:**

- `@Transactional` sits only on the services of the `application` package. Never on controllers or repositories.
- Reads use `readOnly` transactions.
- No slow operation that is not on the database happens inside a transaction: no password hashing, no network calls.
- `spring.jpa.open-in-view` is disabled: the database connection is not held while the response is serialised, and lazy loading outside a transaction fails at once instead of generating hidden queries.
- Idempotency is handled **in the application service**, inside the use case's transaction, with an explicit call ([ADR-0006](adr/0006-idempotenza.md)). An HTTP filter or interceptor cannot do it, because it runs outside that transaction.
- A use case that must commit changes even when the outcome for the client is negative (failed attempt counter, revocation of a session for reuse) **returns a result** instead of throwing an exception: a `sealed interface` with the possible variants. In Spring an unchecked exception that leaves a `@Transactional` method rolls back the transaction, and with it precisely the security change. The controller translates the result into `401` or `429`.

### 5.4 Repository structure

```
backend/     Maven project (wrapper included), code and tests
frontend/    React SPA
infra/       Docker Compose, nginx, Prometheus, Grafana, k6 scenarios
docs/        these documents and the ADRs
.github/     CI workflow
```

## 6. Technology stack

Versions checked on Spring Initializr in November 2026. The versions of the related libraries are those managed by the Spring Boot BOM; the compatibility of the libraries outside the BOM is to be confirmed in milestone M0.

| Area | Choice | Reason | Rejected alternative |
|---|---|---|---|
| Language | Java 21 LTS | Already installed; has records, pattern matching, sealed types and virtual threads. | Java 25 LTS: no feature needed today; a simple upgrade later. |
| Framework | Spring Boot 4.1.x (4.1.2 at the time) | Current stable line. 4.2 is a release candidate. | Spring Boot 3.5: no longer the current line. |
| Web | Spring MVC | Blocking model, consistent with JDBC and JPA. | WebFlux: see section 10. |
| Security | Spring Security (JWT resource server) | The ecosystem standard; an explicit filter chain. | Keycloak: see section 9. |
| Persistence | Spring Data JPA and Hibernate; native SQL for analytical queries | A skill expected in enterprise Java; explicit SQL where the ORM does not help. | jOOQ, plain JDBC: see section 8. |
| Migrations | Flyway with SQL scripts | The schema is hand-written and reviewable. | Liquibase; automatic schema generation (never). |
| Database | PostgreSQL | MVCC, `SKIP LOCKED`, partial indexes, `CHECK` constraints, `jsonb`. | SQL Server: see section 8. |
| Module boundaries | Spring Modulith (verification and module tests) | A test instead of hand-written rules. | ArchUnit directly: equivalent, more code. |
| Build | Maven with wrapper | Declarative model, no global installation. | Gradle: more flexible, more to learn, no advantage here. |
| API contract | OpenAPI generated by springdoc | The code is the source; the front end derives its types from it. | Contract-first with server generation: more rigid, more tools. |
| Front end | React, TypeScript, Vite | Existing skills. | Next.js: server-side rendering not needed. |
| Server state in the front end | TanStack Query | Caching, invalidation, retries and polling already solved. | Redux for remote data: more code for the same result. |
| UI | Tailwind CSS and shadcn/ui | Accessible, modifiable components. | A closed component library. |
| Forms | React Hook Form and Zod | Declarative client-side validation. | — |
| Charts | Recharts | Enough for pies and monthly series. | D3 directly: excessive. |
| Backend tests | JUnit 5, AssertJ, Testcontainers | Tests against real PostgreSQL. | In-memory H2: different locking semantics. |
| Front-end tests | Vitest, Testing Library; Playwright for an end-to-end path | The standard of the Vite ecosystem. | — |
| Load tests | k6 | Scenarios in JavaScript, Docker image. | Gatling: valid, one more DSL to learn. |
| Metrics | Micrometer, Prometheus, Grafana | Native integration with Actuator. | — |
| Containers | Docker and Docker Compose | Already in use; one command to start everything. | Kubernetes: see section 13. |
| CI | GitHub Actions | Assumption: repository on GitHub. | — |

## 7. Communication between front end and backend

**Style.** REST over HTTP with JSON. The full conventions are in the [API specification](API_SPECIFICATION.md).

**Same origin.** In development the Vite server forwards `/api` to the backend; in containerised execution nginx does it. The browser always sees a single origin, so **CORS stays disabled** and the refresh cookie works without exceptions. It is one less surface to configure and get wrong.

**Contract.** The backend generates the OpenAPI document; the client's TypeScript types are generated from it. The CI regenerates the types and fails if they differ from the versioned ones: front end and backend cannot diverge silently.

**Errors.** A single format, `application/problem+json` (RFC 9457), with a stable application code that the front end translates into messages.

**Notifications.** The front end periodically polls the unread count. Real-time updates (SSE or WebSocket) stay on the roadmap: they need persistent connections, authentication on the channel and a distribution mechanism between instances, for a benefit that here is a few seconds.

**Money in JSON.** Amounts travel as decimal strings accompanied by the currency, never as JSON numbers: a JavaScript `number` is an IEEE 754 double and cannot represent `0.1` exactly.

**Front-end structure.** Folders per feature (`auth`, `accounts`, `transfers`, `analytics`, `notifications`, `ops`) plus a shared part (API client, components, money utilities). The HTTP client adds the access token, handles renewal on `401` with only one refresh request at a time, and generates the idempotency key when the user confirms an operation.

**Operations with an uncertain outcome.** Before sending an operation with an idempotency key, the client saves in `localStorage` a minimal record (key, type of operation, instant), without financial data. If the response does not arrive or the page is reloaded, it shows the operation as "outcome to be checked" and asks the backend for the outcome through an authenticated endpoint. It never turns an uncertain outcome into a new operation. The protocol, with all the states and allowed actions, is specified in the [API specification](API_SPECIFICATION.md#8-idempotency-and-uncertain-outcomes).

## 8. Data persistence

### 8.1 PostgreSQL as the only store

**Problem.** ACID transactions, row locks, declarative constraints and a reliable queue for asynchronous processing are needed.

**Choice.** PostgreSQL covers every need with mature features: MVCC, `SELECT … FOR UPDATE [SKIP LOCKED]`, `CHECK` constraints, partial indexes, `jsonb`.

| Alternative | Why it was not chosen |
|---|---|
| SQL Server | Already familiar, so it teaches less; heavier image; the default concurrency model is different (read locks, unless snapshot isolation). It remains a technically valid choice. |
| MySQL | Valid, but support for `CHECK` constraints and partial indexes is more limited. |
| Separate databases per module | Would make the transfer transaction distributed. |
| Redis for queues, cache or idempotency | A second store, not transactional with the first. See the roadmap. |

**Accepted drawback.** A single database is a single point of contention and of failure. Details in [ADR-0002](adr/0002-postgresql-unico-data-store.md).

### 8.2 One schema per module

Every module owns a PostgreSQL schema. A module does not read or write another's tables: it goes through its API or its events. **No foreign key crosses schemas**: references to other modules' data, such as an account's holder, are identifiers without a constraint. This way every schema really belongs to a single module, the migration of one module does not touch another's tables and the schemas can be created in any order. The risk of orphan references is low, because users are never deleted. A test verifies that no foreign keys exist between schemas.

### 8.3 Data access

**Choice.** JPA with Hibernate for the transactional model; native SQL for aggregation queries and bulk loads.

| Alternative | Why it was not chosen |
|---|---|
| jOOQ | Excellent typed SQL, but JPA is the skill the project wants to build. |
| Plain JDBC (`JdbcClient`) | Maximum control, but gives up understanding the persistence context and dirty checking, which are precisely the mechanisms to learn. |
| JPA only, analytics included | Aggregations with window functions and grouping are clearer and easier to control in SQL. |

**Rules for using Hibernate:**

- Associations always `LAZY`; loading what is needed is explicit in the query.
- Reads for the API return projections (records), not entities.
- An entity to modify under a lock is loaded **with the query that acquires the lock**, never before. Loading it and then locking it leaves in memory the state read before the lock.
- The tests count the SQL queries emitted by the main use cases, to catch the N+1 problem.

For comparison with other platforms: Hibernate's persistence context corresponds to EF Core's `DbContext`, dirty checking to the change tracker, `flush` to `SaveChanges`. The main difference is that in Spring the persistence context is bound to the current transaction (and thread), not to an object passed around. Details in [ADR-0010](adr/0010-jpa-hibernate-e-flyway.md).

### 8.4 Migrations and privileges

The schema evolves only through versioned Flyway scripts. The application uses **two database users**:

| User | Use | Privileges |
|---|---|---|
| `bankingsim_owner` | Flyway, at startup. | Owner of the schemas. |
| `bankingsim_app` | The application at runtime. | `SELECT`, `INSERT`, `UPDATE`, `DELETE` only where needed. On `ledger_entry`, `transfer` and `audit_event` only `SELECT` and `INSERT`. On `account`, `UPDATE` limited to the balance, sequence number, status and closure columns. |

Privileges are set at three levels, each in a precise place:

| Level | Where | What |
|---|---|---|
| Roles and database | Initialisation script (`infra/postgres/init/`), run by the superuser only when the volume is empty. The same script initialises the test database. | The two users, without privileged attributes. The `bankingsim` database, owned by `bankingsim_owner`. `CONNECT` only to `bankingsim_app`; no privilege to `PUBLIC`, not even temporary tables. |
| Schemas | Migration `V1`. | One schema per module, owned by `bankingsim_owner`; `USAGE` to `bankingsim_app`, never `CREATE`. |
| Objects | The migration that creates the object. | Explicit `GRANT`s, only where needed, per column too. No `ALTER DEFAULT PRIVILEGES`: every privilege is visible in the migration that grants it. |

Flyway's migration history lives in a schema of its own, `flyway`, on which `bankingsim_app` has no privilege at all. During migrations Flyway puts that schema at the head of the `search_path`, so the scripts always qualify object names (`ledger.account`, not `account`).

The immutability of ledger entries, of the audit and of the identifying columns of accounts is therefore guaranteed by the database, not by the discipline of the code. Together with the composite foreign keys and the deferred double-entry trigger ([domain model](DOMAIN_MODEL.md#42-schema-ledger)), the database protects the accounting structure even from defects in the code. The [domain model](DOMAIN_MODEL.md#71-who-guarantees-what) lists what the database guarantees and what is left to the service and the reconciliation. Details in [ADR-0012](adr/0012-audit-sincrono-e-immutabilita.md).

## 9. Authentication and authorisation

### 9.1 Authentication

**Problem.** Authenticate an SPA so that the application instances stay stateless and the session is revocable.

**Choice.**

- **Access token**: a JWT signed with RS256, valid for 10 minutes, according to the profile in [ADR-0008](adr/0008-autenticazione-jwt-refresh-rotation.md): header `typ: at+jwt` and `kid`; claims `iss`, `aud`, `sub`, `iat`, `exp`, `jti`, `roles` and `av`, the user's security version. The SPA keeps it in memory and sends it in the `Authorization` header.
- **Refresh token**: an opaque random string of 256 bits, stored in the database only as a SHA-256 hash. It travels in an `HttpOnly`, `Secure`, `SameSite=Strict` cookie, limited to the path `/api/v1/auth`. It expires after 7 days of inactivity; a token family lives at most 30 days.
- **Rotation and revocation**: every renewal reads family and user with `FOR SHARE`, consumes the refresh token with a conditional `UPDATE` and issues a successor in the same family. Revoking means updating a single row: the family (sign-out, reuse) or the user's security version (password change, disabling, role change). An already consumed token that reappears within 10 seconds is a collision between tabs and receives `401 REFRESH_TOKEN_ROTATED`; beyond that, it indicates theft and revokes the family (from M5).
- **Passwords**: Argon2id hashes through `DelegatingPasswordEncoder`, which prefixes the hash with the algorithm's identifier and allows changing it in the future without invalidating existing passwords. Simultaneous hashes are limited by a semaphore: beyond the limit the sign-in answers `503` at once, so a peak of sign-ins does not exhaust CPU and memory. The password is verified outside a transaction; then, in the transaction that creates the session, the user is re-read with `FOR SHARE` to check that hash, version and status have not changed in the meantime.
- **Signing keys**: supplied from outside (file or environment variable), never generated at startup. With keys generated at startup every restart would invalidate the tokens and two instances would not recognise each other.

The application validates its own tokens with Spring Security's *resource server* support. The day tokens were issued by an external identity provider, the validation would stay the same: only the configuration of the public key would change.

| Alternative | Why it was not chosen |
|---|---|
| Keycloak (OIDC) | Closer to a real bank, but it costs about a day of configuration and hides the filter chain, which is what the project wants to understand. |
| Server-side session with a cookie | Simpler and with immediate revocation. It requires, however, a session store shared between instances and teaches less about the token model, the most common in service architectures. |
| Long-lived JWT without refresh | A stolen token would be valid for days and could not be revoked. |
| Token in `localStorage` | Readable by any script injected into the page. |

**Accepted drawbacks.** An access token already issued stays valid until it expires (10 minutes), even after sign-out, password change or revocation of roles. Blocking accounts does **not** cover this risk, because an operator can act on blocked accounts too: from M5 privileged operations and those that move money compare the token's security version with the current one ([DI-19](DESIGN_ISSUES.md#di-19--current-check-of-authorisations)). The flow has more moving parts than a session. Details in [ADR-0008](adr/0008-autenticazione-jwt-refresh-rotation.md).

**Brute-force protection.** After 5 consecutive failed attempts the user stays locked for 15 minutes; the counter is in the database, so it applies to every instance. nginx rate-limits the authentication endpoints per IP address. An in-memory limiter in the application would not work with several instances.

**CSRF.** Endpoints protected by the `Authorization` header are not exposed to CSRF: the browser does not attach the header by itself. The only cookie-authenticated endpoints are renewal and sign-out; they are protected by `SameSite=Strict` and by the check of the `Origin` header, which must be present and equal to the application's origin.

### 9.2 Authorisation

Authorisation has three levels, all necessary.

| Level | Where | What it guarantees |
|---|---|---|
| By path | `SecurityFilterChain` | Everything is denied except what is declared public. `/api/v1/ops/**` requires `OPERATOR` or `ADMIN`. |
| By function | `@PreAuthorize` on the use cases | Fine distinctions between roles (for example: only `ADMIN` can retry a delivery). |
| By ownership | Queries and services | A customer accesses only their own data. |
| By security version (from M5) | Filter on `/ops/**` and on the `POST`s that move money or open accounts | A token issued before a revocation does not authorise privileged operations. |

The ownership check is **in the query**: `findByIdAndOwnerUserId(accountId, currentUserId)`. If the account is not the user's, the query returns nothing and the API answers `404`, the same response as for a non-existent account. A check after loading would be easier to forget and would load someone else's data anyway.

In Spring Security the chain is this: a servlet filter (`DelegatingFilterProxy`) passes the request to `FilterChainProxy`, which chooses the right `SecurityFilterChain`; the bearer token filter validates the JWT and places an `Authentication` object in the `SecurityContextHolder`, from which `@PreAuthorize` and the application code read it. It is the equivalent of `UseAuthentication` and `UseAuthorization` in the ASP.NET Core pipeline, or of Fastify's `onRequest` and `preHandler` hooks.

## 10. Handling concurrent operations

### 10.1 Execution model

**Problem.** Serve many simultaneous requests with code that runs JDBC transactions, blocking by nature.

**Choice.** Spring MVC with virtual threads enabled. Every request has its own thread and the code is written sequentially; when a virtual thread blocks on I/O, the JVM releases the underlying platform thread.

| Alternative | Why it was not chosen |
|---|---|
| WebFlux with R2DBC | The reactive model makes transactions, debugging and stack traces harder, and is not compatible with JPA. The gain concerns loads with very many slow connections, not this one. |
| Spring MVC with platform threads | Works, but the number of simultaneous requests is limited by the size of the thread pool. |

Comparison with other platforms:

- **Node.js** has a single thread and asynchronous I/O: a function that blocks stops everything. In Spring MVC blocking is the normal way of working, because every request has its own thread.
- **ASP.NET Core** uses `async`/`await` on a thread pool: the compiler splits the method into continuations. With virtual threads the result is similar, but the JVM does it at runtime and the code stays synchronous.

**Consequences to know:**

- With virtual threads the limit on concurrency is no longer the number of threads but the **database connection pool** (HikariCP). Excess requests wait for a connection, up to a maximum time. Pool size and wait times are design parameters, to be tuned with measurements.
- On Java 21 a virtual thread that blocks inside a `synchronized` block holds the platform thread (*pinning*); the limit was removed in JDK 24. It must be kept in mind in the project's own code and watched for in the libraries.
- The security context, the current transaction and the logging context are bound to the thread (`ThreadLocal`). They correspond to `AsyncLocal<T>` in .NET and to `AsyncLocalStorage` in Node. Work handed to another thread does not inherit them automatically.

Details in [ADR-0009](adr/0009-spring-mvc-virtual-threads.md).

### 10.2 Concurrency on data

The full protocol, with the catalogue of race conditions, is in the [domain model](DOMAIN_MODEL.md). In summary:

| Situation | Mechanism |
|---|---|
| Moving money on accounts | Pessimistic row lock, acquired in identifier order, in `READ COMMITTED`. |
| Last line of defence on balances | `CHECK` constraint in the database. |
| Modifying low-contention entities (budgets) | Optimistic locking with a version column. |
| Counters (failed sign-in attempts) | Atomic `UPDATE` on the current value, never "read and rewrite". |
| Rules on sets of rows (at most 5 accounts per user) | Transactional advisory lock on the user's key. |
| Duplicate requests | Idempotency key with a uniqueness constraint. |
| Several workers on the same queue | `FOR UPDATE SKIP LOCKED`. |
| Scheduled jobs with several instances | Advisory lock: only one instance at a time runs the job. |

### 10.3 Timeouts

Every wait has a limit, so that a local problem does not become a general blockage. The limits come in two classes.

**Interactive requests.** The limits are ordered so that, when the client gives up, the outcome on the server is already decided: committed or rolled back.

| Wait | Initial limit | Outcome when exceeded |
|---|---|---|
| Connection from the pool | 2 s | `503 SERVICE_UNAVAILABLE` |
| Lock (row, advisory, idempotency key) | 3 s | Rollback; `503 ACCOUNT_BUSY` or `409 IDEMPOTENCY_IN_PROGRESS` |
| Single SQL statement | no longer than the transaction | Rollback, `503` |
| Transaction duration | 5 s, enforced by the database | Rollback, `503` |
| **Server-side maximum time** | about 7 s (pool wait plus transaction) | — |
| Proxy waiting for the backend | 8 s (nginx, from M5) | `504` to the client; the outcome on the server is already decided |
| Client-side request | 10 s | Retry with the same key, then "outcome to be checked" |

The relation to keep is **server-side maximum time < proxy timeout < client timeout**. Every change to one of these values must be checked against the other two and against the 60-second settling window used in the outcome check ([API specification](API_SPECIFICATION.md#8-idempotency-and-uncertain-outcomes)).

**Background jobs** (reconciliation, projection rebuild, seed, volume load): their own limits, of the order of minutes, configured per job. They never run on a request's thread.

The mechanism by which the database enforces the transaction duration is not assumed: it is chosen in M1 with a test, among `SET LOCAL` of `statement_timeout`, `lock_timeout` and `transaction_timeout` (PostgreSQL 17 and later) and the `@Transactional` timeout, which in Spring acts on individual JDBC statements and not on the total time. The values are initial and must be revised with the M10 measurements.

## 11. Asynchronous processing

**Problem.** After a transfer, the notifications must be created and the analytics projection updated. Doing it in the same transaction lengthens the time the accounts stay locked and ties the success of the transfer to secondary features. Doing it "after the commit" in memory means losing the work if the process stops at that instant.

**Choice.** A transactional outbox on PostgreSQL.

1. In the transfer's transaction, one row is inserted in `outbox_event` and one row in `outbox_delivery` for every consumer registered for that event type.
2. A worker inside the application processes the deliveries one at a time. Each delivery is **acquired** with `FOR UPDATE SKIP LOCKED`, **processed** by the consumer and **marked** as completed in the same transaction, so the lock stays valid for all the work. A "batch" of deliveries is a loop of these transactions, not a bulk fetch followed by separate processing: in that case the locks would be released at the commit of the fetch, before the work.
3. On error the transaction is rolled back and the delivery is rescheduled with an increasing wait, with a conditional update that cannot put back to waiting a delivery already completed by another worker. After 10 attempts the delivery moves to the `DEAD` state and stays visible in the operations section.
4. The full protocol is in [DI-21](DESIGN_ISSUES.md#di-21--outbox-worker-protocol) and is closed before M6.

**Guarantees.**

- An event exists if and only if the business transaction has been committed.
- Delivery is *at-least-once*. Because the consumers write to the same database and the marking happens in the same transaction, the effects are applied only once. The consumers are still idempotent (uniqueness constraints on the event identifier) as a second line of defence.
- **There is no ordering guarantee** between events. The consumers are designed not to depend on it: they insert independent rows or recompute a state from the current data.

| Alternative | Why it was not chosen |
|---|---|
| Kafka or RabbitMQ | One more component to manage. Above all, it does not eliminate the outbox: to publish reliably to a broker, the event must still be written in the business transaction. The broker is therefore a later addition, fed by the outbox. |
| In-memory events (`@Async`, `@TransactionalEventListener`) | Lost if the process stops between the commit and the execution. |
| Spring Modulith's event registry | Does something similar with less code, but hides the mechanism the project wants to make explicit and leaves redelivery with several instances to be handled. |
| PostgreSQL `LISTEN`/`NOTIFY` | Useful to reduce polling latency, not for reliability. A possible future optimisation. |

**Accepted drawbacks.** Latency equal to the polling interval (1 second initially); capacity limited by that of the database; tables to clean up periodically. Details in [ADR-0007](adr/0007-transactional-outbox.md).

**Scheduled jobs.** Nightly reconciliation, cleanup of completed deliveries (after 7 days), of expired idempotency keys and of expired refresh tokens. With several instances a PostgreSQL advisory lock ensures that only one instance runs each job.

**On-demand jobs** (reconciliation started by an operator, projection rebuild, seed through the API). They answer `202` and must have a durable status resource, which survives an application restart and does not duplicate effects. The mechanism, a small jobs table on PostgreSQL without a workflow framework, is closed before M7 in [DI-24](DESIGN_ISSUES.md#di-24--durable-background-jobs).

## 12. Logging, metrics and observability

### 12.1 Logs

- Structured JSON format (native Spring Boot support, Elastic Common Schema), one line per event. It is the default; the `local` and `test` profiles use text, with the request identifier in square brackets.
- One line per request, at the end: method, path without the query string, status and duration measured with a monotonic clock. In the JSON they are also separate fields (`httpMethod`, `path`, `status`, `durationMs`, `errorType`).
- Every line carries the request identifier (`X-Request-Id`, generated if absent) and, after authentication, the user identifier. The same identifier appears in the error responses and in the audit.
- Passwords, tokens, full idempotency keys and the bodies of authentication requests are never logged.
- The log serves technical diagnosis. The audit log is something else: it lives in the database, is structured by actor and resource, and is part of the product.

### 12.2 Metrics

Spring Boot Actuator exposes the metrics through Micrometer in Prometheus format. Besides the automatic ones (HTTP, JVM, HikariCP connection pool) the system defines its own. All implemented in M9 and verified by `MetricsIT`:

| Metric | Type | Labels | What it answers |
|---|---|---|---|
| `bankingsim.transfers.posted` | counter | `type`, `channel` | How many transfers are posted? Incremented **after the commit**, never for a rolled-back transaction. |
| `bankingsim.transfers.amount` | counter (cents) | `type`, `channel`, `currency` | How much simulated money moves? |
| `bankingsim.transfers.rejected` | counter | `reason` (error code) | Why are they refused? A seed step already applied does not count as a refusal. |
| `bankingsim.transfer.duration` | timer with histogram | `outcome` | How long does posting take, locks included? |
| `bankingsim.ledger.lock.wait` | timer with histogram | none | How long is the wait for the account locks? |
| `bankingsim.idempotency.replays` | counter | `operation` | How many requests are repetitions? |
| `bankingsim.outbox.pending` | gauge | `handler` | How many deliveries are waiting? |
| `bankingsim.outbox.oldest.pending.age` | gauge (seconds) | `handler` | How late is asynchronous processing? |
| `bankingsim.outbox.dead` | gauge | `handler` | Are there abandoned deliveries? |
| `bankingsim.outbox.deliveries` | counter | `handler`, `outcome` | Do deliveries succeed, get retried or get abandoned? |
| `bankingsim.outbox.lag` | timer with histogram | `handler` | How much time passes between the fact and its processing (NFR-P4)? |
| `bankingsim.reconciliation.mismatches` | gauge | none | Did the last reconciliation find discrepancies? |
| `bankingsim.reconciliation.last.run.age` | gauge (seconds) | none | How long since it last ran? |
| `bankingsim.reconciliation.runs` | counter | `status` | How many runs, with which outcome? |
| `bankingsim.auth.logins` | counter | `outcome` | Are there peaks of failed sign-ins or lockouts? |
| `bankingsim.auth.refreshes` | counter | `outcome` | Are there refresh token reuses (ADR-0008)? |

Rules, verified by the tests:

- **Never identifiers as labels.** Users, accounts, emails, idempotency keys and amounts would create one series per value and bring personal data into a system that is not made to hold it. The labels are closed sets defined in the code; the HTTP URI is the route template (`/api/v1/accounts/{accountId}`). This also applies to the automatic metrics: Spring Boot's disk gauges report the measured folder relative to the working directory (`.`), not the absolute path, which would contain the operating-system user and the machine's folders. `MetricsIT` reads the scrape and fails if it finds a UUID, an account number, an email or a label outside the allowed list.
- **The series exist from the start, at zero.** A counter created at the first event starts from 1, and Prometheus's `increase()` does not see that first increment. The label combinations, which are closed sets, are registered at startup.
- **States are read from the database, facts are counted in memory.** The outbox and reconciliation gauges query the tables (including what other instances have done), with a 5-second cache shared by all the gauges of the same query; if the database does not answer they report NaN, that is "no data", not a reassuring value. The counters are per instance and restart from zero on restart: the dashboards use `rate` and `increase`, which handle resets.

Prometheus and Grafana run in Docker Compose with the `observability` profile, bound to 127.0.0.1 (Prometheus 9090, Grafana 3300). The dashboards are versioned files in `infra/observability/grafana/dashboards`, loaded at startup and not editable from the interface: a technical dashboard (requests/s, p95 latency, HTTP errors, active and pending connections, posting duration, lock wait and contention, JVM) and an operations dashboard (simulated transfers and amounts, refusals, outbox state and event lag, reconciliation outcome, sign-ins). What has no source (notifications, rate limits, budgets) is listed in a panel with the missing dependency, not simulated.

### 12.3 Health

Two separate probes: *liveness* (the process is alive) and *readiness* (it can receive traffic, that is it reaches the database). The Actuator endpoints are on a separate management port (8091, `BANKINGSIM_MANAGEMENT_PORT`), bound to 127.0.0.1 (`BANKINGSIM_MANAGEMENT_ADDRESS`) and not published by the reverse proxy: on the application port `/actuator/**` does not exist. Only `health` (with `liveness` and `readiness`, without component details) and `prometheus` are exposed; the security chain also applies on the management port, so every other endpoint answers 401. The integration tests use a single server on a random port: the separate port is declared in an `application.yml` document active for every profile except `test`.

Shutdown is orderly (NFR-R3): on SIGTERM the server stops accepting requests and lets those in progress finish for at most 20 seconds per phase; the scheduler waits up to 10 seconds for an outbox delivery in progress to commit. An interrupted delivery is rolled back and picked up again on restart.

### 12.4 Distributed tracing

Not included in v1. In a monolith with a single database the request identifier in the logs covers almost all the usefulness of tracing. It becomes necessary when a request crosses several processes.

## 13. Deployment and scalability

### 13.1 Environments

| Environment | How it runs |
|---|---|
| Development | Backend and front end started from the IDE or the command line; PostgreSQL in Docker. |
| Core demo (M4) | Like development: PostgreSQL in Docker, backend started with the `demo` profile, front end with Vite's development proxy. |
| Full environment (from M5) | Everything in Docker Compose: database, application, nginx with the SPA; Prometheus and Grafana from M9. |
| Tests | PostgreSQL started by Testcontainers for every run. |

v1 does not include a cloud environment. For the same reason **TLS is not configured** in the local demo: in a real environment it would terminate on the reverse proxy.

### 13.2 Image and pipeline

- Backend image built in two stages (build with Maven, run on a JRE), with an unprivileged user.
- The CI runs: build and tests of the backend (including the Testcontainers tests and the architecture test), lint, type-check, tests and build of the front end; from M5 also the alignment check of the OpenAPI contract and the image builds.
- Configuration through environment variables and Spring profiles (`local`, `test`, `demo`, `prod`). No secrets in the repository.

### 13.3 Scalability: what the project claims

**It claims, and verifies:** the application instances are stateless and interchangeable. Running with two instances behind nginx (M11) demonstrates it: tokens are valid on both, the outbox does not process twice, scheduled jobs do not overlap.

**It does not claim:** how many requests per second the system sustains in general. The [M10 measurement report](PERFORMANCE_REPORT.md) gives a laptop's numbers, with their limits: for example 271 transfers per second with a p95 of 264 ms at 50 virtual users on independent accounts.

**Known limits of the project:**

- The database is the only stateful component: it scales vertically and is the final bottleneck.
- Movements on the same account are serialised by the row lock. A heavily used account (a counterparty receiving many payments) limits the capacity of that account, not of the system.
- Adding application instances does not help if the limit is the connection pool or the database.

The next levers (read replicas, ledger partitioning, caching) are in the [roadmap](PRODUCT_REQUIREMENTS.md#93-roadmap-beyond-v1) with the condition that justifies them. Kubernetes is not in v1: orchestrating one application and one database on a single machine would solve no existing problem.

## 14. Cross-cutting security

Main risks, with reference to the OWASP API Security Top 10 (2023), and the control adopted.

| Risk | Control |
|---|---|
| Access to other users' objects (API1) | Ownership checked in the query; indistinguishable `404`; cross-access tests on every endpoint; attempts traced in the audit (from M5). |
| Weak authentication (API2) | Argon2id, short tokens with a verified profile (algorithm, issuer, audience, claims), rotation with reuse detection, atomic revocation, temporary lockout, rate limiting. |
| Exposure or modification of unexpected fields (API3) | Explicit DTOs in input and output, never serialised entities; unknown JSON properties refused. |
| Unrestricted resource consumption (API4) | Limits on page and request size, timeouts, a limit on simultaneous hashes, rate limiting on nginx. |
| Access to restricted functions (API5) | Deny by default, roles by path and by function, test matrix. |
| Security misconfiguration (API8) | Actuator on a separate port, OpenAPI documentation disabled in production, security headers on every API response (for the web application they are planned on nginx, from M5), no stack traces in responses. |
| SQL injection | Parameterised queries only, native SQL included. |
| Tampering with accounting data | Database privileges: no `UPDATE` or `DELETE` on entries and audit. |

## 15. Test strategy

| Level | Tools | What it verifies |
|---|---|---|
| Unit | JUnit 5, AssertJ | Domain rules: `Money`, validations, computing the entries, account number. |
| Integration with the database | `@SpringBootTest` or module tests, Testcontainers | Transactional use cases, constraints, queries, migrations. |
| Database constraints | Deliberately wrong writes with the application user | Double-entry trigger, composite foreign keys, table and column privileges, absence of foreign keys between schemas. |
| Concurrency | Forced interleavings with locks held by the test's connection and the wait observed in `pg_stat_activity`; repeated parallel threads | Absence of double spending, deadlocks, duplicates; reconciliation at the end of the test. |
| Failures | A test filter that discards the response after the commit; real process stop (from M6) | Recovery of uncertain outcomes; outbox redelivery; interrupted jobs. |
| Browser through the proxy | Playwright with nginx (from M5) | Cookies, renewal across tabs, same origin. |
| API | MockMvc with the real filter chain | HTTP status codes, error format, validation, authorisation by role and by ownership. |
| Architecture | Spring Modulith | Boundaries and absence of cycles between modules. |
| Front end | Vitest, Testing Library | Component logic, handling of errors and loading states. |
| End to end | Playwright | One path: sign-in, transfer, check in the statement. |
| Load | k6 | Declared scenarios, results in the measurement report. |

The tests always use real PostgreSQL. An in-memory database such as H2 has different locking rules and SQL dialect: a concurrency test green on H2 would say nothing about the real behaviour.

## 16. Risks and deliberate debt

| Risk | Likelihood | Countermeasure |
|---|---|---|
| The scope exceeds the time. | High | Two levels of v1, a declared order of what to give up, a review of the scope after the demo. |
| Part of the accounting rules lives in PL/pgSQL (deferred trigger), less visible to someone who reads only Java. | Accepted | Documented in the domain model; dedicated tests that write wrong data on purpose. |
| Libraries outside the BOM not aligned with Spring Boot 4.1. | Verified | Verified in M0: Spring Modulith 2.1.2 and springdoc-openapi 3.2.0 are compiled against Spring Boot 4.1.2. No fallback ([ADR-0001](adr/0001-modular-monolith.md#implementation-notes), [ADR-0011](adr/0011-contratto-api.md#implementation-notes)). |
| Unexpected Hibernate behaviour (hidden queries, state not refreshed after a lock). | Medium | Rules of section 8.3; query counts in the tests; SQL log in development. |
| A heavily used account limits capacity under load. | Certain | Measured in M10: at 50 transfers per second to a hot account, requests on independent accounts reach a p95 of 1.6 s; in a burst they receive `503`. Mitigation to be decided in [DI-23](DESIGN_ISSUES.md#di-23--pool-contention-and-concurrency-limits). |
| The format of the outbox payloads changes over time. | Low in v1 | Every event carries a schema version. |
| Domain entities coupled to JPA. | Accepted | A deliberate choice (section 5.3). |
| Access control forgotten on a new endpoint. | Medium | Deny by default; the test matrix fails for unclassified endpoints. |

## 17. Map of concepts

| Spring | .NET | Node.js |
|---|---|---|
| `ApplicationContext`, bean | `IServiceProvider`, registered services | No standard container (NestJS has one) |
| Beans are *singletons* by default | Services often *scoped* per request | Modules as singletons |
| Auto-configuration and *starters* | `WebApplication.CreateBuilder`, `AddXxx` methods | — |
| `@ConfigurationProperties` | `IOptions<T>` | Environment variables validated with a schema |
| `SecurityFilterChain` | Middleware pipeline | Fastify hooks, Express middleware |
| `@PreAuthorize` | `[Authorize(Policy = …)]` | `preHandler` on the route |
| `@Transactional` (AOP proxy) | `TransactionScope`, `DbContext` transaction | `knex.transaction`, Prisma's `$transaction` |
| `EntityManager`, persistence context | `DbContext`, change tracker | TypeORM's `EntityManager` |
| Flyway | EF Migrations, DbUp | Knex or Prisma migrations |
| `@RestControllerAdvice`, `ProblemDetail` | Exception-handling middleware, `ProblemDetails` | `setErrorHandler` |
| Bean Validation | DataAnnotations, FluentValidation | Zod, JSON Schema |
| `@Scheduled` | `BackgroundService` | `node-cron` |
| Actuator, Micrometer | Health checks, OpenTelemetry metrics | `prom-client` |
| Virtual threads | `async`/`await` on the thread pool | Event loop |
| `ThreadLocal` (security, transaction, logging) | `AsyncLocal<T>` | `AsyncLocalStorage` |
| `sealed interface` and `switch` on types (use case results) | Closed hierarchies with pattern matching | Discriminated unions in TypeScript |
| Maven, `pom.xml` | MSBuild, `.csproj`, NuGet | npm, `package.json` |

The difference that most surprises someone coming from .NET: in Spring the services are singletons and per-request state (user, transaction) lives not in the objects but in the thread. This is why `@Transactional` works through a proxy that opens the transaction before calling the method, and why an internal call within the same class, which does not go through the proxy, opens no transaction at all.
