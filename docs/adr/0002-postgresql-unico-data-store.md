# ADR-0002 — PostgreSQL as the only data store

- **Status:** Accepted
- **Date:** November 2026

## Context

The system needs:

- ACID transactions;
- row locks with controllable wait times;
- declarative constraints (`CHECK`, uniqueness, foreign keys);
- a reliable queue for asynchronous processing;
- a store for idempotency keys, refresh tokens and scheduled-job locks;
- semi-structured fields (event payloads, audit details).

Everything must run on a single machine and stay simple to operate.

## Decision

PostgreSQL is the only data store: domain, outbox, idempotency, audit, refresh tokens and scheduled-job locks. A single database, with one schema per module ([ADR-0001](0001-modular-monolith.md)) and two users: `bankingsim_owner` for the migrations and `bankingsim_app` for the application, with reduced privileges.

The latest stable major version available at the time of M0 is used.

## Alternatives considered

| Alternative | Reason for rejection |
|---|---|
| SQL Server | Technically valid. It is already familiar, so it teaches less; the image is heavier; the default concurrency model uses read locks unless snapshot isolation is enabled. |
| MySQL | Valid, but with more limited support for `CHECK` constraints, partial indexes and some forms of locking. |
| One database per module | Would make the transfer transaction distributed. |
| Redis next to PostgreSQL (cache, idempotency, locks) | A second store, not transactional with the first: the idempotency key and the effect could not be committed together. |
| Message broker next to PostgreSQL | See [ADR-0007](0007-transactional-outbox.md). |
| Document database (MongoDB) | Multi-document transactions exist, but constraints and row locks, central to a ledger, are more natural in a relational database. |

## Consequences

**Positive**

- A single transactional boundary: outbox, idempotency and audit are atomic with the business data.
- A single stateful component to start, back up and observe.
- Mature features for the project's problems: `SELECT … FOR UPDATE [SKIP LOCKED]`, `ON CONFLICT`, partial indexes, advisory locks, `jsonb`.

**Negative**

- A single point of contention and of failure.
- A database-backed queue has a lower capacity than a dedicated broker.
- The database scales mostly vertically.
- PostgreSQL-specific features are used. The lock-in is accepted: changing database is not a goal.

## Verification

- All integration tests run on real PostgreSQL ([ADR-0013](0013-test-con-postgresql-reale.md)).
- The M10 measurements show where the database saturates; the report documents them.
