# Documentation

The design of Transactional Banking Simulator was written before the code and kept up to date with it. The documents are
in Italian, except the architecture overview and this index. Where a document and the code disagree,
the code and its tests are the reference; known gaps are listed in the
[README](../README.md#known-limitations).

## Start here

| Document | Language | Read it for |
|---|---|---|
| [Architecture overview](ARCHITECTURE_OVERVIEW.md) | English | The system in one page: modules, a transfer step by step, database rules, idempotency, sessions, outbox, observability |
| [Performance report](PERFORMANCE_REPORT.md) | Italian | The M10 load tests: environment, method, every number measured, the problems found |
| [Screenshots](GALLERY.md) | English | Every screen of the application and the Grafana dashboards |
| [Development notes](DEVELOPMENT.md) | English | Profiles, ports, front-end structure, dashboards as code, conventions |
| [Load tests](../infra/perf/README.md) | English | How to run the M10 scenarios again |

## Design documents

| Document | Content |
|---|---|
| [Product requirements](PRODUCT_REQUIREMENTS.md) | Goals, users and roles, use cases, functional and non-functional requirements (FR-…, NFR-…), user stories, first-release scope and roadmap |
| [Software architecture](SOFTWARE_ARCHITECTURE.md) | Modules and their interfaces, persistence, security, concurrency and time limits, observability, deployment |
| [Domain model](DOMAIN_MODEL.md) | Entities, invariants (INV-…), the database schema, the catalogue of race conditions (RC-…) and how each is prevented |
| [API specification](API_SPECIFICATION.md) | REST conventions, the error format (Problem Details), idempotency, pagination, every endpoint |
| [Implementation plan](IMPLEMENTATION_PLAN.md) | The milestones M0–M11, their acceptance criteria, and their current status at the top |
| [Design issue register](DESIGN_ISSUES.md) | Every design question (DI-…), with its decision or why it is still open |

## Architecture decision records

[ADR index](adr/README.md). Each record states the context, the decision, the alternatives considered
and the consequences.

| ADR | Decision |
|---|---|
| [0001](adr/0001-modular-monolith.md) | Modular monolith with verified boundaries |
| [0002](adr/0002-postgresql-unico-data-store.md) | PostgreSQL as the only data store |
| [0003](adr/0003-ledger-partita-doppia.md) | Append-only double-entry ledger with materialised balances |
| [0004](adr/0004-importi-in-unita-minori.md) | Amounts as integers in minor units |
| [0005](adr/0005-lock-pessimistico-ordinato.md) | Ordered pessimistic locks on accounts |
| [0006](adr/0006-idempotenza.md) | Idempotency with the response saved in the same transaction |
| [0007](adr/0007-transactional-outbox.md) | Asynchronous processing with a transactional outbox on PostgreSQL |
| [0008](adr/0008-autenticazione-jwt-refresh-rotation.md) | Short-lived JWTs and rotating refresh tokens |
| [0009](adr/0009-spring-mvc-virtual-threads.md) | Spring MVC on virtual threads |
| [0010](adr/0010-jpa-hibernate-e-flyway.md) | JPA and Hibernate for the domain, native SQL for reports, Flyway |
| [0011](adr/0011-contratto-api.md) | REST contract: generated OpenAPI (not built yet), Problem Details, cursors |
| [0012](adr/0012-audit-sincrono-e-immutabilita.md) | Synchronous audit, immutability enforced by the database |
| [0013](adr/0013-test-con-postgresql-reale.md) | Integration tests on a real PostgreSQL |
| [0014](adr/0014-stessa-origine-e-docker-compose.md) | Same origin through a reverse proxy (not built yet); Docker Compose |

## By topic

| Topic | Where |
|---|---|
| Ledger and transaction processing | [Architecture overview §3–4](ARCHITECTURE_OVERVIEW.md#3-a-transfer-from-click-to-commit), domain model, ADR-0003/0005 |
| Database design | Domain model (schema), migrations in [`backend/src/main/resources/db/migration`](../backend/src/main/resources/db/migration) |
| Module boundaries | [Architecture overview §2](ARCHITECTURE_OVERVIEW.md#2-modules-and-their-boundaries), ADR-0001 |
| Security | [Architecture overview §6](ARCHITECTURE_OVERVIEW.md#6-authentication-and-sessions), software architecture §9 and §14, ADR-0008, [SECURITY.md](../SECURITY.md) |
| Testing strategy | [README, Testing](../README.md#testing), software architecture §15, implementation plan §1.3, ADR-0013 |
| Observability | [Architecture overview §8](ARCHITECTURE_OVERVIEW.md#8-observability), software architecture §12 |
| Performance | [Performance report](PERFORMANCE_REPORT.md), k6 scenarios in [`infra/perf`](../infra/perf) |
| Known limitations and roadmap | [README, Known limitations](../README.md#known-limitations), implementation plan (status table), design issue register |

The screenshots in `performance/` are the Grafana dashboards during the load tests; those in
`assets/screenshots/` are of the application with its demo data.
