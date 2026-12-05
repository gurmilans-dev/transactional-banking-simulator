# ADR-0003 — Append-only double-entry ledger with materialised balances

- **Status:** Accepted
- **Date:** November 2026
- **Revision:** after the independent review of Phase 0 (see "Revisions")

## Context

The most important requirement of the product is that simulated money is never created or destroyed, and that this can be proved. Also needed:

- a reliable, unmodifiable history of movements;
- a balance that can be read quickly, even with long histories;
- a way to correct errors without erasing the trail.

Without an explicit model, a deposit would become `UPDATE balance = balance + 1000`: no invariant would make it possible to notice an error.

There is then a second question: **who guarantees the invariants**. If only the application code guarantees them, a defect in a write path (reversal, seed, simulator) can commit wrong data that respects every declared constraint, and the reconciliation notices only hours later.

## Decision

1. **Double entry.** Every transfer generates exactly two entries of equal amount: a debit on the payer and a credit on the payee.
2. **System accounts.** Money enters and leaves only through system accounts (`WORLD`, counterparties), which can go negative. It follows that, for each currency, the sum of all balances is zero. `WORLD` cannot be the payee of a transfer ordered by a customer.
3. **Append-only.** Transfers and entries are never modified or deleted. An error is corrected with a reversal: a new, equal and opposite transfer.
4. **Materialised balance.** The current balance sits on the account row and is updated in the same transaction as the entries. Every entry carries the sequence number within the account and the resulting balance.
5. **The database guarantees the structure**, independently of the code:
   - composite foreign keys from `transfer` and `ledger_entry` to `account (id, currency)`, so the currency of transfer, entries and accounts always matches;
   - a *constraint trigger* `transfer_balanced`, `DEFERRABLE INITIALLY DEFERRED`, which at commit verifies that every transfer has exactly one debit on the payer and one credit on the payee, with the transfer's amount and currency;
   - uniqueness of `(transfer_id, direction)` and `(account_id, account_seq)`;
   - privileges: append-only on `transfer` and `ledger_entry`; on `account`, only balance, sequence number, status and closure can be modified.
6. **The application service remains responsible** for the materialised balance, gap-free sequence numbers and the chain of balances: these invariants depend on the account's history and cannot be expressed as a constraint without expensive triggers on every entry.
7. **The reconciliation detects** discrepancies in the materialised balance, the chain of balances and the global sum, and re-checks the structure as a second line of defence. If it fails: outcome `FAILED` with a list of the discrepancies, a metric and an audit record; no automatic correction; the operator blocks the accounts involved; a materialised balance is recomputed from the entries with a documented procedure; an error in the entries is corrected with new movements.

The transfer has no "pending" state: if it exists, it happened. The full table of who guarantees each invariant is in the [domain model](../DOMAIN_MODEL.md#7-domain-invariants).

## Alternatives considered

| Alternative | Reason for rejection |
|---|---|
| Balance column plus a single-entry movements table | No global invariant: a lost or duplicated movement goes unnoticed. |
| Balance computed with `SUM` on every read | Correct by construction, but the cost grows with the history, and the funds check would have to be done on an aggregate that changes underfoot. |
| Periodic balances (snapshots) plus the sum of later entries | Reduces the cost of the sum, but adds a consolidation mechanism. A possible evolution if the materialised balance had to go. |
| Event sourcing with full CQRS | The ledger is already an append-only log of events; rebuilding every state from the events would add infrastructure without a requirement asking for it. |
| Transfers with a status (`PENDING`, `COMPLETED`, `FAILED`) | Mixes intentions and facts in the same table. Future operations, or operations awaiting approval, will be separate entities that produce a transfer when they happen. |
| Structure guaranteed only by the code and the reconciliation | No cost, but a defect is found late, after notifications and analytics have spread it. Contradicts the rule "an invariant that can be expressed in the database is expressed in the database". |
| Composite foreign keys on the amount as well (`transfer (id, amount_minor, currency)`) | They cover amount and currency, but not "exactly two entries" or "the right account for each direction", and they need one more unique index on a high-volume table. The trigger covers everything with a single check. |
| Trigger on every entry that also verifies the chain of balances | Would move INV-03 and INV-05 into the database as well, but with a cost on every write and important domain logic hidden in PL/pgSQL. |

## Consequences

**Positive**

- The structural invariants hold even if the code is defective: an unbalanced write never reaches the commit.
- Balance reads at constant cost; statement with running balance without computation.
- Immutable history, traceable corrections.
- Because the check is deferred to the commit, the order of the `INSERT`s inside the transaction does not matter.

**Negative**

- Two representations of the same fact (balance and entries) can diverge because of a defect in the service. This is accepted in exchange for the reconciliation, which detects it.
- Every transfer writes many rows: transfer, two entries, two accounts, audit, event, deliveries, idempotency. The trigger adds one query at commit; the cost is measured in M10.
- Part of the rules lives in PL/pgSQL, less visible to someone who reads only Java. Countermeasure: documentation in the domain model and dedicated tests.
- A trigger violation shows up as an error at commit, so far from the point in the code that caused it. This is acceptable, because it always indicates a defect in the service and never a user error.
- The entries of an account are serialised: a heavily used account (for example a counterparty receiving many payments, or `WORLD` during many deposits) is a bottleneck. Possible countermeasures, such as several sub-accounts for a counterparty, are evaluated only after the M10 measurements.

## Verification

- With the application user and a real commit: a transfer without a credit, a credit with a different amount, a debit on an account other than the payer, a currency different from that of an account. All rejected.
- Reconciliation run at the end of every concurrency test and as a scheduled job.
- A test that introduces a balance discrepancy on purpose and verifies that the reconciliation finds it.
- Tests on table and column privileges.

## Implementation notes

**M1.**

- **Order of the `INSERT`s.** `LedgerEntry` has a `@ManyToOne` association to `Transfer`, so Hibernate always inserts the transfer first: the non-deferred foreign key from `ledger_entry` to `transfer` is never violated. Observed in the SQL log: `insert into ledger.transfer`, then two `insert into ledger.ledger_entry`, then the two `update ledger.account`.
- **Trigger.** `transfer_balanced` is a *constraint trigger* `DEFERRABLE INITIALLY DEFERRED` (migration `V2__ledger.sql`). A wrong pair makes the `COMMIT` fail with SQLState `23514` (`check_violation`) and the message `transfer … is not balanced (entries: …, debit ok: …, credit ok: …)`. Verified by `LedgerConstraintsIT` with the application user: without a credit, with a credit of a different amount, with the debit on another account, every `INSERT` succeeds and the `COMMIT` fails.
- **Translation.** A trigger violation indicates a defect in the engine: it reaches the global handler as a non-application exception and becomes `500 INTERNAL_ERROR`, logged with the request identifier.
- **Second line of defence.** Without the lock on the accounts (mutation test), concurrent entries collide on the uniqueness of `(account_id, account_seq)`: the database prevents the commit of a corrupted chain.

## Revisions

- **Phase 0** — Added the database guarantees (composite foreign keys, deferred trigger, column privileges), the split of responsibilities between database, service and reconciliation, and the operational response to a failed reconciliation (DI-01, DI-02, DI-03). See the [design issue register](../DESIGN_ISSUES.md).
