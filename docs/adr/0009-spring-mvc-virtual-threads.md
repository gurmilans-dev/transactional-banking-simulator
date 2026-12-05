# ADR-0009 — Spring MVC on virtual threads

- **Status:** Accepted
- **Date:** November 2026
- **Revision:** after the independent review of Phase 0 (see "Revisions")

## Context

The application runs JDBC transactions, blocking by nature: every request spends most of its time waiting for the database. The execution model must serve many simultaneous requests, stay simple to write and to diagnose, and be compatible with JPA.

## Decision

Spring MVC, with virtual threads enabled (`spring.threads.virtual.enabled=true`), on Java 21 LTS.

- Every request runs on a virtual thread; the code is sequential and blocking.
- When a virtual thread blocks on I/O, the JVM releases the underlying platform thread.
- The effective limit on concurrency becomes the **connection pool** (HikariCP). It starts from the default value (10 connections) and is tuned with the M10 measurements, together with the maximum wait times.
- The pool is shared between interactive requests, the worker and background jobs. The worker uses at most 2 connections, and a concurrency limit on write commands, lower than the pool size, keeps capacity for reads ([DI-23](../DESIGN_ISSUES.md#di-23--pool-contention-and-concurrency-limits)).
- Every wait has a maximum time, according to the hierarchy in section 10.3 of the [architecture](../SOFTWARE_ARCHITECTURE.md#103-timeouts).
- CPU- and memory-heavy work that does not use the pool, such as Argon2 hashes, has its own limit: a semaphore ([ADR-0008](0008-autenticazione-jwt-refresh-rotation.md)).

## Alternatives considered

| Alternative | Reason for rejection |
|---|---|
| Spring WebFlux with R2DBC | The reactive model makes transactions, debugging and reading stack traces harder, and is not compatible with JPA. The advantage concerns loads with very many slow, long connections, not this one. |
| Spring MVC with platform threads | Works; concurrency is limited by the size of the server's thread pool, and every thread costs memory. |
| Java 25 LTS instead of 21 | From JDK 24 a virtual thread blocked inside `synchronized` no longer holds the platform thread. Java 21 is already installed and is more representative of current enterprise environments; moving to 25 is the countermeasure if the measurements showed significant *pinning*. |

## Consequences

**Positive**

- Sequential code, readable stack traces, transactions and `ThreadLocal`s that work as expected.
- Low cost per waiting request: the bottleneck moves to the database, where it belongs.

**Negative**

- On Java 21 a virtual thread that blocks inside a `synchronized` block holds the platform thread (*pinning*). It must be avoided in the project's code and watched for in the libraries.
- Many requests can be left waiting for a connection: without maximum times, a slowdown of the database would become an endless queue.
- Expensive or large `ThreadLocal`s, multiplied by many virtual threads, weigh on memory.

**Comparison with other platforms**

- In Node.js there is a single thread with asynchronous I/O, and blocking stops everything. In Spring MVC blocking is the normal way of working, because every request has its own thread.
- In ASP.NET Core, `async`/`await` makes the compiler split the method into continuations. With virtual threads the result is similar, but the JVM achieves it at runtime and the code stays synchronous.

## Verification

- Recording with Java Flight Recorder during the load tests (M10), looking for `jdk.VirtualThreadPinned` events.
- Connection pool metrics (active connections, waiting requests, wait time) during the k6 scenarios.
- Experiments with different pool sizes, documented in the measurement report.
- A scenario saturating a hot account, sign-ins and the worker at the same time, measuring the requests on independent accounts.

## Revisions

- **Phase 0** — Added the split of the pool between requests, worker and background jobs, the link with the hierarchy of timeouts and the hash limit (DI-05, DI-15, DI-23). See the [design issue register](../DESIGN_ISSUES.md).
