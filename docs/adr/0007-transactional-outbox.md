# ADR-0007 — Asynchronous processing with a transactional outbox on PostgreSQL

- **Status:** Accepted
- **Date:** November 2026
- **Revision:** after the independent review of Phase 0 (see "Revisions")

## Context

After a transfer, the notifications must be created and the analytics projection updated. There are three ways to do it, and the first two are wrong:

- **In the same transaction:** lengthens the time the accounts stay locked and makes the transfer fail if a secondary function fails.
- **After the commit, in memory:** if the process stops between the commit and the execution, the work is lost.
- **Reliably and decoupled:** the event must be recorded atomically with the fact that generates it, and delivered later.

With several instances of the application, every event must be processed only once in its effects.

## Decision

1. In the business transaction, one row is inserted in `outbox_event` and one row in `outbox_delivery` for every consumer registered for that event type.
2. A worker inside the application processes the deliveries **one per transaction**: it acquires one with `FOR UPDATE SKIP LOCKED`, runs the consumer and marks it as completed, all in the same transaction. The lock stays valid for all the work. A "batch" of deliveries is a loop of these transactions.
3. On error the transaction is rolled back. The failure is then recorded in a new transaction with a **conditional** update on the expected status and number of attempts, so it cannot put back to waiting a delivery that another worker has already completed. The delivery is rescheduled with an increasing wait; after 10 attempts it moves to the `DEAD` state and is visible in the operations section, from which an administrator can retry it.
4. Consumers are idempotent: uniqueness constraints on the identifier of the event or of the entry.
5. Every event carries a version of the payload schema; the contract is defined in [DI-22](../DESIGN_ISSUES.md#di-22--contract-of-internal-events).
6. There is no ordering guarantee between events; consumers do not depend on it.
7. The worker uses at most 2 connections of the pool.

Initial polling interval: 1 second. The full protocol, with the parameters to be fixed, is closed before M6 in [DI-21](../DESIGN_ISSUES.md#di-21--outbox-worker-protocol).

## Alternatives considered

| Alternative | Reason for rejection |
|---|---|
| Kafka or RabbitMQ | One more component to start and operate. Above all, it does not eliminate the outbox: to publish reliably to a broker, the event must still be written in the business transaction. The broker is therefore a later addition, fed by the outbox as one more consumer. |
| `@Async` or `@TransactionalEventListener` | In memory: the event is lost if the process stops after the commit. |
| Spring Modulith's event registry | Does something similar with less code, but hides the mechanism the project wants to make explicit; redelivery with several instances would still have to be designed. |
| A single row per event, without deliveries per consumer | A slow or failing consumer would block the others on the same event. |
| Bulk fetch in one transaction and processing in separate transactions | The locks are released at the commit of the fetch, before the work: a second worker can take the same rows. |
| Savepoint to record the failure in the same transaction | Hibernate's persistence context does not go back to the state of the savepoint: a JPA consumer would leave already persisted entities in memory. |
| PostgreSQL `LISTEN`/`NOTIFY` | Reduces latency but does not guarantee delivery. A possible optimisation alongside polling. |
| Change data capture (Debezium) | Heavy infrastructure for a single database and a single process. |

## Consequences

**Positive**

- An event exists if and only if the fact that generates it has been committed.
- *At-least-once* delivery; because the consumer writes to the same database and the marking happens in the same transaction, the effects are applied only once.
- Consumers independent of each other; failed deliveries visible and retryable.
- Works with several instances without explicit coordination.

**Negative**

- Latency equal to the polling interval.
- Capacity limited by that of the database, which also carries the queue.
- Tables to clean up periodically.
- The worker's code (attempts, waits, states, conditional updates) is the project's responsibility. It is a real implementation cost, accepted for learning purposes.

## Verification

- Rollback of the business transaction: no event (INV-17).
- Real stop of the process halfway through a delivery: on restart the delivery is picked up again and the effect applied once (NFR-R1, RC-16).
- Consumer that always fails: `DEAD` after 10 attempts (NFR-R2).
- Two workers on the same queue: every delivery processed once (RC-15).
- Worker A stopped after the rollback, B completes, A resumes: the delivery stays `DONE` (RC-27).
- Metrics: pending deliveries, age of the oldest, `DEAD` deliveries.

## Implementation notes

**M6, core (migration `V6`). This is not all of M6: the notifications, the delivery monitor and the proof with a real process stop are missing.**

- **API** (`platform.outbox`, named interface): `OutboxPublisher.publish(…)` with propagation `MANDATORY`; `OutboxHandler` (stable name, event type, `handle`); `OutboxEvent.payload(Class)`, which ignores unknown fields with its own mapper, because the application's mapper rejects them in requests; `OutboxWorker.drain()` and `pauseHandlerForThisTransaction(name)`.
- **Consumer registry:** Spring injects all the `OutboxHandler` beans as a list (`OutboxHandlers`); two consumers with the same name make startup fail.
- **Worker** (`OutboxWorkerService`), exactly as in DI-21: one transaction per delivery (`FOR UPDATE SKIP LOCKED`, consumer, `DONE`, commit); the failure is recorded after the rollback, in a new transaction, with `WHERE id = ? AND status = 'PENDING' AND attempts = :seen`. One delivery at a time: never more than one connection.
- **Parameters fixed:** polling interval 1 s (`@Scheduled(fixedDelay)`, on a virtual thread); at most 500 deliveries attempted per run, failed ones included; wait after a failure 2, 4, 8… seconds up to 5 minutes; `DEAD` at the 10th failure; in every worker transaction `lock_timeout` 5 s and `statement_timeout` 30 s.
- **Pausing a consumer** (for DI-27), without state tables: every delivery takes, in shared mode, an advisory lock named after the consumer (`pg_try_advisory_xact_lock_shared`); whoever rebuilds takes it in exclusive mode for the duration of its own transaction. This way it waits for the delivery in progress, and the worker skips that consumer without counting attempts.
- **Index:** partial on `(handler, next_attempt_at, id)` for `PENDING` only, because the worker reads per consumer.
- **Immutability:** the application cannot update or delete an event, and of a delivery it can change only the progress columns.
- **Event `TransferPosted` v1:** published by `PostingService.write` in the posting transaction; contract in the [domain model §15](../DOMAIN_MODEL.md#15-events).
- **Verification** (`OutboxIT`, 11 tests; `LedgerEventsIT`, 4 tests): INV-17; publishing outside a transaction refused; RC-15 with two workers on 40 events and with the row lock held by the test; RC-27; NFR-R2 with a test clock; unknown field in the payload; pausing a consumer; privileges.
- **Mutation tests.** Without the condition in the failure update: RC-27 red. Without `FOR UPDATE SKIP LOCKED`: the test with the lock held does not finish (the worker keeps waiting for the row), stopped by hand. The same test showed that the transaction recording the failure had no wait limits: now it has them, and if it cannot record it leaves the delivery `PENDING` as it was.
- **Declared deviations.** RC-27 is proved by calling the failure recording directly after someone else's completion, not with a latch between rollback and recording: the production code has no hook point for it. RC-16 (real stop of the process halfway through a delivery) is **not** proved by a test: this is why DI-21 stays open.
- **Not yet:** cleanup of completed deliveries, monitor and manual retry of `DEAD` deliveries (M7), metrics (M9).

## Revisions

- **Phase 0** — Clarified that acquisition, processing and completion happen in the same transaction; added the conditional update after a failure; limited the worker's connections (DI-21, DI-23). See the [design issue register](../DESIGN_ISSUES.md).
