# Transactional Banking Simulator — Product Requirements

> **Status:** draft 1.1 · Revised after the independent review of Phase 0.
>
> **Related documents:** [Architecture](SOFTWARE_ARCHITECTURE.md) · [Domain model](DOMAIN_MODEL.md) · [API specification](API_SPECIFICATION.md) · [Implementation plan](IMPLEMENTATION_PLAN.md) · [Design issues](DESIGN_ISSUES.md) · [ADRs](adr/README.md)

## 1. What Transactional Banking Simulator is

Transactional Banking Simulator is a **simulated** digital banking platform. It manages users, accounts, transfers of fictitious money, spending analytics, budgets, notifications and an operations section for the back office.

The product has two stakeholders with different needs:

- **The simulated end user**, who wants to consult their accounts and move money reliably.
- **The developer of the project**, who wants a system on which to tackle real problems of concurrency, consistency, security and maintenance in Java and Spring.

When the two needs conflict, the correctness of the accounting core wins: one feature fewer is acceptable, a wrong balance is not.

### 1.1 What Transactional Banking Simulator is not

- It is not a real bank. It moves no real money and does not connect to payment networks (SEPA, cards, PagoPA).
- It does not meet, or claim to meet, regulatory requirements (PSD2, anti-money laundering, GDPR, supervision). Where the project imitates a real banking practice, it does so for learning purposes.
- It does not claim performance capabilities. Every number about performance and scalability appears only after it has been measured, with the measurement environment stated.

## 2. Product goals

| ID | Goal | How to recognise that it is reached |
|---|---|---|
| O1 | **Demonstrable accounting correctness.** Simulated money is never created or destroyed. | The automatic reconciliation finds no discrepancies, even after the concurrency tests. |
| O2 | **Robustness to concurrency and retries.** Simultaneous or repeated requests produce no double spending and no duplicates. | Automated tests with parallel and repeated requests leave the system in a consistent state. |
| O3 | **Security by role and by ownership.** Everyone sees and modifies only what is theirs, and relevant actions leave a trail. | Role × endpoint test matrix, tests of access to someone else's resources, a queryable audit log. |
| O4 | **A useful user experience.** Balances, movements, transfers, spending analytics, budgets and notifications in a modern interface. | The use cases of section 4 can be run end to end from the interface. |
| O5 | **Operability.** Whoever runs the system can understand what is happening and intervene. | Operations section, metrics and dashboards available; failed asynchronous deliveries visible and retryable. |
| O6 | **Measured performance.** Behaviour with high volumes is verified, not assumed. | A measurement report with dataset, hardware, scenarios and results (milestone M10). |
| O7 | **Learning.** Every technical choice is justified and linked to the mechanisms of Java and Spring. | ADRs for the main decisions; every milestone lists the concepts covered. |

## 3. Users and roles

### 3.1 Human roles

| Role | Who it is | What it can do |
|---|---|---|
| **Customer** (`CUSTOMER`) | Holder of one or more accounts. | Manage their profile, open accounts, consult balances and movements, order transfers from their own accounts, see their analytics, manage their budgets and notifications. |
| **Operator** (`OPERATOR`) | Back-office staff. | Search users and accounts, consult their movements, block and unblock accounts, record deposits and withdrawals, reverse transfers, consult the audit and the state of asynchronous processing. Cannot order transfers on behalf of a customer. |
| **Administrator** (`ADMIN`) | Technical owner of the platform. | Everything the operator can do, plus role management, enabling and disabling users, manual retry of failed deliveries, rebuilding the projections, starting the simulator. |

A user can have several roles. Whoever signs up alone receives the `CUSTOMER` role; the other roles are assigned by an administrator.

### 3.2 Non-human actors

| Actor | Role in the system |
|---|---|
| **Simulator** | Generates fictitious counterparties and realistic movements (salaries, rent, spending), so that analytics and budgets have data to work on. |
| **Asynchronous worker** | Delivers domain events to the interested modules (notifications, analytics projection). |
| **Scheduler** | Starts the periodic jobs: reconciliation, cleanup of expired data. |

## 4. Main use cases

| ID | Use case | Actor | Expected outcome |
|---|---|---|---|
| UC-01 | Sign up and sign in | Customer | The user obtains a session and keeps it without re-entering the password at every reload. |
| UC-02 | Open an account | Customer | An account is created with a unique number and a zero balance. |
| UC-03 | Consult balance and movements | Customer | The user sees the balance and scrolls the history, even a very long one, without slowdowns tied to depth. |
| UC-04 | Order an internal transfer | Customer | The money moves from the payer's account to the payee's account atomically. |
| UC-05 | Check the payee | Customer | Before confirming, the user sees whom the entered account number belongs to. |
| UC-06 | Analyse spending | Customer | The user sees outgoings by category and the trend of income and outgoings over time. |
| UC-07 | Manage budgets | Customer | The user sets a monthly limit per category and sees how much of it has been used. |
| UC-08 | Receive notifications | Customer | The user is informed of credits, executed transfers and exceeded budget thresholds. |
| UC-09 | Record a deposit or a withdrawal | Operator | The account is credited or debited with the counter-entry on a system account. |
| UC-10 | Block or unblock an account | Operator | A blocked account can no longer be moved by customers. |
| UC-11 | Reverse a transfer | Operator | An equal and opposite movement is recorded; the original stays unchanged. |
| UC-12 | Consult the audit | Operator | The operator reconstructs who did what and when. |
| UC-13 | Monitor the system | Administrator | The administrator sees queued events, failed deliveries and the outcome of reconciliations. |
| UC-14 | Generate simulated data | Administrator | The system is populated with demo users and a realistic history. |

## 5. Product decisions from the critical analysis

The initial idea left four points open. The following answers shape all the requirements.

1. **The core is the ledger and transfer engine.** The other areas (analytics, budgets, notifications, operations section) are built on top of the ledger and have lower priority. Without this hierarchy the project would become a broad, shallow CRUD.
2. **Money enters and leaves only through system accounts.** A deposit is not an increment of the balance: it is a transfer from a system account that represents the outside world. This way a verifiable invariant always holds: the sum of all balances, per currency, is zero.
3. **The simulator is a feature, not an accessory.** With a few manual transfers between demo users, analytics and budgets would be empty. The simulator provides counterparties (employer, supermarket, landlord) and a plausible history.
4. **"High volumes" means "measured on high volumes".** The product includes a volume loader and a measurement report; it includes no promises.

## 6. Functional requirements

Priority according to MoSCoW: **M** (Must) indispensable for v1, **S** (Should) planned for v1 and sacrificed only if time runs out, **C** (Could) to do if time is left. The *Milestone* column refers to the [plan](IMPLEMENTATION_PLAN.md).

### 6.1 Identity and access

| ID | Requirement | Priority | Milestone |
|---|---|---|---|
| FR-ID-01 | Sign-up with email, password and full name. | M | M2 |
| FR-ID-02 | Sign-in with email and password; issue of a short-lived access token and of a refresh token. | M | M2 |
| FR-ID-03 | Session renewal with rotation of the refresh token at every use. | M | M2 |
| FR-ID-04 | Detection of the reuse of an already rotated refresh token, with revocation of the whole token family. | M | M5 |
| FR-ID-05 | Sign-out with revocation of the refresh token. | M | M2 |
| FR-ID-06 | Temporary lockout of the sign-in after 5 consecutive failed attempts. | S | M5 |
| FR-ID-07 | Password change with revocation of all active sessions. | S | M5 |
| FR-ID-08 | Reading and changing one's own profile (name). | S | M5 |
| FR-ID-09 | Role assignment and enabling or disabling a user by the administrator. | S | M7 |
| FR-ID-10 | Atomic revocation of sessions: sign-out, detected reuse, password change, disabling and role change prevent subsequent renewals, even with concurrent requests. | M | M2 (mechanism), M5 |

### 6.2 Accounts

| ID | Requirement | Priority | Milestone |
|---|---|---|---|
| FR-AC-01 | Opening an account (`CHECKING` or `SAVINGS`), up to 5 accounts per user. | M | M3 |
| FR-AC-02 | List of one's own accounts with the current balance. | M | M3 |
| FR-AC-03 | Account detail. | M | M3 |
| FR-AC-04 | Statement of movements with cursor pagination and filters by period and direction. | M | M3 |
| FR-AC-05 | Blocking and unblocking an account by the operator, with a reason. | S | M7 |
| FR-AC-06 | Closing an account with a zero balance. | C | — |

### 6.3 Transfers

| ID | Requirement | Priority | Milestone |
|---|---|---|---|
| FR-TR-01 | Internal transfer between two accounts in the same currency, identifying the payee by account number. The `WORLD` system account cannot be the payee of a transfer ordered by a customer. | M | M1, M3 |
| FR-TR-02 | Every transfer generates two immutable ledger entries of equal amount (debit and credit). | M | M1 |
| FR-TR-03 | Refusal of the transfer if funds are insufficient, if an account is not active or if the currencies differ. | M | M1 |
| FR-TR-04 | Idempotency: the same request repeated with the same key produces a single transfer and, for at least 24 hours, the same response as the first execution. | M | M3 |
| FR-TR-05 | Free-text description (up to 140 characters) and optional category. | M | M3 |
| FR-TR-06 | Transfer detail, visible to payer, payee and operators. | M | M3 |
| FR-TR-07 | Payee check: given an account number, the system shows the holder's masked name. | S | M3 (API), M5 (interface) |
| FR-TR-08 | Deposit and withdrawal recorded by the operator with the counter-entry on a system account. | M | M1 (engine), M7 (API) |
| FR-TR-09 | Reversal of a transfer by the operator, at most once per transfer. | S | M7 |
| FR-TR-10 | Checking the outcome of a sensitive operation through its key, without repeating it. The interface recovers operations with an uncertain outcome after a reload or after the page is closed, without keeping financial data in the browser. | M | M3 (API), M4 (interface) |

### 6.4 Analytics and budgets

| ID | Requirement | Priority | Milestone |
|---|---|---|---|
| FR-AN-01 | Spending of the month by category, with percentage share. | S | M8 |
| FR-AN-02 | Monthly trend of income, outgoings and net balance over the last N months. | S | M8 (level 2) |
| FR-AN-03 | Transfers between accounts of the same user count neither as spending nor as income. | S | M8 |
| FR-AN-04 | Monthly budget per category: creation, change, deletion, progress. | S | M8 (level 2) |
| FR-AN-05 | Alert when 80% and 100% of a budget are exceeded, exactly once per threshold and per month. | C | M8 (level 2) |
| FR-AN-06 | Manual recategorisation of a movement. | C | — |

### 6.5 Notifications

| ID | Requirement | Priority | Milestone |
|---|---|---|---|
| FR-NO-01 | In-app notification for a credit received and for a transfer executed. | S | M6 |
| FR-NO-02 | List of notifications, count of unread ones, marking as read. | S | M6 |
| FR-NO-03 | Security notification when the reuse of a refresh token is detected. | C | M6 |

### 6.6 Operations, audit and simulation

| ID | Requirement | Priority | Milestone |
|---|---|---|---|
| FR-AU-01 | Append-only audit log for business and security actions. | M | M5 |
| FR-OP-01 | Search of users and accounts, with consultation of the movements of any account. | S | M7 |
| FR-OP-02 | Filtered consultation of the audit log. | S | M7 |
| FR-OP-03 | State of asynchronous processing: pending events, failed deliveries, manual retry. | S | M7 |
| FR-OP-04 | Accounting reconciliation that can be started on demand and scheduled, with a history of outcomes. | M | M1 (check), M7 (API and UI) |
| FR-OP-05 | Rebuild of the analytics projection from the ledger. | S | M8 |
| FR-SI-01 | Minimal demo data: users with different roles and accounts with initial funds. | M | M4 |
| FR-SI-02 | Generator of a realistic history over several months through simulated counterparties. | S | M8 |
| FR-SI-03 | Volume loader for the performance tests. | S | M10 |

## 7. Non-functional requirements

### 7.1 Correctness and consistency

| ID | Requirement | Verification |
|---|---|---|
| NFR-C1 | A transfer is atomic: either debit, credit and the update of the two balances are recorded, or nothing is. | Integration test with an error injected halfway through the transaction. |
| NFR-C2 | The balance of a customer account never drops below the allowed minimum, not even with concurrent requests. | Test with N threads on the same account; `CHECK` constraint in the database. |
| NFR-C3 | After any concurrency test the reconciliation finds no discrepancies. | The reconciliation runs at the end of every concurrency test. |
| NFR-C4 | The same request repeated with the same idempotency key produces a single effect and, within the 24-hour window, the same response byte for byte. | Test with 20 identical requests in parallel; comparison of the bodies. |
| NFR-C5 | Ledger entries, audit and the identifying columns of accounts cannot be modified or deleted by the application. | The application's database user lacks the necessary privileges; a test proves it. |
| NFR-C6 | The structure of double entry (one debit on the payer and one credit on the payee, with the transfer's amount and currency) is enforced by the database, even in the presence of defects in the code. | Deliberately wrong writes with the application user fail at commit. |
| NFR-C7 | When the client gives up waiting, the outcome on the server is already decided; an uncertain outcome never produces a second effect. | Tests on the hierarchy of timeouts; lost-response test with outcome check. |

### 7.2 Security

| ID | Requirement | Verification |
|---|---|---|
| NFR-S1 | Passwords are stored only as Argon2id hashes. | Schema review; test on the hash format. |
| NFR-S2 | 10-minute access token with a verified profile (algorithm, issuer, audience, mandatory claims); opaque refresh token, stored as a hash, rotated at every use; atomic revocation per session or per security version. | Tests of profile, expiry, rotation, reuse and concurrent revocation. |
| NFR-S3 | A user cannot read or modify someone else's resources; the system answers as if the resource did not exist. | Cross-access tests on every endpoint with an identifier. |
| NFR-S4 | Every endpoint declares the allowed roles; by default everything is denied. | Role × endpoint test matrix. |
| NFR-S5 | No secrets in the repository or in the logs (passwords, tokens, keys). | Review; tests on the logs of the authentication endpoints. |
| NFR-S6 | Every input is validated at the API boundary; queries use parameters only. | Validation tests; review of native queries. |
| NFR-S7 | The authentication endpoints are protected by rate limiting and by a limit on simultaneous hashes. | Hash limit test; documented manual test on the reverse proxy. |
| NFR-S8 | Privileged operations and those that move money refuse an access token issued before a role change, a password change or a disabling. | Test with a token kept and then outdated (M5). |

The project does not claim that the system is "secure": it states which controls are implemented and how they are verified.

### 7.3 Performance and scalability

The numeric thresholds are **provisional**: they exist to make a test fail, not to describe the system. They must be confirmed or revised after the first measurement (M10).

| ID | Requirement | Verification |
|---|---|---|
| NFR-P1 | The cost of a page of the unfiltered statement does not depend on the depth of the page. For the filtered statement it is a goal, not a guarantee, until it is measured. | `EXPLAIN (ANALYZE, BUFFERS)` at different depths on a dataset of at least 5 million movements, including skewed distributions and rare filters. |
| NFR-P2 | The analytics queries for a user read only that user's rows in the requested period. | Execution plan on the same dataset. |
| NFR-P3 | Load tests with declared scenarios; provisional threshold: p95 of `POST /transfers` below 300 ms with 50 virtual users. | k6 scenarios; results in the measurement report with the hardware stated. |
| NFR-P4 | The delay of asynchronous processing is observable and, in normal conditions, of the order of seconds. | Metric of the age of the oldest waiting event. |
| NFR-SC1 | Application instances keep no state in memory between one request and the next. | Two instances behind a reverse proxy pass the same functional tests (M11, level 2). If level 2 is not completed, the requirement stays "to be verified". |
| NFR-SC2 | With several instances, no asynchronous event is processed twice in its effects and no scheduled job produces duplicate results. | Tests with two concurrent workers (M6) and with two application contexts (M7); with two real instances in M11 (level 2). |

### 7.4 Reliability and observability

| ID | Requirement | Verification |
|---|---|---|
| NFR-R1 | A recorded domain event is not lost if the process stops. | A test that interrupts the processing and checks the redelivery. |
| NFR-R2 | Failed deliveries are retried with an increasing wait and, after 10 attempts, set aside and made visible. | Test with a consumer that always fails. |
| NFR-R3 | Shutting down the application completes the requests in progress before closing. | Documented manual test. |
| NFR-O1 | Structured JSON logs with the request identifier and, if present, the user identifier. | Review of the output; test on a sample request. |
| NFR-O2 | Technical and business metrics exposed in Prometheus format, with versioned dashboards. | Grafana dashboards started by Docker Compose. |
| NFR-O3 | Separate health endpoints for "process alive" and "ready to receive traffic". | Calls to the endpoints with the database up and down. |

### 7.5 Maintainability and usability

| ID | Requirement | Verification |
|---|---|---|
| NFR-M1 | The boundaries between modules are verified automatically. | Architecture test in CI. |
| NFR-M2 | The database schema evolves only through versioned migrations. | Start from an empty database in CI. |
| NFR-M3 | Every domain invariant has at least one test that fails if the invariant is violated. | Invariants → tests table in the [domain model](DOMAIN_MODEL.md). |
| NFR-M4 | The types used by the front end derive from the OpenAPI contract generated by the backend. | Alignment check between generated and versioned types: locally until M5, then in CI. |
| NFR-M5 | The whole system starts locally with a single command. | `docker compose up` from a freshly cloned repository (from M5). The core demo starts by following the README. |
| NFR-U1 | Interface in Italian, usable from the keyboard and readable on screens from 360 px up. | Manual check with a checklist; WCAG 2.1 AA as a reference, without certification. |
| NFR-U2 | Every error shown to the user says what happened and what they can do. | Review of the messages associated with the error codes. |

## 8. User stories and acceptance criteria

The criteria are written as verifiable examples. The error codes are defined in the [API specification](API_SPECIFICATION.md).

### US-01 — Sign-up
*As a visitor I want to sign up with email and password, so that I can open an account.*

- Given an email address not yet registered and a password of at least 12 characters, when I submit the sign-up, then I receive a confirmation and can sign in.
- Given an already registered email (even with different capitalisation), when I submit the sign-up, then I receive the error `EMAIL_ALREADY_REGISTERED` and no user is created.
- Given a password shorter than 12 characters, when I submit the sign-up, then I receive a validation error that names the field.

### US-02 — Session
*As a customer I want to stay authenticated while I use the application, without re-entering the password at every reload.*

- Given correct credentials, when I sign in, then I receive an access token and the browser receives a refresh cookie not readable by JavaScript.
- Given an expired access token and a valid refresh token, when the application asks for renewal, then I receive a new access token and the previous refresh token stops being valid.
- Given an already used refresh token, when it is presented again beyond the tolerance window, then all the sessions of the same family are revoked and the event ends up in the audit.
- Given wrong credentials 5 consecutive times, when I try again, then the sign-in stays locked for 15 minutes even with the right password.
- Given two open tabs renewing the session at the same moment, when both receive the response, then neither is signed out (M5).
- Given a session revoked while another request is renewing it, when the revocation is committed, then no token of that session allows renewing it any more.

### US-03 — Account opening
*As a customer I want to open an account, to receive and send money.*

- Given a customer with fewer than 5 accounts, when they open an account, then they get an active account with a zero balance and a unique number.
- Given a customer with 5 accounts, when they open another one, then they receive `ACCOUNT_LIMIT_REACHED`, even if two requests arrive at the same instant.

### US-04 — Balance and movements
*As a customer I want to see the balance and movements of my accounts, to know how I am using my money.*

- Given an account with movements, when I open the statement, then I see the movements newest first, each with amount, direction, counterparty, description and resulting balance.
- Given a long statement, when I scroll down, then the following pages arrive without duplicates or gaps, even if new movements arrive in the meantime.
- Given the identifier of an account that is not mine, when I ask for its movements, then I receive "not found".

### US-05 — Transfer
*As a customer I want to transfer money to another account, knowing that the operation either succeeds completely or does not happen.*

- Given an account with €100.00 and a valid payee, when I order €30.00, then my balance becomes €70.00, the payee's increases by €30.00, and a debit and a credit linked to the same transfer appear.
- Given an account with €100.00, when I order €100.01, then I receive `INSUFFICIENT_FUNDS` and no balance changes.
- Given an account with €100.00, when two transfers of €80.00 start together, then exactly one succeeds.
- Given a blocked account (mine or the payee's), when I order a transfer, then it is refused.
- Given an amount with more decimals than the currency allows, when I send it, then it is refused, not rounded.
- Given the `WORLD` system account as payee, when I order a transfer, then it is refused and no balance changes.

### US-06 — Safe retry
*As a customer I want to be able to repeat a transfer after a network error, without risking paying twice.*

- Given a transfer request that succeeded, when I repeat it with the same idempotency key and the same content within 24 hours, then I receive the same response, byte for byte, and no second transfer is created.
- Given the same key with different content, when I send the request, then I receive `IDEMPOTENCY_KEY_REUSED`.
- Given 20 identical requests sent in parallel, when they finish, then a single transfer exists.
- Given a transfer whose response was lost, when I reload or reopen the page, then the application shows it as "outcome to be checked", asks the server for the outcome and does not send a new transfer without my explicit confirmation.
- Given a transfer still being processed, when I check its outcome, then I see "processing" and I am not offered to repeat it.
- Given a transfer that never reached the server, when at least 60 seconds have passed since sending, then the application shows it as "not executed" and I can order it again.
- Given a transfer to be checked, when I inspect the browser's `localStorage`, then I find only the key, the type of operation and the instant, without amount or payee.

### US-07 — Payee check
*As a customer I want to see whom an account number belongs to before confirming, so as not to pick the wrong recipient.*

- Given an existing account number, when I enter it, then I see the holder's first name and the initial of their surname.
- Given a number with wrong check digits, when I enter it, then the error is reported before sending.

### US-08 — Spending analytics
*As a customer I want to see where my money goes, to decide where to save.*

- Given outgoing movements in a month, when I open the month's analytics, then I see the total per category and the share of each.
- Given a transfer between two of my accounts, when I open the analytics, then it appears neither among spending nor among income.
- Given a transfer just executed, when I open the analytics, then I find it within a few seconds (the analytics are updated asynchronously).

### US-09 — Budget
*As a customer I want to set a monthly limit per category, to keep spending under control.*

- Given a budget of €400.00 for `GROCERIES` and spending of €340.00 in the month, when I open the budgets, then I see 85% used and the status `WARNING`.
- Given a budget that already exists for a category, when I create another one for the same category, then I receive `BUDGET_ALREADY_EXISTS`.
- Given a budget modified in two tabs, when I save the second change, then I receive `CONCURRENT_MODIFICATION` instead of overwriting the first.

### US-10 — Notifications
*As a customer I want to be notified when I receive money.*

- Given an incoming transfer, when it is recorded, then within a few seconds I find a notification with amount and payer.
- Given a delivery of the event repeated by the system, when it is processed again, then no second notification appears.

### US-11 — Counter deposit and withdrawal
*As an operator I want to record a deposit or a withdrawal on a customer account.*

- Given an active account, when I record a deposit of €500.00, then the balance increases by €500.00 and the `WORLD` system account decreases by the same amount.
- Given a customer without the operator role, when they call the deposit endpoint, then they receive "access denied".

### US-12 — Blocking an account
*As an operator I want to block a suspicious account.*

- Given an active account, when I block it stating the reason, then outgoing and incoming transfers ordered by customers are refused and the action appears in the audit with my identifier.
- Given a transfer in progress on the same account at the same instant, when the block arrives, then the transfer either completes before the block or is refused: no intermediate state exists.

### US-13 — Reversal
*As an operator I want to cancel the effects of a wrong transfer without erasing its trail.*

- Given a transfer, when I reverse it, then a new transfer of type `REVERSAL` is created with the accounts inverted and the original stays unchanged.
- Given a transfer already reversed, when I reverse it again (even in parallel), then I receive `TRANSFER_ALREADY_REVERSED`.

### US-14 — Audit
*As an operator I want to reconstruct who did what.*

- Given a successful business action, when I search the audit, then I find actor, action, resource, outcome, date and request identifier.
- Given a failed or denied sign-in, when I search the audit, then I find the event even if no data was modified.
- Given an attempt to read another user's account, when the system answers `404`, then the attempt still appears in the audit, with actor, requested resource and request identifier, without data about the holder (M5).

### US-15 — Operational monitoring
*As an administrator I want to know whether asynchronous processing and accounting are healthy.*

- Given a delivery that failed 10 times, when I open the monitor, then I see it among the `DEAD` deliveries with the last error and can retry it.
- Given a reconciliation that has run, when I open its outcome, then I see the number of accounts checked and the list of any discrepancies.

## 9. Scope of the first release and roadmap

### 9.1 Core demo (end of Phase 1)

It is an independent, verifiable milestone, with its own criteria and a dedicated tag. The plan describes its criteria and checkpoints.

A vertical slice that demonstrates the core:

- Sign-up, sign-in and session renewal.
- Account opening and list of accounts with balance.
- Transfer with idempotency key, saved response and identical replay.
- Recovery of an operation with an uncertain outcome after a page reload.
- Statement of movements with cursor pagination.
- Minimal demo data (two customers with initial funds), created by an idempotent seed.
- `./mvnw verify` green locally, including concurrency tests, database constraint tests and reconciliation.

Outside the demo, but inside v1: payee check in the interface (the API already exists), nginx and rate limits, check of the OpenAPI contract in CI.

### 9.2 Release v1

v1 has two levels.

**Level 1, the commitment of v1.** All the **M** requirements, plus:

- advanced security and audit (M5);
- outbox and notifications (M6);
- operations section with complete APIs and an essential interface (M7);
- analytics projection, spending by category, rebuild and simulator (M8);
- observability (M9);
- volume and load measurements (M10);
- README and end-to-end tests (M11).

**Level 2, if the observed velocity allows it**, in this order: running with two instances; monthly trend (FR-AN-02); complete operations interface; budgets and alerts (FR-AN-04, FR-AN-05).

**Order of what to give up**, in reverse: budgets and alerts → breadth of the operations interface → analytics beyond spending by category → running with two instances → reduced volume loader (1 million entries instead of 5). A postponed requirement is marked as **"postponed"**, with the reason, never as "met". The accounting core, idempotency, security and audit are not reduced.

### 9.3 Roadmap beyond v1

Each item enters development only when the stated condition occurs. Without that condition it would be unjustified complexity.

| Evolution | Entry condition |
|---|---|
| Message broker (Kafka or RabbitMQ) fed by the outbox | A consumer outside the monolith, or a measured outbox delay that polling cannot reduce. |
| Distributed cache or rate limiting (Redis) | A measured hot read that the database cannot sustain, or per-user limits to share between instances. |
| Real-time notifications (SSE or WebSocket) | Polling turns out to be inadequate for the user experience or too expensive for the measured load. |
| Multi-currency with exchange | A product decision; requires rates, rounding and transit accounts. |
| Scheduled and recurring transfers | A product decision; it is a resource distinct from the transfer, which remains a fact that has already happened. |
| Daily operating limits per account | A product decision; the lock on the payer's account already makes them serialisable. |
| Two-factor authentication, external identity provider (OIDC) | A need for single sign-on or for a second verification channel. |
| Ledger partitioning, read replicas | Measured tables and execution plans that show real degradation. |
| Kubernetes and cloud deployment | A need for high availability or for scaling beyond a single machine. |
| Extraction of a module into a separate service | Demonstrated needs for independent scaling or release. |
| Level 2 items not completed in v1 (two instances, monthly trend, complete operations interface, budgets and alerts) | Time left after v1; they stay marked as "postponed". |
| Recategorisation of movements, account closure, statement export | Time left after v1. |
