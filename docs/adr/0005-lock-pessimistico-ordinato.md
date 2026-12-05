# ADR-0005 — Ordered pessimistic locks on accounts

- **Status:** Accepted
- **Date:** November 2026
- **Revision:** after the independent review of Phase 0 (see "Revisions")

## Context

Several transactions can move money on the same account at the same instant. Without protection:

- two transfers read the same balance and both spend it (double spending, RC-01);
- a transfer checks the "active" status of an account that is blocked an instant later (RC-06);
- two crossed transfers A→B and B→A wait for each other (deadlock, RC-02).

Every entry must also receive a sequence number and a resulting balance, which require reading the up-to-date state of the account.

## Decision

1. Write transactions use `READ COMMITTED`.
2. **Before the lock, only scalar reads.** The preliminary reads (resolving the payee, checking ownership) use projections on immutable columns, never `Account` entities. If the entity entered the persistence context before the lock, the locking query would return the instance already present **without reloading its state**: the row would be locked, but the checks would use the values read earlier.
3. Whoever modifies an account locks its row with `SELECT … FOR UPDATE`, through the query that loads the entity.
4. Whoever locks several accounts does so **in a deterministic order**, decided by a single component used by every code path, with a separate statement for each account, in the established order.
5. All the checks that depend on mutable state (account status, funds) happen after the lock.
6. The wait for a lock has a maximum time, consistent with the hierarchy of timeouts in section 10.3 of the [architecture](../SOFTWARE_ARCHITECTURE.md#103-timeouts); when it is exceeded the request fails with `503 ACCOUNT_BUSY`, retryable with the same idempotency key.
7. A `CHECK` constraint on the minimum balance remains as the last line of defence.
8. A deadlock detected by PostgreSQL is retried once and logged as an error, because it indicates a path that breaks the protocol.

For low-contention entities (budgets) optimistic locking (`@Version`) is used; for counters an atomic `UPDATE`; for rules on sets of rows an advisory lock.

**Why `READ COMMITTED` works.** In PostgreSQL a `SELECT … FOR UPDATE` that finds the row locked waits; when the lock is released, it re-reads the most recent committed version. Whoever obtains the lock sees the balance updated by the previous transaction.

**A trap in the ordering.** `java.util.UUID.compareTo` compares the bits as signed `long`s, so it orders differently from PostgreSQL. This is not a problem as long as the order is always decided in Java by the same comparator. It would be if one path ordered in Java and another with `ORDER BY` in SQL.

## Alternatives considered

| Alternative | Reason for rejection |
|---|---|
| Optimistic locking with retries | Suitable when conflicts are rare. On a heavily used account almost every concurrent transaction fails and starts again, wasting work and making latency unpredictable. |
| `SERIALIZABLE` with retries | The database detects conflicts by itself, including those that are hard to foresee. But every transaction must be repeatable from the start, and the number of retries under contention is hard to predict. It remains the alternative worth knowing. |
| Conditional `UPDATE` only (`… SET balance = balance - :x WHERE balance - :x >= min`) | Valid for the balance, but the entry's sequence number and resulting balance still require serialisation. |
| Application locks (`synchronized`, `ReentrantLock`) | They only work inside one process: with two instances they protect nothing. |
| Distributed lock (Redis) | One more component, not transactional with the database. |
| A single writer per account (queue per account) | Eliminates lock contention, but requires routing infrastructure and makes the transfer asynchronous. |
| Load the entity first and then lock it (`refresh` with a lock) | Works, but the `refresh` is easy to forget; projections make the mistake impossible by construction. |

## Consequences

**Positive**

- Correctness that is simple to reason about: one account, one lock, one transaction at a time.
- No retries in the normal case.
- No deadlocks by construction, as long as the protocol is respected.

**Negative**

- Operations on the same account are serialised: the capacity of a heavily used account is limited by the duration of the transaction. Waiting requests occupy connections of the shared pool ([DI-23](../DESIGN_ISSUES.md#di-23--pool-contention-and-concurrency-limits)).
- Transactions must stay short: no slow operation between the lock and the commit.
- The protocol is a discipline of the code: a new path that locks accounts without going through the ordering component, or that loads entities before the lock, can reintroduce the problems.

## Verification

- Concurrency tests on real PostgreSQL with forced interleaving: RC-01, RC-02, RC-03, RC-06, with a final reconciliation.
- RC-03 extended: after the preliminary reads the persistence context contains no `Account`.
- Timeout test: lock held by the test beyond the limit → `ACCOUNT_BUSY` within the expected time.
- Lock wait metric (`bankingsim.ledger.lock.wait`) and a k6 scenario on a heavily used account (M10).
- Review: the locking queries on accounts are defined only in the account repository and used only by the ordering component.

## Implementation notes

**M1.**

- **The lock's SQL.** On PostgreSQL, Hibernate 7 translates `@Lock(PESSIMISTIC_WRITE)` into `SELECT … FOR NO KEY UPDATE OF a1_0` (observed in the SQL log). Two `FOR NO KEY UPDATE` on the same row exclude each other, so the balance gets the intended protection; unlike `FOR UPDATE`, it does not block the `FOR KEY SHARE` locks taken by the foreign-key checks when entries pointing to the account are inserted.
- **Order.** `AccountLockOrder` is the only component that decides the order (`UUID.compareTo`); `PostingService` locks the two accounts with two separate statements in that order.
- **Timeouts.** At the start of every posting transaction `TransactionLimits` runs `set_config('lock_timeout', '3000ms', true)` and `set_config('statement_timeout', '5000ms', true)`, that is `SET LOCAL`. A lock not obtained within 3 s produces SQLState `55P03`, translated into `ACCOUNT_BUSY`; a statement over 5 s produces `57014`, translated into `SERVICE_UNAVAILABLE`. Both roll back the whole transaction. Verified by `LedgerConcurrencyIT` (wait measured between 2.9 and 5 s, no change).
- **Not adopted.** The JPA lock timeout hint (depends on the dialect, less visible); the `@Transactional` timeout, which Spring applies to individual JDBC statements; `transaction_timeout` (PostgreSQL 17+), which on expiry terminates the whole session, that is a pool connection. It follows that the **total duration** of the transaction is not enforced by a single database setting, but bounded by `lock_timeout` for each lock and by `statement_timeout` for each statement: this is a deviation from [architecture §10.3](../SOFTWARE_ARCHITECTURE.md#103-timeouts), kept open in [DI-05](../DESIGN_ISSUES.md).
- **Deadlocks.** With ordered locking none were observed (25 pairs of crossed transfers in parallel, plus the forced order). If one happened, `PostingService` retries once, only when the transaction is its own, and logs an error.
- **Proof that the lock is needed.** Replacing the locking query with a plain read, 3 of the 5 tests in `LedgerConcurrencyIT` fail: concurrent entries read the same sequence number and collide on the uniqueness of `(account_id, account_seq)`.

## Revisions

- **Phase 0** — Added the rule of scalar reads before the lock (DI-04) and the link with the hierarchy of timeouts (DI-05). See the [design issue register](../DESIGN_ISSUES.md).
