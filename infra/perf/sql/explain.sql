-- Execution plans of the statement and of the analytics on the volume (NFR-P1, NFR-P2, DI-30), after
-- sql/volume-load.sql. The queries are the application's (LedgerReadQueries.movements,
-- ReportQueries.spending and .cashflow), with literal values: custom plans, as PostgreSQL makes for
-- the first executions of a prepared statement (the generic plan after five is a limit of this test).
--
--   docker exec -i bankingsim-perf-perf-db-1 psql -U postgres -d bankingsim < infra/perf/sql/explain.sql
--
-- Accounts: "vol-whale" (millions of credits, 20 old debits: the skewed case) and "vol-0001" (ordinary).

\set QUIET on
\pset pager off
SELECT md5('vol-account-0')::uuid AS whale, md5('vol-owner-0')::uuid AS whale_owner,
       md5('vol-account-1')::uuid AS ordinary, md5('vol-owner-1')::uuid AS ordinary_owner \gset
SELECT entry_seq AS whale_seq FROM ledger.account WHERE id = :'whale' \gset
SELECT min(posted_at) AS first_day FROM ledger.ledger_entry WHERE account_id = :'whale' \gset
SELECT to_char(date_trunc('month', now() AT TIME ZONE 'Europe/Rome'), 'YYYY-MM-DD') AS month_start \gset
\set QUIET off

\echo '=== 1. Whale, unfiltered, first page'
EXPLAIN (ANALYZE, BUFFERS, COSTS OFF, SUMMARY ON)
SELECT e.account_seq, e.transfer_id, t.type, e.direction, e.amount_minor, e.currency,
       e.balance_after_minor, t.description, t.category, e.posted_at,
       cp.account_number AS cp_number, cp.display_name AS cp_name, cp.owner_user_id AS cp_owner
FROM ledger.ledger_entry e
JOIN ledger.transfer t ON t.id = e.transfer_id
JOIN ledger.account cp ON cp.id = CASE WHEN e.direction = 'DEBIT' THEN t.destination_account_id ELSE t.source_account_id END
WHERE e.account_id = :'whale' AND e.account_seq < 9223372036854775807
ORDER BY e.account_seq DESC LIMIT 21;

\echo '=== 2. Whale, unfiltered, a page in the middle (cursor at half the history)'
EXPLAIN (ANALYZE, BUFFERS, COSTS OFF, SUMMARY ON)
SELECT e.account_seq, e.transfer_id, t.type, e.direction, e.amount_minor, e.currency,
       e.balance_after_minor, t.description, t.category, e.posted_at,
       cp.account_number AS cp_number, cp.display_name AS cp_name, cp.owner_user_id AS cp_owner
FROM ledger.ledger_entry e
JOIN ledger.transfer t ON t.id = e.transfer_id
JOIN ledger.account cp ON cp.id = CASE WHEN e.direction = 'DEBIT' THEN t.destination_account_id ELSE t.source_account_id END
WHERE e.account_id = :'whale' AND e.account_seq < :whale_seq / 2
ORDER BY e.account_seq DESC LIMIT 21;

\echo '=== 3. Whale, unfiltered, the oldest page'
EXPLAIN (ANALYZE, BUFFERS, COSTS OFF, SUMMARY ON)
SELECT e.account_seq, e.transfer_id, t.type, e.direction, e.amount_minor, e.currency,
       e.balance_after_minor, t.description, t.category, e.posted_at,
       cp.account_number AS cp_number, cp.display_name AS cp_name, cp.owner_user_id AS cp_owner
FROM ledger.ledger_entry e
JOIN ledger.transfer t ON t.id = e.transfer_id
JOIN ledger.account cp ON cp.id = CASE WHEN e.direction = 'DEBIT' THEN t.destination_account_id ELSE t.source_account_id END
WHERE e.account_id = :'whale' AND e.account_seq < 30
ORDER BY e.account_seq DESC LIMIT 21;

\echo '=== 4. Whale, rare filter: direction = DEBIT (20 old debits under millions of credits)'
EXPLAIN (ANALYZE, BUFFERS, COSTS OFF, SUMMARY ON)
SELECT e.account_seq, e.transfer_id, t.type, e.direction, e.amount_minor, e.currency,
       e.balance_after_minor, t.description, t.category, e.posted_at,
       cp.account_number AS cp_number, cp.display_name AS cp_name, cp.owner_user_id AS cp_owner
FROM ledger.ledger_entry e
JOIN ledger.transfer t ON t.id = e.transfer_id
JOIN ledger.account cp ON cp.id = CASE WHEN e.direction = 'DEBIT' THEN t.destination_account_id ELSE t.source_account_id END
WHERE e.account_id = :'whale' AND e.account_seq < 9223372036854775807 AND e.direction = 'DEBIT'
ORDER BY e.account_seq DESC LIMIT 21;

\echo '=== 5. Whale, common filter: direction = CREDIT'
EXPLAIN (ANALYZE, BUFFERS, COSTS OFF, SUMMARY ON)
SELECT e.account_seq, e.transfer_id, t.type, e.direction, e.amount_minor, e.currency,
       e.balance_after_minor, t.description, t.category, e.posted_at,
       cp.account_number AS cp_number, cp.display_name AS cp_name, cp.owner_user_id AS cp_owner
FROM ledger.ledger_entry e
JOIN ledger.transfer t ON t.id = e.transfer_id
JOIN ledger.account cp ON cp.id = CASE WHEN e.direction = 'DEBIT' THEN t.destination_account_id ELSE t.source_account_id END
WHERE e.account_id = :'whale' AND e.account_seq < 9223372036854775807 AND e.direction = 'CREDIT'
ORDER BY e.account_seq DESC LIMIT 21;

\echo '=== 6. Whale, remote period: the first week of the history'
EXPLAIN (ANALYZE, BUFFERS, COSTS OFF, SUMMARY ON)
SELECT e.account_seq, e.transfer_id, t.type, e.direction, e.amount_minor, e.currency,
       e.balance_after_minor, t.description, t.category, e.posted_at,
       cp.account_number AS cp_number, cp.display_name AS cp_name, cp.owner_user_id AS cp_owner
FROM ledger.ledger_entry e
JOIN ledger.transfer t ON t.id = e.transfer_id
JOIN ledger.account cp ON cp.id = CASE WHEN e.direction = 'DEBIT' THEN t.destination_account_id ELSE t.source_account_id END
WHERE e.account_id = :'whale' AND e.account_seq < 9223372036854775807
  AND e.posted_at >= :'first_day'::timestamptz AND e.posted_at < :'first_day'::timestamptz + interval '7 days'
ORDER BY e.account_seq DESC LIMIT 21;

\echo '=== 7. Whale, empty period: a week before the account existed'
EXPLAIN (ANALYZE, BUFFERS, COSTS OFF, SUMMARY ON)
SELECT e.account_seq, e.transfer_id, t.type, e.direction, e.amount_minor, e.currency,
       e.balance_after_minor, t.description, t.category, e.posted_at,
       cp.account_number AS cp_number, cp.display_name AS cp_name, cp.owner_user_id AS cp_owner
FROM ledger.ledger_entry e
JOIN ledger.transfer t ON t.id = e.transfer_id
JOIN ledger.account cp ON cp.id = CASE WHEN e.direction = 'DEBIT' THEN t.destination_account_id ELSE t.source_account_id END
WHERE e.account_id = :'whale' AND e.account_seq < 9223372036854775807
  AND e.posted_at >= :'first_day'::timestamptz - interval '30 days' AND e.posted_at < :'first_day'::timestamptz - interval '23 days'
ORDER BY e.account_seq DESC LIMIT 21;

\echo '=== 8. Ordinary account, rare filter: direction = CREDIT'
EXPLAIN (ANALYZE, BUFFERS, COSTS OFF, SUMMARY ON)
SELECT e.account_seq, e.transfer_id, t.type, e.direction, e.amount_minor, e.currency,
       e.balance_after_minor, t.description, t.category, e.posted_at,
       cp.account_number AS cp_number, cp.display_name AS cp_name, cp.owner_user_id AS cp_owner
FROM ledger.ledger_entry e
JOIN ledger.transfer t ON t.id = e.transfer_id
JOIN ledger.account cp ON cp.id = CASE WHEN e.direction = 'DEBIT' THEN t.destination_account_id ELSE t.source_account_id END
WHERE e.account_id = :'ordinary' AND e.account_seq < 9223372036854775807 AND e.direction = 'CREDIT'
ORDER BY e.account_seq DESC LIMIT 21;

\echo '=== 9. Analytics, spending of the month, whale owner (tens of thousands of credits, no debit)'
EXPLAIN (ANALYZE, BUFFERS, COSTS OFF, SUMMARY ON)
SELECT coalesce(category, 'OTHER') AS category, sum(amount_minor) AS total, count(*) AS movements
FROM analytics.movement
WHERE user_id = :'whale_owner' AND currency = 'EUR' AND direction = 'DEBIT' AND NOT internal
  AND booked_on >= :'month_start'::date AND booked_on < :'month_start'::date + interval '1 month'
  AND (CAST(NULL AS uuid) IS NULL OR account_id = NULL)
GROUP BY coalesce(category, 'OTHER')
ORDER BY total DESC, category;

\echo '=== 10. Analytics, cash flow of six months, whale owner'
EXPLAIN (ANALYZE, BUFFERS, COSTS OFF, SUMMARY ON)
SELECT date_trunc('month', booked_on)::date AS month,
       coalesce(sum(amount_minor) FILTER (WHERE direction = 'CREDIT'), 0) AS inflow,
       coalesce(sum(amount_minor) FILTER (WHERE direction = 'DEBIT'), 0) AS outflow
FROM analytics.movement
WHERE user_id = :'whale_owner' AND currency = 'EUR' AND NOT internal
  AND booked_on >= :'month_start'::date - interval '5 months' AND booked_on < :'month_start'::date + interval '1 month'
GROUP BY 1 ORDER BY 1;

\echo '=== 11. Analytics, spending of the month, ordinary owner'
EXPLAIN (ANALYZE, BUFFERS, COSTS OFF, SUMMARY ON)
SELECT coalesce(category, 'OTHER') AS category, sum(amount_minor) AS total, count(*) AS movements
FROM analytics.movement
WHERE user_id = :'ordinary_owner' AND currency = 'EUR' AND direction = 'DEBIT' AND NOT internal
  AND booked_on >= :'month_start'::date AND booked_on < :'month_start'::date + interval '1 month'
  AND (CAST(NULL AS uuid) IS NULL OR account_id = NULL)
GROUP BY coalesce(category, 'OTHER')
ORDER BY total DESC, category;

\echo '=== 12. Analytics, cash flow of six months, ordinary owner'
EXPLAIN (ANALYZE, BUFFERS, COSTS OFF, SUMMARY ON)
SELECT date_trunc('month', booked_on)::date AS month,
       coalesce(sum(amount_minor) FILTER (WHERE direction = 'CREDIT'), 0) AS inflow,
       coalesce(sum(amount_minor) FILTER (WHERE direction = 'DEBIT'), 0) AS outflow
FROM analytics.movement
WHERE user_id = :'ordinary_owner' AND currency = 'EUR' AND NOT internal
  AND booked_on >= :'month_start'::date - interval '5 months' AND booked_on < :'month_start'::date + interval '1 month'
GROUP BY 1 ORDER BY 1;
