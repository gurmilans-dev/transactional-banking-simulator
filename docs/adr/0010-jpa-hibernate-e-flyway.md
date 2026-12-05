# ADR-0010 — JPA and Hibernate for the domain, native SQL for analytics, Flyway

- **Status:** Accepted
- **Date:** November 2026
- **Revision:** after the independent review of Phase 0 (see "Revisions")

## Context

The project has two kinds of data access:

- **transactional:** load a few entities, apply rules, save them, often under a lock;
- **analytical:** aggregations over many rows, with grouping and window functions.

The schema must evolve in a controlled, reviewable way. JPA and Hibernate are the most widespread persistence technology in enterprise Java projects, and among the skills the project wants to build.

## Decision

- **Spring Data JPA and Hibernate** for the transactional model.
- **Native SQL** (`JdbcClient` or native queries) for analytics, reconciliation, bulk inserts and PostgreSQL-specific statements (`ON CONFLICT`, `SKIP LOCKED`, advisory locks).
- **The domain entities are JPA entities.** There is no separate persistence model with mappers.
- **Flyway** with hand-written SQL scripts. Automatic schema generation by Hibernate is disabled in every profile; at startup Hibernate only validates that the schema matches the entities.

Rules of use:

- associations always `LAZY`, explicit loading of what is needed;
- reads for the API through projections (records), not entities;
- `spring.jpa.open-in-view=false`;
- the entities to modify under a lock are loaded with the query that acquires the lock, and **the reads before the lock use projections**, never the entities that will be locked ([ADR-0005](0005-lock-pessimistico-ordinato.md));
- the columns that must not change after insertion are `updatable = false` in the entities and protected by **column privileges** in the database. Without `updatable = false` Hibernate would also include unchanged columns in the `UPDATE`, and the database would reject the statement;
- the tests count the queries of the main use cases.

## Alternatives considered

| Alternative | Reason for rejection |
|---|---|
| jOOQ | Excellent typed SQL, ideal for a ledger. But JPA is the skill the project wants to build. |
| Spring Data JDBC | Simpler than JPA: no persistence context, no lazy loading, aggregates saved whole. A serious alternative; rejected for the same reason as jOOQ. |
| Plain JDBC | Maximum control, but gives up understanding the persistence context and dirty checking. |
| MyBatis | Explicit SQL mapping; less common in recent Spring projects. |
| Domain model separate from persistence (hexagonal) | Doubles the classes to protect against an unplanned change of technology. |
| Liquibase | Equivalent in substance; changelogs in XML or YAML add an abstraction over SQL that is not needed here. |
| Automatic schema generation (`ddl-auto`) | Schema not reviewable, migrations not reproducible, constraints often incomplete. |
| `@DynamicUpdate` instead of `updatable = false` | Updates only the changed columns, but leaves open the possibility of changing an immutable column by mistake; `updatable = false` declares the intention. |

## Consequences

**Positive**

- The domain rules live in the entities; dirty checking reduces the saving code.
- Explicit SQL where the ORM does not help.
- The schema is reviewed code: constraints, indexes, triggers and privileges live in the scripts.

**Negative**

- The domain carries JPA annotations and is subject to some Hibernate rules: a no-argument constructor, care with `equals` and `hashCode`, non-`final` fields.
- Hibernate can emit unexpected queries (N+1, lazy loads, early flushes) if not watched; its identity map can return stale state if an entity is loaded before the lock.
- Two styles of data access coexist, with criteria of use to respect.

**Comparison with other platforms.** The persistence context corresponds to EF Core's `DbContext`; dirty checking to the change tracker; `flush` to `SaveChanges`. The main difference: in Spring the persistence context is bound to the current transaction and thread, not to an object passed around.

## Verification

- Startup with schema validation: it fails if entities and migrations diverge.
- Database created from scratch by the migrations alone in CI.
- Tests on column privileges: changing an account's currency, holder or number fails.
- Tests with query counts on the main use cases.

## Revisions

- **Phase 0** — Added the rules on projections before the lock (DI-04) and on `updatable = false` with column privileges (DI-02). See the [design issue register](../DESIGN_ISSUES.md).
