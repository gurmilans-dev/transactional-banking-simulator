-- Accounting invariants after a load test (M10). Read-only, in one REPEATABLE READ snapshot, so that
-- every query sees the same state. Run against the load-test database only:
--
--   docker exec -i bankingsim-perf-perf-db-1 psql -U postgres -d bankingsim -v ON_ERROR_STOP=1 < infra/perf/sql/invariants.sql
--
-- First table: every "violations" must be 0. The first five checks are the reconciliation of the
-- ledger (domain model §7.2, ReconciliationQueries), the others are specific to the benchmarks.
-- Second table: totals, to compare with the counts reported by k6.

\pset footer off
BEGIN ISOLATION LEVEL REPEATABLE READ READ ONLY;

SELECT check_name, violations FROM (
    SELECT 1 AS n, 'INV-03 balance = signed sum of its entries' AS check_name, count(*) AS violations
    FROM (SELECT a.id
          FROM ledger.account a
          LEFT JOIN ledger.ledger_entry e ON e.account_id = a.id
          GROUP BY a.id, a.balance_minor
          HAVING a.balance_minor
                 <> coalesce(sum(CASE e.direction WHEN 'CREDIT' THEN e.amount_minor ELSE -e.amount_minor END), 0)) x
    UNION ALL
    SELECT 2, 'INV-05 account seq and balance = its last entry', count(*)
    FROM ledger.account a
    LEFT JOIN LATERAL (SELECT e.account_seq, e.balance_after_minor FROM ledger.ledger_entry e
                       WHERE e.account_id = a.id ORDER BY e.account_seq DESC LIMIT 1) last ON true
    WHERE a.entry_seq <> coalesce(last.account_seq, 0) OR a.balance_minor <> coalesce(last.balance_after_minor, 0)
    UNION ALL
    SELECT 3, 'INV-05 entries 1, 2, 3... and running balance', count(*)
    FROM (SELECT e.account_seq, e.balance_after_minor,
                 lag(e.account_seq, 1, 0::bigint) OVER w AS previous_seq,
                 lag(e.balance_after_minor, 1, 0::bigint) OVER w AS previous_balance,
                 CASE e.direction WHEN 'CREDIT' THEN e.amount_minor ELSE -e.amount_minor END AS delta
          FROM ledger.ledger_entry e
          WINDOW w AS (PARTITION BY e.account_id ORDER BY e.account_seq)) chain
    WHERE chain.account_seq <> chain.previous_seq + 1
       OR chain.balance_after_minor <> chain.previous_balance + chain.delta
    UNION ALL
    SELECT 4, 'INV-01 one DEBIT and one CREDIT per transfer', count(*)
    FROM (SELECT t.id
          FROM ledger.transfer t
          LEFT JOIN ledger.ledger_entry e ON e.transfer_id = t.id
          GROUP BY t.id
          HAVING count(e.id) <> 2
              OR count(*) FILTER (WHERE e.direction = 'DEBIT' AND e.account_id = t.source_account_id
                                  AND e.amount_minor = t.amount_minor AND e.currency = t.currency) <> 1
              OR count(*) FILTER (WHERE e.direction = 'CREDIT' AND e.account_id = t.destination_account_id
                                  AND e.amount_minor = t.amount_minor AND e.currency = t.currency) <> 1) x
    UNION ALL
    SELECT 5, 'INV-02 balances of a currency sum to zero', count(*)
    FROM (SELECT currency FROM ledger.account GROUP BY currency HAVING sum(balance_minor) <> 0) x
    UNION ALL
    SELECT 6, 'INV-04 customer account below its minimum balance', count(*)
    FROM ledger.account
    WHERE type = 'CUSTOMER' AND balance_minor < min_balance_minor
    UNION ALL
    SELECT 7, 'Total DEBIT = total CREDIT', count(*)
    FROM (SELECT 1 FROM ledger.ledger_entry
          HAVING sum(amount_minor) FILTER (WHERE direction = 'DEBIT')
                 <> sum(amount_minor) FILTER (WHERE direction = 'CREDIT')) x
    UNION ALL
    -- Every web transfer was created by exactly one idempotency key...
    SELECT 8, 'Web transfer without an idempotency key', count(*)
    FROM ledger.transfer t
    WHERE t.channel = 'WEB' AND t.type = 'TRANSFER'
      AND NOT EXISTS (SELECT 1 FROM platform.idempotency_record r WHERE r.resource_id = t.id)
    UNION ALL
    -- ...and no transfer is claimed by two keys.
    SELECT 9, 'Transfer claimed by two idempotency keys', count(*)
    FROM (SELECT resource_id FROM platform.idempotency_record
          WHERE resource_id IS NOT NULL GROUP BY resource_id HAVING count(*) > 1) x
    UNION ALL
    -- Scenario D sends the same key many times: its description carries the key, so a duplicate
    -- execution would show up as two transfers with the same description.
    SELECT 10, 'Scenario D: more than one transfer for one key', count(*)
    FROM (SELECT description FROM ledger.transfer
          WHERE description LIKE 'k6 D-same %' OR description LIKE 'k6 D-reused %'
          GROUP BY description HAVING count(*) > 1) x
    UNION ALL
    SELECT 11, 'Outbox: deliveries put aside (DEAD)', count(*)
    FROM platform.outbox_delivery WHERE status = 'DEAD'
    UNION ALL
    SELECT 12, 'Analytics: customer entry missing from the projection', count(*)
    FROM ledger.ledger_entry e
    JOIN ledger.account a ON a.id = e.account_id AND a.type = 'CUSTOMER'
    WHERE NOT EXISTS (SELECT 1 FROM analytics.movement m WHERE m.entry_id = e.id)
) checks
ORDER BY n;

SELECT 'transfers' AS total, count(*)::text AS value FROM ledger.transfer
UNION ALL SELECT 'ledger entries', count(*)::text FROM ledger.ledger_entry
UNION ALL SELECT 'customer accounts', count(*)::text FROM ledger.account WHERE type = 'CUSTOMER'
UNION ALL SELECT 'lowest customer balance (EUR)', (min(balance_minor) / 100.0)::text FROM ledger.account WHERE type = 'CUSTOMER'
UNION ALL SELECT 'outbox deliveries pending', count(*)::text FROM platform.outbox_delivery WHERE status = 'PENDING'
UNION ALL SELECT 'idempotency records', count(*)::text FROM platform.idempotency_record
UNION ALL
-- "k6 <scenario> <run tag>[-<key>]": one line per scenario and run.
SELECT 'transfers ' || split_part(description, ' ', 2) || ' run ' || split_part(split_part(description, ' ', 3), '-', 1),
       count(*)::text
FROM ledger.transfer WHERE description LIKE 'k6 %'
GROUP BY split_part(description, ' ', 2), split_part(split_part(description, ' ', 3), '-', 1)
ORDER BY 1;

COMMIT;
