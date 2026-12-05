# ADR-0013 — Integration tests on a real PostgreSQL

- **Status:** Accepted
- **Date:** November 2026
- **Revision:** after the independent review of Phase 0 (see "Revisions")

## Context

The most important properties of the system depend on the exact behaviour of the database: row locks, isolation levels, constraints (deferred ones too), `ON CONFLICT`, `SKIP LOCKED`, advisory locks, privileges. A test that does not exercise them on the real database proves nothing about them.

Race conditions, moreover, show up only with certain orders of events. A test that launches threads in parallel and hopes to hit the wrong order can pass by chance.

## Decision

**Environment.**

- Integration, concurrency and API tests run on **real PostgreSQL started by Testcontainers**, of the same version used in development.
- **One shared container** for the whole run of the suite, to keep the time down.
- **Isolation between tests through data cleanup**, run by the owner user, or with data unique to each test. Not with `@Transactional` on the tests.
- The test application connects as **`bankingsim_app`**, Flyway as **`bankingsim_owner`**: the same users and privileges as the real run, with explicitly configured credentials.

**Techniques.**

- **Forced interleavings.** The test holds a lock with its own connection (a row, an advisory lock), starts the transaction to verify, waits to see it blocked in `pg_stat_activity` (`wait_event_type = 'Lock'`) and then releases the lock in the desired order. The dangerous order is obtained on every run, without hooks in the production code. Repeated simultaneous starts remain as an additional check.
- **Blocking test consumers** (latches) for the workers, to stop them at a precise point.
- **Database constraints** proved with deliberately wrong writes run by the application user, up to the commit.
- **Lost response:** a filter present only in the tests that discards the response after the commit.
- **Real process stops** for the worker and background jobs (from M6).
- **Browser through the proxy:** Playwright with nginx for cookies and renewal between tabs (from M5).

**Why no `@Transactional` on integration tests.** Rolling back the transaction at the end of the test is convenient, but:

- the threads of a concurrency test do not see the uncommitted data of the main thread;
- the code under test never reaches the commit, so deferred constraints, locks released at commit and behaviour after the commit are not exercised: the double-entry trigger would never fire;
- the test's transaction wraps the code's transaction, altering its propagation.

## Alternatives considered

| Alternative | Reason for rejection |
|---|---|
| In-memory H2, even in PostgreSQL compatibility mode | Different locks, isolation and dialect: a concurrency test green on H2 says nothing about the real behaviour. |
| Embedded PostgreSQL (libraries that start the binaries without Docker) | Avoids Docker, but with less control over version and configuration. |
| Shared development database | Tests neither isolated nor reproducible. |
| Repository mocks | Useful for unit tests of the logic; they verify nothing of what matters here. |
| Hooks in the production code to stop transactions at precise points | Test code inside production code; locks held by the test achieve the same result from outside. |
| Repeated simultaneous starts only | They can pass by chance: the dangerous order is not guaranteed. |

## Consequences

**Positive**

- The tests verify the behaviour that matters, with the same privileges as production.
- Race conditions are reproduced on every run, not by luck.
- Same environment locally and in CI.

**Negative**

- Docker is needed to run the suite.
- A slower suite than in-memory tests; the total time must be watched.
- Data cleanup between tests must be designed carefully so as not to introduce dependencies between tests.
- Forced interleavings require knowing which locks the code takes: the test is more tied to the implementation.
- With `@ServiceConnection` the application would connect as the container's superuser, and the privilege tests would pass for the wrong reason.

## Verification

- The privilege test fails if the application connects with a user that has too many permissions: it is also the proof that the test configuration is correct.
- Every race condition in the catalogue has a test with a forced interleaving, or a written justification if that is not possible.
- Suite time recorded in CI; if it exceeds a reasonable threshold, action is taken (reused container, parallel tests).

## Implementation notes

**M0, increment 3.**

- **Container as a bean.** The PostgreSQL container is a bean of the Spring test context (`PostgresTestConfiguration`): it is born with the context and stops when the context is closed, by eviction from the cache or at the end of the JVM. A cached context therefore cannot point to an already stopped container. Verified with an experiment: with the cache reduced to a single context, every eviction closes context and container together.
- **Same image and same initialisation.** The image is the same as in `infra/compose.yaml`, and a unit test checks that it stays so. The initialisation script is the same as in the development environment. The properties that depend on the container (URL and password) are registered by a `DynamicPropertyRegistrar`; the users remain those of `application.yml`.
- **A single configuration.** `@IntegrationTest` fixes a single context configuration, so all the integration tests share a context and a container. Annotations that change the configuration (`@MockitoBean`, `@DirtiesContext`, `@TestPropertySource`, another `@Import`) create a new context and a new container: they must be justified.
- **Test rules:**
  - no `@Transactional` on the tests;
  - data unique to each test, no dependency on the order of execution;
  - structural fixtures (DDL) run by the owner, in one of the two following ways depending on who uses them:
    - **used by the same transaction that creates them:** the fixture is created and verified before a `ROLLBACK`. PostgreSQL's DDL is transactional, so for the other sessions the fixture never existed;
    - **used by another connection** (for example by the application): DDL and any `GRANT`s committed together in a single transaction. An uncommitted change, even to the catalogue, is invisible to the other sessions, which would not find the table (`42P01`). Unique names for each test; removal by the owner in a `finally` block, with `lock_timeout` so that the removal fails instead of waiting;
  - statements that must fail run on dedicated connections (`TestDatabase`), never on the application's pool.
- **Data cleanup.** Table cleanup, run by the owner, is added in M1 together with the first tables.
- **Proof that the check works.** The test verifying that the pool connects as `bankingsim_app` fails if the application uses a more powerful user. Verified by connecting the pool as `bankingsim_owner` on purpose.

## Revisions

- **Phase 0** — Added the forced-interleaving techniques, the filter for the lost response, the real process stops and the browser tests through the proxy (DI-32). See the [design issue register](../DESIGN_ISSUES.md).
