# ADR-0001 — Modular monolith with verified boundaries

- **Status:** Accepted
- **Date:** November 2026
- **Revision:** after the independent review of Phase 0 (see "Revisions")

## Context

Transactional Banking Simulator has seven functional areas: identity, accounts and ledger, analytics, notifications, audit, operations, simulation. They must stay separate to remain understandable and maintainable.

The central operation, the transfer, must however update balances, ledger entries, the idempotency key, audit and events atomically. The project has a single developer, limited time and a single machine.

## Decision

A single Spring Boot application with a single database, divided into modules.

- One top-level package per module under `io.github.gurmilansdev.bankingsim`. The public API sits in the module's root package; the implementation in the sub-packages.
- A sub-package can be used by other modules only if it is declared a Spring Modulith **named interface** (`@NamedInterface` in its `package-info.java`). This is the case for the sub-packages of `platform` (`directory`, `idempotency`, `outbox`, `web`, `security`, `time`). Without this declaration Spring Modulith treats every sub-package as internal.
- One PostgreSQL schema per module. Only the owning module reads and writes its tables.
- **No foreign keys between schemas.** References to another module's data are identifiers without a constraint. This way the migration of one module never touches the tables of another, and the schemas can be created in any order.
- Dependencies between modules without cycles. Reactions to another module's facts go through the outbox events ([ADR-0007](0007-transactional-outbox.md)).
- Boundaries verified by a test run in CI, with Spring Modulith.

## Alternatives considered

| Alternative | Advantages | Reason for rejection |
|---|---|---|
| Microservices | Independent release and scaling; boundaries enforced by the network. | The transfer would become a distributed transaction, with sagas, compensations and visible intermediate states. The time would go into infrastructure instead of Java and Spring. No requirement asks for independent scaling. |
| Monolith with global layers (`controller`, `service`, `repository`) | The simplest to start. | No boundary between functional areas: coupling grows without anyone noticing. |
| Maven multi-module | Boundaries enforced by the compiler. | More build configuration and slower refactoring in the early phase. It remains the natural evolution if the test were not enough. |
| Full hexagonal architecture per module | Domain independent of the framework. | Doubles the classes (domain model, persistence model, mapper) to protect against an unplanned change of technology. See [ADR-0010](0010-jpa-hibernate-e-flyway.md). |
| `platform` as an open module | No declarations to maintain. | Makes every internal detail of `platform` public, losing encapsulation. |
| Foreign keys to `identity.app_user` | Referential integrity across modules too. | The migration of `identity` would have to modify other modules' tables, and the order of the milestones would depend on a schema detail. Users are never deleted, so the benefit is minimal. |

## Consequences

**Positive**

- A transfer is a local ACID transaction.
- A single process to start, observe and test.
- The boundaries stay explicit. A module could become a separate service, if measurements justified it, because it already communicates through APIs and events and has no schema constraints towards other modules.

**Negative**

- The boundaries are guaranteed by a test, not by the compiler: a wrong import compiles and fails only in the verification.
- Release and scaling concern the whole application.
- A serious failure in one module, such as exhausting the connection pool, hits all the others.
- A reference between modules is not protected by a constraint: a wrong identifier would be accepted. The risk is limited because the reference comes from the authenticated user or from an event.

## Verification

- Test `ApplicationModules.of(BankingSimulatorApplication.class).verify()` in CI: it fails on cycles between modules and on access to another module's internal packages.
- Test on `pg_constraint`: no foreign key points to a table in another schema.
- Review: no native SQL query names tables of a schema that does not belong to the module.

## Implementation notes

**M0, increment 4.**

- **Version, no fallback.** Spring Modulith 2.1.2. It is not managed by the Spring Boot BOM, but its build declares Spring Boot 4.1.2: it is compiled against exactly the version in use. ArchUnit directly is not needed. The version must be updated together with Spring Boot (Boot 4.2 goes with Modulith 2.2).
- **Only two artifacts.** `spring-modulith-api`, that is the annotations of the `package-info.java` files, with no runtime behaviour; `spring-modulith-core` in the tests only. No starter: no event registry (the outbox belongs to the project, [ADR-0007](0007-transactional-outbox.md)), no runtime support, no `moments`. The boundaries are therefore verified statically by the tests, not enforced while the application runs.
- **Declarations.** Every module declares `@ApplicationModule` with explicit `allowedDependencies`, translated from the graph in [architecture §5.2](../SOFTWARE_ARCHITECTURE.md#52-allowed-dependencies). No module is open.
- **Named interfaces of `platform`.** Today they are `web`, `security` and `time`. `idempotency` (M3) and `outbox` (M6) are declared together with the first type they expose. The other modules use them by declaring `"platform :: *"`, which allows all and only the packages marked with `@NamedInterface`: not the root package of `platform`, which contains no API, nor its internal sub-packages. A new named interface widens the public surface of `platform` for every module, so it requires an architectural review.
- **Test classes outside the model.** `ApplicationModules.of(BankingSimulatorApplication.class)` analyses only the production classes, so `io.github.gurmilansdev.bankingsim.support` does not become a module. Verified with a counterexample: when the test classes are included, `support` appears as a module.
- **The limit of empty modules.** In M0 the modules contain only `package-info.java`, so `verify()` has no code to check. Spring Modulith, moreover, resolves `allowedDependencies` only when it judges a real dependency: a wrong module name would pass. For this reason `ModularityTest` also verifies the declarations: modules, named interfaces, allowed dependencies that exist and have no cycles. It then repeats the verification on a fixture (`io.github.gurmilansdev.bankingsim.support.modularity`) that breaks the rules on purpose: use of an internal type, an undeclared dependency, a cycle.
- **Proof that the check works.** With temporary forbidden dependencies in the production code (`ledger` towards an internal of `platform` and towards `identity`), `verify()` reported both. With a wrong name in `allowedDependencies`, `verify()` stayed green and the test on the declarations failed. With a cycle among the declared dependencies, the test found it. All the changes were removed.

**M5, DI-33.**

- **New named interface `directory`,** after the architectural review required for every new interface (approved in M5). It contains only `AccountHolders`: from user identifiers to display names, in full for the caller and masked for everyone else. It is a dependency inversion: `platform` declares the port, `identity` implements it (`AccountHoldersService`), `ledger.web` uses it. The graph does not change: `ledger` and `identity` already depended on `platform :: *`, and no `ledger → identity` arrow was added (`ModularityTest`: the interfaces of `platform` are now `directory`, `idempotency`, `security`, `time`, `web`, and `verify()` is green).
- **Alternative rejected for now:** a projection of the masked names in the `ledger` schema, fed by `identity` events. It would require the outbox (M6), a contract for the events in a neutral module (DI-22), and would bring personal data into the banking schema.

## Revisions

- **Phase 0** — Added the named interfaces for the sub-packages of `platform` (DI-07) and removed the foreign keys between schemas, previously allowed towards `identity.app_user` (DI-06). See the [design issue register](../DESIGN_ISSUES.md).
- **M5** — Added the named interface `platform.directory` for the account holders' names (DI-33).
