# Architecture Decision Records

Each ADR records an architectural decision: the problem, the choice, the rejected alternatives and the consequences, including the negative ones. It serves whoever reads the code six months from now to understand *why* it is built this way, and whoever wants to change a decision to know what it calls into question.

## Index

| ADR | Decision | Status | Last revision |
|---|---|---|---|
| [0001](0001-modular-monolith.md) | Modular monolith with verified boundaries | Accepted | M5 |
| [0002](0002-postgresql-unico-data-store.md) | PostgreSQL as the only data store | Accepted | — |
| [0003](0003-ledger-partita-doppia.md) | Append-only double-entry ledger with materialised balances | Accepted | Phase 0 |
| [0004](0004-importi-in-unita-minori.md) | Amounts as integers in minor units | Accepted | — |
| [0005](0005-lock-pessimistico-ordinato.md) | Ordered pessimistic locks on accounts | Accepted | Phase 0 |
| [0006](0006-idempotenza.md) | Idempotency with the response saved in the same transaction | Accepted | Phase 0 |
| [0007](0007-transactional-outbox.md) | Asynchronous processing with a transactional outbox on PostgreSQL | Accepted | Phase 0 |
| [0008](0008-autenticazione-jwt-refresh-rotation.md) | Short-lived JWTs and rotating refresh tokens | Accepted | Phase 0 |
| [0009](0009-spring-mvc-virtual-threads.md) | Spring MVC on virtual threads | Accepted | Phase 0 |
| [0010](0010-jpa-hibernate-e-flyway.md) | JPA and Hibernate for the domain, native SQL for analytics, Flyway | Accepted | Phase 0 |
| [0011](0011-contratto-api.md) | REST contract: generated OpenAPI, Problem Details, cursors | Accepted | Phase 0 |
| [0012](0012-audit-sincrono-e-immutabilita.md) | Synchronous audit, immutability enforced by the database | Accepted | Phase 0 |
| [0013](0013-test-con-postgresql-reale.md) | Integration tests on a real PostgreSQL | Accepted | Phase 0 |
| [0014](0014-stessa-origine-e-docker-compose.md) | Same origin through a reverse proxy; deployment with Docker Compose | Accepted | Phase 0 |

The revisions marked "Phase 0" come from the independent review of that phase; each ADR lists them in its "Revisions" section, with a reference to the entries of the [design issue register](../DESIGN_ISSUES.md).

The file names keep the slugs they were created with, so that existing links stay valid.

## Statuses

- **Proposed:** under discussion.
- **Accepted:** in force.
- **Superseded by ADR-NNNN:** no longer in force; the new decision explains why.
- **Withdrawn:** abandoned without replacement.

## Rules

1. **Until the first implementation commit** (Phase 0) an accepted ADR can be corrected directly, with a dated note in the "Revisions" section.
2. **From the first implementation commit** an accepted ADR is not rewritten. If the decision changes substantially, a new ADR is created that supersedes the previous one, and the previous one changes only its status.
3. The **verifications** that emerge during implementation (for example the SQL actually generated) can always be added to an accepted ADR, dated, in the "Implementation notes" section. They do not change the decision.
4. A new ADR is written when a decision is expensive to change, or when someone could reasonably ask "why didn't you do X?".

## Template

```markdown
# ADR-NNNN — Title

- **Status:** Proposed | Accepted | Superseded by ADR-NNNN | Withdrawn
- **Date:** YYYY-MM-DD

## Context
The problem and the constraints that make it hard.

## Decision
What is done, precisely enough to be verified.

## Alternatives considered
Every serious alternative, with the reason it was not chosen.

## Consequences
Positive and negative. The negative ones are not optional.

## Verification
How to show that the decision works and that the code respects it.

## Implementation notes
Facts observed during development, dated.

## Revisions
Only for Phase 0 corrections: date, what changed and why.
```
