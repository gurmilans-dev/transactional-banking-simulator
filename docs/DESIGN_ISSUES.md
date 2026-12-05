# Transactional Banking Simulator — Design issues

> **Status:** 1.0
>
> **Related documents:** [Requirements](PRODUCT_REQUIREMENTS.md) · [Architecture](SOFTWARE_ARCHITECTURE.md) · [Domain model](DOMAIN_MODEL.md) · [API specification](API_SPECIFICATION.md) · [Implementation plan](IMPLEMENTATION_PLAN.md) · [ADRs](adr/README.md)

This register collects the issues raised by the review of Phase 0 and keeps them tied to the milestones in which they must be closed. It exists so that no postponed decision is lost, and no milestone starts with a known problem still open.

## How to use it

**Origin of the entries.** Phase 0 underwent an independent review. The observations of the report are labelled C1…C19; those added while checking the report N1…N8. The solution directions were approved before implementation.

**Statuses.**

| Status | Meaning |
|---|---|
| Resolved in the documents | Decision taken and written in the main documents. To be verified with the tests named in the gate milestone. |
| Open | Direction approved, but details and tests to complete before the gate milestone. |
| Closed | Implemented and verified by the tests. |
| Postponed | Moved beyond v1, with a written reason. |

**Rule.** An issue gated on a milestone must be at least "Resolved in the documents" before the milestone starts, and "Closed" or "Postponed" when the milestone ends. Closing an open issue means carrying the decision into the main documents and the ADRs, not leaving it only here.

## Index

| ID | Issue | Origin | Gate | Status |
|---|---|---|---|---|
| DI-01 | Double entry guaranteed by the database | C4, N | M1 | Closed |
| DI-02 | Immutable columns of the account | N1 | M1 | Closed |
| DI-03 | System accounts as payees | N2 | M1 | Closed |
| DI-04 | Scalar reads before the lock | Report | M1 | Closed |
| DI-05 | [Hierarchy of timeouts](#di-05--total-duration-of-the-transaction) | N5 | M1 | Open |
| DI-06 | No foreign keys between schemas | N7 | M0 | Closed |
| DI-07 | Spring Modulith named interfaces | N8 | M0 | Closed |
| DI-08 | Saved response and identical replay | C6 | M3 | Resolved in the documents |
| DI-09 | Idempotency in the application service | N3 | M3 | Closed |
| DI-10 | Retention window of the keys | N4 | M3 | Resolved in the documents |
| DI-11 | Checking and recovering uncertain outcomes | C7 | M3, M4 | Resolved in the documents |
| DI-12 | Access token profile | C12 | M2 | Closed |
| DI-13 | Security outcomes committed even with a negative response | C1 | M2, M5 | Closed |
| DI-14 | Session families and security version | C2 | M2 | Resolved in the documents |
| DI-15 | Limit on simultaneous hashes | C15 | M2 | Closed |
| DI-16 | Idempotent seed | C18 | M4 | Resolved in the documents |
| DI-17 | Levels and checkpoints | C19, N6 | Every milestone | Resolved in the documents |
| DI-18 | [Session renewal across several tabs](#di-18--session-renewal-across-several-tabs) | C9 | M5 | Open |
| DI-19 | [Current check of authorisations](#di-19--current-check-of-authorisations) | C3 | M5 | Open |
| DI-20 | [Audit of access masked as `404`](#di-20--audit-of-access-masked-as-404) | C14 | M5 | Closed |
| DI-21 | [Outbox worker protocol](#di-21--outbox-worker-protocol) | C5 | M6 | Open |
| DI-22 | [Contract of internal events](#di-22--contract-of-internal-events) | C13 | M6 | Closed |
| DI-23 | [Pool contention and concurrency limits](#di-23--pool-contention-and-concurrency-limits) | C15 | M6, M9, M10 | Open |
| DI-24 | [Durable background jobs](#di-24--durable-background-jobs) | C10 | M7 | Open |
| DI-25 | [Contracts of the operations section](#di-25--contracts-of-the-operations-section) | C13 | M7 | Open |
| DI-26 | [Missing budget alerts](#di-26--missing-budget-alerts) | C8 | M8 (level 2) | Open |
| DI-27 | [Rebuild and backfill of the projection](#di-27--rebuild-and-backfill-of-the-projection) | C11 | M8 | Open |
| DI-28 | [Reversals in the analytics](#di-28--reversals-in-the-analytics) | C17 | M8 | Open |
| DI-29 | [Idempotent history generator](#di-29--idempotent-history-generator) | C18 | M8 | Closed |
| DI-30 | [Performance of the filtered statement](#di-30--performance-of-the-filtered-statement) | C16 | M10 | Open |
| DI-31 | [Isolated bulk loading](#di-31--isolated-bulk-loading) | C18 | M10 | Closed |
| DI-32 | Strengthened test strategy | Report | From M0 | Resolved in the documents |
| DI-33 | [Account holder's name in the ledger responses](#di-33--account-holders-name-in-the-ledger-responses) | M3 | M5 | Closed |
| DI-34 | [Deliberate lockout and enumeration through the lockout](#di-34--deliberate-lockout-and-enumeration-through-the-lockout) | M5 | M5 | Open |

## Resolved in the Phase 0 documentation

Each row says where the decision lives and which verification closes it.

| ID | Decision | Where it is documented | Verification |
|---|---|---|---|
| DI-01 | Composite foreign keys `(account_id, currency)`; a deferred *constraint trigger* that at commit verifies one debit on the payer and one credit on the payee with the transfer's amount and currency; table of who guarantees each invariant; operational response to a failed reconciliation. | [Domain §4.2, §4.5, §7](DOMAIN_MODEL.md#7-domain-invariants); [ADR-0003](adr/0003-ledger-partita-doppia.md) | M1: deliberately wrong writes fail at commit; reconciliation with introduced discrepancies. **Closed** (M1): `LedgerConstraintsIT` (three wrong pairs: the `INSERT`s succeed, the `COMMIT` fails with `23514`); `ReconciliationIT` (balances altered by +x/−x: outcome `FAILED` with the two accounts). |
| DI-02 | Column `UPDATE` privileges on `account`; `updatable = false` on the immutable columns. | [Domain §4.2](DOMAIN_MODEL.md#42-schema-ledger); [Architecture §8.4](SOFTWARE_ARCHITECTURE.md#84-migrations-and-privileges); [ADR-0010](adr/0010-jpa-hibernate-e-flyway.md) | M1: `UPDATE` of the currency as the application user fails. **Closed** (M1): `LedgerConstraintsIT` refuses with `42501` the `UPDATE` of currency, holder, number, type, `accepts_customer_transfers` and minimum balance; the entities use `updatable = false`. |
| DI-03 | Immutable column `accepts_customer_transfers`; `WORLD` does not receive transfers from customers. | [Domain §4.2, §6.1](DOMAIN_MODEL.md#61-double-entry); [API §11.4–11.5](API_SPECIFICATION.md); requirements FR-TR-01, US-05 | M1 and M3: transfer to `WORLD` rejected with `422`. **Closed for M1**: `LedgerPostingIT` rejects the transfer to `WORLD` with `DESTINATION_ACCOUNT_UNAVAILABLE` without changes; still to verify in M3 through the API. |
| DI-04 | The reads before the lock use projections on immutable columns, never `Account` entities. | [Domain §6.3, §8.2, RC-03](DOMAIN_MODEL.md#63-posting-a-transfer); [ADR-0005](adr/0005-lock-pessimistico-ordinato.md) | M1: RC-03 extended. **Closed** (M1): the reads before the lock are projections (`AccountRef`); `LedgerConcurrencyIT` forces two payments queued on the same account and verifies that the second uses the balance left by the first. The assertion that the persistence context contains no `Account` before the lock is not automated. |
| DI-05 | Two classes of timeouts; server-side maximum time < proxy timeout < client timeout; mechanism chosen with a test. | [Architecture §10.3](SOFTWARE_ARCHITECTURE.md#103-timeouts); [ADR-0005](adr/0005-lock-pessimistico-ordinato.md), [ADR-0009](adr/0009-spring-mvc-virtual-threads.md) | M1: tests on the lock and transaction limits. **Open after M1:** `lock_timeout` of 3 s and `statement_timeout` of 5 s per transaction are verified (`LedgerConcurrencyIT`); the **total** duration of the transaction is not enforced by a single database setting (`transaction_timeout` terminates the session). See [ADR-0005](adr/0005-lock-pessimistico-ordinato.md#implementation-notes). To be decided by M10, with the measurements. |
| DI-06 | No foreign keys between schemas. | [Architecture §8.2](SOFTWARE_ARCHITECTURE.md#82-one-schema-per-module); [Domain §4](DOMAIN_MODEL.md#4-logical-database-schema); [ADR-0001](adr/0001-modular-monolith.md) | M0: test on `pg_constraint`. **Closed** (M0, increment 3): `SchemaBoundariesIT` is green and, with a probe rolled back at the end of the test, tells a foreign key within a module (allowed) from one between modules (reported). |
| DI-07 | `@NamedInterface` on the exposed sub-packages of `platform`. | [Architecture §5.2](SOFTWARE_ARCHITECTURE.md#52-allowed-dependencies); [ADR-0001](adr/0001-modular-monolith.md#implementation-notes) | M0: architecture test green; deliberate violation red. **Closed** (M0, increment 4). `platform.web`, `platform.security` and `platform.time` are declared; `idempotency` and `outbox` are added in M3 and M6. `ModularityTest` is green: it recognises the eight modules, the three named interfaces and the allowed dependencies. On the fixture it refuses the use of an internal of `platform`, an undeclared dependency and a cycle. A temporary forbidden dependency in the production code made `verify()` fail. |
| DI-08 | Response saved in the same transaction: status code, `Location`, exact body (`text`); the controller always sends the saved body. | [Domain §4.3, §10](DOMAIN_MODEL.md#10-duplicate-requests-retries-and-uncertain-outcomes); [API §8.2](API_SPECIFICATION.md#82-semantics); [ADR-0006](adr/0006-idempotenza.md) | M3: byte-for-byte replay after changes to balance and names. |
| DI-09 | Explicit call in the application service, inside the transaction, with an advisory lock on the key. | [Domain §10.2](DOMAIN_MODEL.md#102-mechanism); [Architecture §5.3](SOFTWARE_ARCHITECTURE.md#53-internal-structure-of-a-module); [ADR-0006](adr/0006-idempotenza.md) | M3: an exception after the start leaves neither key nor effect. **Closed** (M3): `BankingApiIT` — a rejected transfer (`INSUFFICIENT_FUNDS`) does not consume the key, which after a deposit executes the transfer; key, posting and saved response are in a single transaction (`IdempotencyService`). |
| DI-10 | Key honoured for at least 24 hours; while present it stays valid; after the cleanup a request is new. | [Domain §10.1](DOMAIN_MODEL.md#101-idempotency-semantics); [API §8.2](API_SPECIFICATION.md#82-semantics) | M3: clock +25 hours before and after the cleanup. |
| DI-11 | Minimal record in `localStorage`; `GET /idempotency-keys/{key}` with `COMPLETED`, `IN_PROGRESS`, `404`; settling window of 60 seconds; limit of 23 hours; no implicit execution. | [API §8.3–8.4](API_SPECIFICATION.md#84-client-obligations); [Domain §10.3](DOMAIN_MODEL.md#103-checking-an-uncertain-outcome); [Architecture §7](SOFTWARE_ARCHITECTURE.md#7-communication-between-front-end-and-backend); requirements FR-TR-10, US-06; [ADR-0006](adr/0006-idempotenza.md) | M3: RC-25, lost response. M4: the client's state machine. |
| DI-12 | Token profile: RS256 only, `typ: at+jwt`, `kid`; mandatory claims `iss`, `aud`, `sub`, `iat`, `exp`, `jti`, `roles`, `av`; tolerance of 30 seconds; `Origin` mandatory on renewal and sign-out; `Cache-Control: no-store`. | [ADR-0008](adr/0008-autenticazione-jwt-refresh-rotation.md); [Architecture §9.1](SOFTWARE_ARCHITECTURE.md#91-authentication); [API §2.1, §11.1](API_SPECIFICATION.md#21-authentication) | M2: profile test. **Closed** (M2): `AccessTokenProfileIT` accepts a token with the right profile and refuses an altered signature, HS256 and `none`, another key, wrong `typ`, `iss`, `aud`, missing claims (including `iat`, which Spring Security would otherwise reconstruct) and expiry beyond the tolerance. |
| DI-13 | The authentication use cases return a result (`sealed interface`) and commit counter, lockout, revocation and audit; the controller translates into `401` or `429`. | [Architecture §5.3](SOFTWARE_ARCHITECTURE.md#53-internal-structure-of-a-module); [ADR-0008](adr/0008-autenticazione-jwt-refresh-rotation.md), [ADR-0012](adr/0012-audit-sincrono-e-immutabilita.md) | M2: counter visible from a new connection. M5: lockout and revocation for reuse. **Verified in M5** for lockout and revocation: `LoginLockoutIT` and `RefreshReuseIT` read from a new connection `locked_until` and `revoked_reason = 'REUSE_DETECTED'`, committed despite the `429` and `401` responses. **Audit added in M5**: failed sign-ins, lockout and reuse write their own record in the same transaction as the change (`AuditIT`). |
| DI-14 | `refresh_token_family` with revocation on one row; `security_version` on the user; renewal with `FOR SHARE` on family and user; sign-in with a re-check of hash, version and status. | [Domain §4.1, §11, RC-23, RC-24](DOMAIN_MODEL.md#41-schema-identity); [Architecture §9.1](SOFTWARE_ARCHITECTURE.md#91-authentication); [ADR-0008](adr/0008-autenticazione-jwt-refresh-rotation.md) | M2: RC-23, RC-24. |
| DI-15 | Semaphore on simultaneous Argon2 hashes; beyond the limit, immediate `503`. | [Architecture §9.1](SOFTWARE_ARCHITECTURE.md#91-authentication); [API §11.1](API_SPECIFICATION.md#111-authentication) | M2: sign-ins beyond the limit. **Closed** (M2): `PasswordHashingTest` — with no free permits, hashing and verification answer "busy" at once, translated into `503` with `Retry-After`. |
| DI-16 | Seed with steps idempotent by natural key, protected by the domain locks; initial deposit with a precondition on the sequence number. | [Plan M4](IMPLEMENTATION_PLAN.md#m4--minimal-front-end-and-demo); [Domain RC-26](DOMAIN_MODEL.md#9-race-condition-catalogue) | M4: two simultaneous seeds, stops, expected totals. |
| DI-17 | Phase 1 and levels 1 and 2; checkpoints tied to the milestones; order of what to give up; criterion of the local demo. | [Plan §2, §6](IMPLEMENTATION_PLAN.md#2-overview); [Requirements §9](PRODUCT_REQUIREMENTS.md#9-scope-of-the-first-release-and-roadmap) | At every milestone: the plan's checkpoints (§2.2). |
| DI-32 | Forced interleavings with locks held by the test; a filter that discards the response after the commit; real process stops; Playwright through nginx. | [Architecture §15](SOFTWARE_ARCHITECTURE.md#15-test-strategy); [ADR-0013](adr/0013-test-con-postgresql-reale.md); [Domain §9](DOMAIN_MODEL.md#9-race-condition-catalogue) | From M0, in every milestone. M0: real PostgreSQL with the production users (ADR-0013) and tools for forced interleavings, `LockHolder` and `PgActivity`, verified by `InterleavingToolsIT`. Still to build in the milestones named: the lost-response filter (M3), the real stops (M6) and Playwright (M5). |

## Open

### DI-05 — Total duration of the transaction

- **Gate:** M1, reopened after M1; analysis updated later. It stays open: no solution is yet consistent **and** verified.
- **What is enforced today** (verified by `LedgerConcurrencyIT` and by the idempotency tests):
  - **wait for a connection from the pool:** 2 s (`spring.datasource.hikari.connection-timeout`), then `SQLTransientConnectionException`;
  - **wait for a lock:** `SET LOCAL lock_timeout = '3000ms'` (`TransactionLimits`, `IdempotencyService`), **for each single lock**: the account rows and the advisory lock of the idempotency key. Beyond the limit SQLState `55P03`, translated into `503 ACCOUNT_BUSY` or `409 IDEMPOTENCY_IN_PROGRESS`;
  - **duration of a single statement:** `SET LOCAL statement_timeout = '5000ms'` in the ledger transactions. Beyond the limit SQLState `57014`, translated into `503 SERVICE_UNAVAILABLE`.
  - Both roll back the whole transaction: no partial effect.
- **What is missing.** No absolute limit on the overall duration of the transaction. The limits add up: a transfer waits at most 3 s for the key's lock, 3 s for the first account and 3 s for the second, and every statement can last up to 5 s. Two lock waits close to the limit (2.9 s + 2.9 s) already exceed the 5 s target of [architecture §10.3](SOFTWARE_ARCHITECTURE.md#103-timeouts), and with the pool wait the server-side time can approach the 8 s of the proxy planned in M5.
- **`transaction_timeout` (PostgreSQL 17+), verified on 18.7.** When the limit is exceeded, the server **terminates the connection** (`FATAL: terminating connection due to transaction timeout`), both with the session setting and with `SET LOCAL` inside the transaction: the transaction is rolled back, but the pool connection is lost and the statement in progress fails with a connection error. HikariCP discards broken connections, but the behaviour with the pool is not yet proved by a test.
- **Possible mitigations.**
  1. **A single application deadline:** set a deadline at the start of the transaction (monotonic clock) and, before every lock, set `lock_timeout` to the time left, instead of a fixed 3 s. It bounds the sum of the lock waits; it does not interrupt a statement already running.
  2. **A lower `statement_timeout`** in transactions with a known number of short statements, so that several statement waits stay under the target.
  3. **`transaction_timeout` as a safety net**, slightly above the target, which in normal conditions never fires: an absolute limit at the price of a connection when it fires.
  4. Already in force: no network I/O or password hashing inside transactions (architecture §5.3).
- **Residual limits even with 1 and 2.** The time spent in Java between one statement and the next is not bounded by the database; an absolute limit still requires 3.
- **Acceptance test.** Two locks held by the test, each for 2.9 s: the request fails within the target. With `transaction_timeout`: the terminated connection is discarded by the pool, the request receives `503` and the next one gets a healthy connection.
- **Documents to update.** [ADR-0005](adr/0005-lock-pessimistico-ordinato.md#implementation-notes), architecture §10.3.

### DI-33 — Account holder's name in the ledger responses

- **Gate:** M5. Raised in M3. **Closed** with option A, approved (details at the end of the section).
- **Problem.** `PayeeResponse.holderName` and `PartyRef.displayName` (API §10.2, §11.4) must show the account holder's name, masked if it is not the caller. The name lives in `identity`, but `ledger` cannot depend on `identity` ([architecture §5.2](SOFTWARE_ARCHITECTURE.md#52-allowed-dependencies)) and no allowed module combines the two pieces of data.
- **State before closing.** The responses showed the account's name (`account.display_name`), which is not personal data: the payee check was therefore less useful than planned.
- **Possible directions.** An immutable copy of the holder's masked name on `ledger.account`, written by the caller at opening; or an `identity` event consumed by `ledger` (M6). The first requires a change to the schema and to the account-opening contract, the second the outbox.
- **Note.** The copy written at opening is not enough: `POST /api/v1/accounts` lives in `ledger` and knows only the user's identifier, not the name. Two options remain, **awaiting approval**; neither is implemented.
  - **A — A port in `platform`, implemented by `identity`, read on demand.** An interface in a new named interface `platform.directory` (`AccountHolders`: names for a set of identifiers, the full name for the caller and "Name I." for the others), implemented in `identity`, which owns the personal data and the masking. `ledger.web` uses it with a single query per response. No `ledger → identity` dependency, no new schema, contract respected without changes. Costs: runtime coupling, one more read per response, a wider public surface of `platform` (revision of §5.2).
  - **B — A `ledger` projection fed by `identity` events.** A `ledger.account_holder` table with only the masked name (migration V5), updated by an event whose contract must live in a neutral module (DI-22) and delivered reliably only with the outbox (DI-21, M6). `ledger` reads only its own schema. Costs: depends on M6, eventual consistency, a copy of (masked) personal data in the banking schema, and for the caller's accounts a change of contract (masked name instead of full name) or a copy of the full name.
- **Decision: option A, implemented.**
  - `platform.directory.AccountHolders` (new named interface, revision of §5.2 approved): `displayNames(holderIds, callerId)`, nothing else.
  - `identity.application.AccountHoldersService` implements it with a single query (`UserStore.fullNamesOf`, `WHERE id IN (…)`) and applies `HolderNameMasking`: full name only for `callerId`, masked for the others. Another user's full name never leaves `identity`.
  - `ledger.web.PartyNames` resolves all the parties of a response with **one** call (a page of 100 movements: one query, not 100). System accounts show their own name; an unknown holder shows `***`, never the account's name.
  - The caller is always the token's user (`CurrentUser`); no parameter, header or body field changes the result.
  - No new table, no personal data in the `ledger` schema, no `ledger → identity` dependency.
  - Masking rule and edge cases: [API §10.2](API_SPECIFICATION.md#102-partyref). `full_name` is a single field: the rule is a convention and does not tell first name and surname apart with certainty; structured fields in `identity` are an evolution to evaluate.
- **Verification.**
  - `HolderNameMaskingTest` (30 cases): approved examples, spaces, null and empty, a single word, Unicode (NFC, combining accent, surrogate pairs, Greek, CJK, non-breaking space), format characters and bidirectional overrides.
  - `PartyNamesTest`: 51 parties → a single call to the directory.
  - `HolderNamesIT` (7 tests): each party sees its own full name and the other masked; statement with masked counterparties and `World`; payee check; parameters, headers and body fields unmask nothing (the extra field is refused with `400`, no movement); the list of API endpoints is exactly the known one, with no personal-data lookups; the logs do not contain the surnames; **replay after the name change** identical to the original (status, body byte for byte, `Location`, `Content-Type`), while a later `GET` shows the new names.
  - Mutation: with a directory that always returns the full name, 5 of the 7 tests in `HolderNamesIT` fail.
  - `ModularityTest`: interfaces of `platform` = `directory`, `idempotency`, `security`, `time`, `web`; `verify()` green.
  - Playwright: in the demo the confirmation shows "Bob B." and the statement "A Bob B."; Bob's full name does not appear.
- **Residual risks.** Until rate limiting on nginx exists, trying valid account numbers returns the masked names of the holders. The ledger reads depend at runtime on `identity` (same process). No validation of the characters of `full_name` at sign-up: invisible characters are stripped only from masked names.
- **Documents to update.** [Domain §4.2](DOMAIN_MODEL.md#42-schema-ledger), API §10.2 and §11.4, ADR-0001 if the graph changes.

### DI-34 — Deliberate lockout and enumeration through the lockout

- **Gate:** M5 (rate limits on nginx). Opened with the implementation of FR-ID-06.
- **Implemented** (`AuthenticationService.login`, `UserStore.recordFailedLogin`):
  - a single atomic `UPDATE` counts the failure; at the 5th consecutive one it sets `locked_until = now + 15 min` and resets the counter;
  - a failure during the lockout changes nothing, so it does not extend it;
  - with the lockout active the password is not verified, not even the right one: response `429 LOGIN_TEMPORARILY_LOCKED` with `Retry-After`, without a hash and without CPU cost;
  - the transaction that creates the session re-reads the user `FOR SHARE` and refuses if a lockout was committed while the hash was being computed;
  - the lockout stops new password sign-ins, **not** existing sessions: renewal and access tokens keep working.
- **Residual risks.**
  1. **Deliberate lockout:** whoever knows a customer's email can lock their sign-in with 5 requests every 15 minutes. Sessions already open are not dropped, but a new sign-in stays impossible as long as the attack continues.
  2. **Enumeration:** an unknown email always answers `401`; a registered email, after 5 attempts, answers `429`. The lockout therefore reveals the existence of the account to whoever is willing to lock it.
  3. **False positives:** the counter has no time window, so 5 consecutive errors spread over days still lock. It is the literal reading of FR-ID-06 ("consecutive").
- **Possible mitigations.** Per-IP rate limits on nginx (already planned in M5, not implemented); lockout per account and device pair (*device cookie*, an OWASP recommendation) instead of per account; a progressive delay instead of a hard lockout; for enumeration, no simple mitigation without also tracking unknown emails.
- **Tests** (`LoginLockoutIT`): lockout at the 5th failure even with the right password; end of the lockout after 15 minutes with a test clock; reset after a successful sign-in; failures during the lockout that do not extend it; existing sessions that stay valid; 10 parallel failures → exactly 4 `401` and 6 `429` responses; right password in forced order behind the failure that locks → `429` (proved with a mutation that removes the re-check).
- **Documents to update.** [ADR-0008](adr/0008-autenticazione-jwt-refresh-rotation.md), architecture §9.1.

### DI-18 — Session renewal across several tabs

- **Gate:** M5. In M4 the client handles one renewal at a time in the same tab.
- **Problem.** Two tabs renew the same session at the same moment. The losing request received `401` and the client sent the user to the sign-in page; moreover the winning response can be lost, leaving an already consumed token in the browser.
- **Risk.** Spurious sign-outs; false security alarms.
- **Approved direction.**
  1. The client uses the Web Locks API (`navigator.locks`) to make only one renewal at a time across the tabs of the same origin.
  2. The server tolerates a just-consumed token for 10 seconds: it answers `401 REFRESH_TOKEN_ROTATED`, without revocation and without `Set-Cookie`.
  3. On `REFRESH_TOKEN_ROTATED` the client waits about 500 ms and retries once.
  4. If the winning response is lost entirely, the browser keeps the consumed token; beyond the tolerance its use is a reuse: family revoked, sign-out, security notification. It is a rare false positive, accepted and documented.
- **Rejected alternatives.** Returning the same successor within the tolerance: it would require keeping the successor in clear. No tolerance: frequent sign-outs.
- **To decide by the gate.** Tolerance and wait values after tests in the browser; behaviour with a browser without Web Locks.
- **Documents to update.** ADR-0008 (implementation notes); [Domain RC-11](DOMAIN_MODEL.md#9-race-condition-catalogue) and [API §2.1](API_SPECIFICATION.md#21-authentication) are already aligned.
- **Acceptance test.** Playwright with two tabs through nginx: simultaneous renewal without sign-out; responses in reverse order; winning response delayed beyond the tolerance; winning response lost → sign-out, notification and `REUSE_DETECTED` audit record.
- **Status (M5, points 1–4 implemented).**
  - Values: tolerance 10 s (`bankingsim.identity.refresh-reuse-tolerance`), client wait 500 ms, a single retry.
  - Server (`AuthenticationService.refresh`): token consumed within the tolerance, or a conditional `UPDATE` that no longer finds the token free → `401 REFRESH_TOKEN_ROTATED` without `Set-Cookie`. Beyond the tolerance → revocation of the family with `REUSE_DETECTED`, committed, and `401 REFRESH_TOKEN_INVALID`. The revocation is a conditional `UPDATE` **without** a preceding `FOR SHARE`: two simultaneous reuses with `FOR SHARE` and then `UPDATE` deadlock (proved with a mutation: `parallelReusesRevokeTheSessionWithoutDeadlocking` fails).
  - Client (`ApiClient`): renewal inside `navigator.locks.request('bankingsim-session-renewal')`; without Web Locks it renews directly. On `REFRESH_TOKEN_ROTATED` it waits and retries once; a second `ROTATED` ends the session, without loops.
  - Verified: `RefreshReuseIT` (tolerance at 9 s, reuse at 11 s, RC-11 with six parallel renewals, order forced with the row lock, parallel reuses); Vitest; Playwright in Chromium, **without nginx**: two tabs with Web Locks (renewals in sequence, proved with a mutation that removes the lock) and two tabs without Web Locks (one `ROTATED` response, a retry, both stay signed in).
  - **Missing:** nginx; responses in reverse order and winning response delayed or lost in Playwright; security notification and audit record (`audit` and `notifications` are not implemented). This is why the issue stays open.

### DI-19 — Current check of authorisations

- **Gate:** M5. The `av` claim has been issued since M2.
- **Problem.** An issued access token stays valid for up to 10 minutes. Blocking accounts does not cover an operator who lost the role or was disabled, because the operator can also act on `FROZEN` accounts; and disabling a customer does not block their accounts.
- **Risk.** Deposits, withdrawals, reversals or role changes performed by someone who no longer has the right.
- **Approved direction.** A filter on `/ops/**` and on the `POST`s that move money or open accounts compares the `av` claim with the user's current `security_version` (one read by primary key) and answers `401` if the token is outdated. For reads of one's own data the 10-minute window remains, documented together with its effects on the back office.
- **Rejected alternatives.** A check on every request: a cost on every read without a proportionate benefit. Window accepted everywhere: risk on privileged operations.
- **To decide by the gate.** Which module the filter lives in (in `identity`, registered in the security chain, so that `ledger` stays independent of `identity`). The residual risk, that is a revocation committed between the check and the commit of the operation, a window of milliseconds, must be declared.
- **Documents to update.** ADR-0008; API §7 (error code); [Architecture §9.2](SOFTWARE_ARCHITECTURE.md#92-authorisation) and requirement NFR-S8 are already aligned.
- **Acceptance test.** An operator's JWT is kept; after revocation of the role, disabling or password change, deposit, withdrawal, reversal and role management answer `401`.
- **Current status: implemented for the existing endpoints; it stays open for the operations section, which does not exist yet.**
  - **Where it lives.** `platform.security` declares the port `SecurityVersions` and the annotation `@RequiresCurrentAuthorization`; `identity` implements the port (`CurrentSecurityVersions`: one read by primary key; the user must exist, be `ACTIVE` and have the same version as the token). The check is a `HandlerInterceptor` of `platform` (`CurrentAuthorizationInterceptor`), run after authentication and before the controller method. `ledger` stays independent of `identity`: it is the same inversion scheme as DI-33.
  - **What it covers.** The annotated methods (`POST /transfers`, `POST /accounts`, `PATCH /me`, `POST /me/password`) and everything under `/api/v1/ops/`, annotated or not. Reads of one's own data are not checked: the 10-minute window remains.
  - **Error code.** `401 ACCESS_TOKEN_OUTDATED`. The client tries the renewal, which fails because the family has the old version, and goes back to the sign-in page.
  - **Rule verified by a test.** `EndpointMatrixIT`: every endpoint that is not a `GET`, outside `/auth`, must have the annotation; a new unclassified endpoint makes the test fail.
  - **Tests.** `BankingApiIT.anOutdatedAccessTokenReadsButNoLongerMovesMoney` (version raised, then user disabled: transfer and account opening refused, balance unchanged, reading still possible); `ProfileIT` (token older than the password change); `CurrentAuthorizationInterceptorTest` (including `/ops/**`). Mutation: with the annotation removed from `POST /transfers`, `EndpointMatrixIT` and `BankingApiIT` fail.
  - **Declared residual risk.** The check is a read before the operation, not a lock held until the commit: a revocation committed in the milliseconds between the check and the commit of the operation is not seen.
  - **Missing.** The acceptance test with an operator's token (deposit, withdrawal, reversal, role management): those endpoints arrive in M7.

### DI-20 — Audit of access masked as `404`

- **Gate:** M5.
- **Problem.** [ADR-0012](adr/0012-audit-sincrono-e-immutabilita.md) excluded `404`s from the audit, but access to someone else's resources becomes precisely `404`: a contradiction with US-14.
- **Risk.** Repeated cross-access attempts without any trail.
- **Approved direction.** On reads of accounts and transfers by identifier, every `404` produces a `RESOURCE_NOT_FOUND_OR_DENIED` record with actor, requested type and identifier and request id, without data about the holder. The work is identical in both cases (same existence check, same write), so the response time does not tell a non-existent resource from someone else's. The record is written in a transaction of its own, because the read is read-only.
- **Rejected alternatives.** Audit only when the resource exists: more precise, but it creates a timing oracle. Aggregation of the attempts: more complex; evaluated only if the volume turns out to be a problem.
- **To decide by the gate.** Whether to record the existence of the resource in the internal detail of the record, visible only to operators.
- **Documents to update.** ADR-0012 (already revised); [API §2.2](API_SPECIFICATION.md#22-authorisation) and US-14 are already aligned.
- **Acceptance test.** Someone else's account and a non-existent account produce the same response and the same record; the record contains no data about the holder.
- **Closed.** `AccountsController.owned` and `TransfersController.get` do the same work in both cases (one read, one `RESOURCE_NOT_FOUND_OR_DENIED` record in a transaction of its own) and answer with the same `404`. The record contains actor, type, requested identifier and request identifier; the detail is empty. **Decision on the open point:** the existence of the resource is **not** recorded, not even in the internal detail: this way the two records are identical by construction and no data about the holder enters the audit. Verified by `AuditIT.someoneElsesAccountAndAMissingOneGetTheSameAnswerAndTheSameTrace` (account, statement and transfer). The response time is equal by construction, not measured.

### DI-21 — Outbox worker protocol

- **Gate:** M6.
- **Problem.** A batch fetch in one transaction, followed by processing in separate transactions, releases the locks before the work (RC-15). A failure recorded after another worker has completed the delivery can bring it back from `DONE` to `PENDING` (RC-27).
- **Risk.** Deliveries processed twice; inconsistent delivery state.
- **Approved direction.**
  - One transaction per delivery: `SELECT … WHERE status = 'PENDING' AND next_attempt_at <= now() ORDER BY next_attempt_at LIMIT 1 FOR UPDATE SKIP LOCKED`, then the consumer, then `UPDATE … SET status = 'DONE'`, then commit.
  - On error: rollback; then, in a new transaction, `UPDATE … SET attempts = attempts + 1, next_attempt_at = …, last_error = … WHERE id = ? AND status = 'PENDING' AND attempts = :seen`. Zero rows updated means that another worker has already handled it.
  - A "batch" is a loop of these transactions. The worker uses at most 2 connections.
- **Rejected alternatives.** Savepoint: Hibernate's persistence context does not go back to the savepoint's state, and a JPA consumer would leave already persisted entities in memory. Bulk fetch with a *lease* (`locked_until`): valid, but with more states to manage.
- **To decide by the gate.** Loop size, polling interval, maximum time per delivery.
- **Documents to update.** ADR-0007; [Domain §4.3](DOMAIN_MODEL.md#43-schema-platform); [Architecture §11](SOFTWARE_ARCHITECTURE.md#11-asynchronous-processing) is already aligned.
- **Acceptance test.** RC-15 with two workers; RC-16 with a real process stop; RC-27 with worker A stopped on a latch after the rollback, B completing and A resuming without changing the `DONE` state; NFR-R2.
- **Current status: protocol implemented, it stays open for RC-16.** Parameters decided: polling 1 s; at most 500 deliveries attempted per run; `lock_timeout` 5 s and `statement_timeout` 30 s in every worker transaction; wait 2, 4, 8… s up to 5 minutes; `DEAD` at the 10th failure. Verified by `OutboxIT`: RC-15 (two workers on 40 events, and a row lock held by the test), RC-27 (recording the failure after someone else's completion: no row updated), NFR-R2. **Not verified:** RC-16, the real stop of the process halfway through a delivery. Details and mutation tests in [ADR-0007](adr/0007-transactional-outbox.md#implementation-notes).

### DI-22 — Contract of internal events

- **Gate:** M6.
- **Problem.** The payload and the evolution of the events are not defined: consumers would depend on an unwritten shape.
- **Risk.** A change in the ledger silently breaks notifications and analytics.
- **Approved direction.** An "Events" section in the domain model, with the v1 payload of `TransferPosted`: identifier and type of the transfer; payer and payee accounts with their holders (null for system accounts); amount in minor units and currency; category and description; `reversesTransferId`; `postedAt`; channel and user who ordered it; for every entry its identifier, account, direction and sequence number. Evolution rules: within a version only compatible additions; an incompatible change publishes a new version in parallel; consumers ignore unknown fields.
- **To decide by the gate.** Exact names and format of the fields; where the event class lives (public API of the ledger).
- **Documents to update.** Domain model (new section); ADR-0007.
- **Acceptance test.** Contract test of the v1 serialisation; a consumer receives an event with an unknown field and processes it.
- **Closed.** [Events](DOMAIN_MODEL.md#15-events) section in the domain model, with the v1 payload and the evolution rules. The event class is `io.github.gurmilansdev.bankingsim.ledger.TransferPosted`, public API of the ledger. Verified by `LedgerEventsIT` (exact JSON of version 1, system account without a holder, no event after a rollback or a refusal) and by `OutboxIT.aConsumerIgnoresPayloadFieldsItDoesNotKnow`.

### DI-23 — Pool contention and concurrency limits

- **Gate:** M6 (worker connections), M9 (metrics), M10 (measurement).
- **Problem.** The connection pool is shared. Requests waiting on a hot account occupy connections and make requests on free accounts fail; worker and background jobs compete with interactive requests. The part about Argon2 hashes is closed by DI-15.
- **Risk.** A local problem (a heavily used account) becomes a general problem.
- **Approved direction.** A concurrency limit for write commands lower than the pool size (a semaphore), so that reads keep capacity; a worker with at most 2 connections; background jobs with their own connections and timeouts; metrics of the pool and of the limits; a saturation scenario in M10.
- **To decide by the gate.** The values, after the measurements; whether a second pool is needed for background jobs.
- **Documents to update.** ADR-0009; Architecture §10.
- **Acceptance test.** A k6 scenario with hot account, sign-ins and worker saturated together: latency and error rate of requests on independent accounts; recovery after saturation.
- **Current status (M9).** The pool metrics are exposed and in the technical dashboard: active, idle and pending connections, maximum wait for a connection and timeouts; together with them `bankingsim.ledger.lock.wait` and the `ACCOUNT_BUSY` refusals show the contention on a hot account. The write-command semaphore does not exist yet, so neither does its metric. It stays open.
- **Measured in M10 ([report §5.4–5.5](PERFORMANCE_REPORT.md#54-scenario-c--contention)).** The risk is real.
  - k6 scenario C, pool 10: at 50 transfers per second to a hot account, requests on independent accounts have a p95 of 1.6 s, because every transaction queued on the row lock holds a connection.
  - In a burst at 200 per second the pool runs out: 169 of the 266 bystander transfers (64%) and 32 of the 266 bystander reads (12%) receive `503`.
  - No `ACCOUNT_BUSY`: the pool timeout (2 s) fires before the lock timeout (3 s).
  - With the pool at 20 everything is worse: bystanders p95 3.6 s, lock wait p95 1.06 s instead of 0.37. The pool stays at 10.
  - The outbox worker also waits for the pool: with a saturated pool the projection accumulates 39 s of lag.
  - Recovery after the burst is complete: 5,110 deliveries drained in 44 s.
  - To decide now, with the numbers: the write semaphore protects reads but not the bystanders' transfers, so it must be evaluated together with a per-account wait limit (immediate `ACCOUNT_BUSY` refusal beyond N requests queued on the same account) and with dedicated connections for the worker. It stays open.

### DI-24 — Durable background jobs

- **Gate:** M7.
- **Problem.** The endpoints that answer `202` have no durable state. If the process ends after the `202`, the work is lost or stays `RUNNING` forever; rebuild and seed do not even have a status resource.
- **Risk.** Ghost jobs; unrecoverable results; double executions after a restart.
- **Approved direction.**
  - A `platform.background_job` table (type, parameters, status `QUEUED`, `RUNNING`, `SUCCEEDED` or `FAILED`, attempts, `heartbeat_at`, outcome, error, author, instants), inserted in the transaction that answers `202`.
  - An executor that acquires jobs with `SKIP LOCKED` and updates the heartbeat.
  - At startup and periodically, a `RUNNING` job with an expired heartbeat goes back to `QUEUED` if its type can be re-run (reconciliation, rebuild and seed are designed to be), otherwise it becomes `FAILED`.
  - `GET /ops/jobs/{jobId}`; the `Location` of the `202`s points there.
  - No workflow framework.
- **Rejected alternatives.** Reusing the outbox: long jobs and the reconciliation's `REPEATABLE READ` transaction do not fit inside a delivery's transaction. Spring Batch, Quartz or JobRunr: more infrastructure than needed.
- **To decide by the gate.** Exact schema of the resource; duration of the heartbeat; time limits per job type.
- **Documents to update.** API §11.9; Architecture §11; a new ADR if the solution departs from this direction.
- **Acceptance test.** Stop of the process right after the `202` and during the job: on restart the job resumes or fails explicitly, without duplicate effects; two executors do not run the same job.

### DI-25 — Contracts of the operations section

- **Gate:** M7.
- **Problem.** The schemas of the operational responses are missing (user and account detail for operators, outbox deliveries, reconciliation runs, jobs). The operational detail of transfers was missing: it has been added (`GET /ops/transfers/{id}`), together with the rule on `Location`s.
- **Risk.** Front end and backend diverge precisely on privileged operations; a generated OpenAPI document aligns the types but does not prove that the requirement is met.
- **Approved direction.** Complete in the API specification the endpoint × role × request × response × errors matrix for the operations section.
- **Documents to update.** [API §11.9 and §12](API_SPECIFICATION.md#119-operations-section).
- **Acceptance test.** For every `201` and `202`, the `Location` answers `200` to the actor that created the resource; contract tests for the privileged operations; complete role matrix.

### DI-26 — Missing budget alerts

- **Gate:** M8, level 2.
- **Problem.** With spending at 70, a threshold of 80 and two concurrent movements of 6, each transaction sees 76 and neither creates the alert; in the end the spending is 82. The primary key of `budget_alert` prevents duplicates, not omissions (RC-17).
- **Approved direction.** The analytics consumer, if a budget exists for user, category and currency, locks the budget row (`FOR UPDATE`) before recomputing the month's spending. In `READ COMMITTED` the statement after the lock sees the movements already committed by the other transaction. The alert is inserted with `ON CONFLICT DO NOTHING`. The thresholds are re-evaluated also when the budget is created and modified, under the same lock. An alert already issued is not withdrawn if the spending drops because of a reversal.
- **Documents to update.** Domain RC-17 (already aligned); Domain §4.4.
- **Acceptance test.** Forced sequence 70 + 6 + 6 with a threshold of 80: exactly one alert. Budget created when the spending has already exceeded the threshold: alert at creation.

### DI-27 — Rebuild and backfill of the projection

- **Gate:** M8.
- **Problem.** `ON CONFLICT DO NOTHING` performs a backfill: it inserts the missing rows, but leaves wrong values and extraneous rows. A rebuild that deletes first must coordinate with the active consumers. Moreover analytics must read the ledger's data without breaking the boundaries between modules.
- **Approved direction.**
  - Two distinct operations. The **backfill** inserts the missing rows and can run online.
  - The **rebuild** is a durable job (DI-24). It pauses the analytics consumer (the worker skips its deliveries without counting attempts), waits for the deliveries in progress, deletes and recomputes in a single transaction from a consistent snapshot, then resumes. The pending deliveries are applied idempotently.
- **To decide by the gate.** How analytics reads the ledger:
  - (a) an internal ledger API that returns the movements in blocks: it respects the boundaries, but is slower;
  - (b) a read-only view published by the ledger as part of its API, with a read-only privilege for analytics: a documented exception to the rule "a module does not read another's tables".
  - Initial recommendation: (a), to be measured.
- **Documents to update.** Domain RC-22 (already aligned) and §4.4; Architecture §8.2 if (b) is chosen; ADR-0001 if (b) is chosen.
- **Acceptance test.** With one missing row, one wrong, one extraneous and pending events, after the rebuild the projection matches the one computed from the ledger in the test.
- **Current status: decision taken, rebuild implemented as a transaction, not yet as a durable job.**
  - **Reading the ledger: option (a).** `LedgerEntriesApi.entriesAfter(id, limit)`, public API of the ledger, returns the entries in blocks in identifier order, with the owners of both sides and no names. No module reads the ledger's tables; no exception to the boundary. To be measured in M10.
  - **Rebuild** (`ProjectionRebuild`): a `REPEATABLE READ` transaction that pauses the consumer (exclusive advisory lock, which waits for the delivery in progress), deletes the projection and recomputes it from the ledger's blocks with **the same projector** as the events. The pending deliveries, at the end, insert nothing twice: the row's key is the entry's identifier.
  - **Verified** by `AnalyticsIT.aRebuildGivesBackTheProjectionTheEventsBuiltWhateverWasWrongWithIt` (missing row, row replaced by a wrong one, extraneous row: after the rebuild the user's projection is identical to the one built from the events) and by `OutboxIT.aPausedConsumerIsSkippedWithoutCountingAttemptsAndResumesAfterwards`.
  - **Backfill** (`ProjectionRebuild.backfill`, run at every start by `BackfillOnStartup`): inserts only the missing rows, in blocks, one short transaction per block, in parallel with the consumer. It serves the entries older than the projection, which have no event. Found in the browser: without it, Alice's analytics showed only the movements after the outbox. On the first start on the development database it inserted 52 rows; afterwards, the November totals of the analytics match the sum of the debits in the statement (30 movements, €1,312.54). Verified by `AnalyticsIT.aBackfillAddsTheMovementsThatHaveNoEventAndNothingTwice`. It reads the whole ledger at every start: to be replaced with a resume point in M10. **Measured in M10:** about 1,190 entries per second, so about 71 minutes of startup at 5 million entries, with readiness held until the end ([report §5.8](PERFORMANCE_REPORT.md#58-virtual-threads-memory-and-startup)). The resume point is not implemented yet; on the volume the backend starts with `bankingsim.analytics.backfill-on-startup=false`.
  - **Missing:** the durable job (DI-24, M7) with the `202` resource; today, if the process stops halfway, the transaction is rolled back and the projection stays as it was. No endpoint exposes the rebuild (the operations section belongs to M7).

### DI-28 — Reversals in the analytics

- **Gate:** M8.
- **Problem.** The ledger handles the reversal correctly, but if spending sums all the debits, someone who paid and was then refunded keeps the spending and also records an income. An analytical semantics for reversals is missing.
- **Approved direction.** The reversal is projected as the original movement with the opposite sign, in the month of the reversal and in the original's category. A reversed payment reduces the net spending of its category; a reversed deposit reduces income. Spending and budget consumption are net; the monthly trend (level 2) shows net income and outgoings. Alerts already issued remain. The projection derives category and direction from the original movement, which is in the same module.
- **Documents to update.** Domain §6.4 and §4.4; API §11.7.
- **Acceptance test.** Payment and reversal in the same month; in different months; reversal of an own-account transfer (no effect on the analytics); reversal of a deposit. Balance, spending and budget verified separately.
- **Current status: semantics implemented in the projector, but the ledger does not produce reversals yet** (the reversal command belongs to M7). `MovementProjector` projects a reversal as the original movement with the opposite sign, in the category and with the own-account flag of the original, in the month of the reversal; if the reversal arrives before the original, the projector fails and the outbox retries. Verified only with facts built by the test (`AnalyticsIT.aReversalNetsTheSpendingOfTheOriginalCategoryInTheMonthOfTheReversal`: payment in July, reversal in August, reversal arriving first). The full acceptance tests remain to be done when reversals exist.
- **To do with reversals (M7).** `movementCount` in the spending report also counts reversal rows, and the "Pagamenti" (payments) KPI of the analytics page sums it (`paymentCount`). Today it matches the payments because reversals do not exist; when they do, the report will have to count only positive rows, or expose the payments separately.

### DI-29 — Idempotent history generator

- **Gate:** M8.
- **Problem.** A fixed random seed is not enough to make the generator idempotent across restarts, concurrent runs or partial resumptions.
- **Approved direction.**
  - The generator produces for every customer account a deterministic sequence of movements to or from counterparties.
  - Every movement carries the precondition on the expected sequence number of the customer account, checked under the lock.
  - A restart resumes from the sequence number reached; a concurrent run fails the precondition and stops.
  - It works only on accounts without movements of the user's own and in chronological order, so sequence number and date stay aligned.
- **Documents to update.** Plan M8; Domain §12.
- **Acceptance test.** Two consecutive runs produce the same state; a stop halfway followed by a resumption produces the same state as an uninterrupted run; two concurrent runs produce the same state.
- **Closed.** `HistoryGenerator` (`simulation` module) and `LedgerPostingApi.postHistorical(command, date, expectedSequence)`: the ledger accepts a backdated posting only if the customer account has exactly the expected sequence number (under the lock), if the date does not precede the account's last entry and is not in the future, and if the other side is a system account. The plan is a pure function of the seed and the account's opening date; a resumption starts from the sequence number reached, which is also how a stop halfway is resumed. Verified by `HistoryGeneratorIT` (deterministic plan, second run without effects, two simultaneous runs = one, an already used account never touched) and by `DemoSeedConcurrencyIT` (three seeds, one history). **Declared oddity:** the history ends before the account's opening date, which the ledger sets at the moment of creation.

### DI-30 — Performance of the filtered statement

- **Gate:** M10. The text of the documents has already been corrected.
- **Problem.** The index `(account_id, account_seq)` serves the ordered statement well, but with filters by period or by direction it may have to discard very many rows, for example a few historical debits among millions of recent credits.
- **Approved direction.** The cost guarantee applies only to the unfiltered statement. For filters it is a goal to be measured with skewed distributions. Candidate indexes: `(account_id, direction, account_seq)` for the direction; for the period, the mapping between a date range and a range of sequence numbers, possible because date and sequence number are aligned.
- **Documents to update.** Domain §14; ADR-0011; [API §5](API_SPECIFICATION.md#5-pagination-and-filters) and NFR-P1 are already aligned.
- **Acceptance test.** Plans and buffers read with rare filters, empty ranges, remote periods and different depths, on skewed data.
- **Measured in M10 ([report §5.7](PERFORMANCE_REPORT.md#57-volume-execution-plans-and-trigger-cost)).** On 5.08 million entries, one account has 2 million credits and 20 debits.
  - Without filters the page costs 0.6–0.9 ms at every depth (NFR-P1 confirmed).
  - The rare filter costs 587 ms (89 thousand blocks), the remote period 632 ms, the empty period 448 ms.
  - The candidate index `(account_id, direction, account_seq)`, tried only on the load database and then removed, brings the rare filter to 0.57 ms without changing the unfiltered plan. It costs 241 MB, and one more insert per entry whose cost is not measured.
  - Next step: measure that cost with scenario B, then decide; for the period, the translation into sequence numbers. It stays open.

### DI-31 — Isolated bulk loading

- **Gate:** M10.
- **Problem.** A bulk write path separate from the ordinary one can interfere with normal writes or produce data without the expected effects.
- **Approved direction.**
  - The loader runs only on a dedicated database, explicitly marked as such, and refuses to start otherwise.
  - It inserts the data respecting every constraint, deferred trigger included, and measures its cost.
  - At the end it runs the reconciliation and checks the expected totals.
  - It never runs together with application instances that write.
- **To decide by the gate.** How the database is marked; how the absence of other instances is verified.
- **Documents to update.** Plan M10; Architecture §13.
- **Acceptance test.** On an unmarked database the loader refuses to start; after the load the reconciliation returns `PASSED` and the totals match the expected ones.
- **Closed.**
  - **Marking:** `ALTER DATABASE bankingsim SET bankingsim.environment = 'perf'`, written by the superuser when the container of [`infra/perf`](../infra/perf/compose.yaml) is created, a Compose project separate from the development one. Every session reads it with `current_setting`; the application, which does not own the database, cannot write it.
  - **Absence of other instances:** the loader refuses to start if `pg_stat_activity` contains a connection with `application_name = bankingsim-backend`.
  - **Checks:**
    - `PerfDatabaseGuardIT`: unmarked database refused, marked database accepted, the application cannot mark;
    - [`volume-load.sql`](../infra/perf/sql/volume-load.sql) run on an unmarked temporary database: refusal before any write;
    - after loading 5.08 million entries, all the accounting checks at 0 and the application's reconciliation `PASSED` in 35 s.
  - **Cost of the deferred trigger:** about 11–13% of the load.
  - **Difference from the plan:** the loader is SQL, not a class of the `simulation` module. It writes no events, audit records or idempotency keys, and fills the projection itself.
