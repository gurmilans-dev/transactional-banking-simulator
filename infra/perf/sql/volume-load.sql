-- Volume loader (M10, FR-SI-03, DI-31): millions of coherent ledger entries in the load-test database,
-- for the execution plans of the statement and of the analytics (NFR-P1, NFR-P2, DI-30).
--
--   docker exec -i bankingsim-perf-perf-db-1 psql -U postgres -d bankingsim -v ON_ERROR_STOP=1 \
--       -v transfers=2500000 -v batch=250000 < infra/perf/sql/volume-load.sql
--
-- A path different from the application's (implementation plan M8, risks): set-based SQL instead of one
-- posting at a time, which would take hours. It writes what the posting path writes for a transfer
-- (transfer, two entries, the two accounts) plus the analytics row of each customer entry, and nothing
-- else: no outbox event, no audit entry, no idempotency key. Every constraint stays on, the deferred
-- trigger INV-01 included, and its cost is measured: it runs at each COMMIT.
--
-- Refuses to start (DI-31) on a database without the mark, and while a backend of the application is connected:
-- it reserves entry identifiers and account sequences that a running application would also use.
--
-- The data, deterministic (same input, same rows):
--   - 1 000 customer accounts "vol-0001…1000" and one "vol-whale", each funded from WORLD;
--   - the whale first makes 20 payments (old debits), then receives 80% of all transfers: millions of
--     credits and a handful of debits, the skewed distribution of DI-30;
--   - the other 20% are payments between the 1 000 accounts;
--   - amounts from 0,01 to 50,00 €, one transfer every few seconds over the last two years.
-- The accounts belong to synthetic owners (identifiers derived from the name, no user rows): they are
-- read by SQL only, never through the API.

\set ON_ERROR_STOP on
\timing on

SELECT set_config('volume.transfers', :'transfers', false), set_config('volume.batch', :'batch', false);

DO $$
BEGIN
    IF coalesce(current_setting('bankingsim.environment', true), '') <> 'perf' THEN
        RAISE EXCEPTION 'Refusing to load: this database is not marked as a performance database (DI-31).';
    END IF;
    IF EXISTS (SELECT 1 FROM pg_stat_activity
               WHERE datname = current_database() AND application_name = 'bankingsim-backend') THEN
        RAISE EXCEPTION 'Refusing to load: a backend of the application is connected to this database. Stop it first (DI-31).';
    END IF;
    IF EXISTS (SELECT 1 FROM ledger.account WHERE display_name = 'vol-whale') THEN
        RAISE EXCEPTION 'Refusing to load: the volume is already there. Recreate the database to load again.';
    END IF;
END $$;

-- Accounts: deterministic identifiers, numbers FB99… (format of the schema; not reachable by the API,
-- whose numbers carry check digits).
INSERT INTO ledger.account (id, account_number, type, owner_user_id, product, display_name, currency,
                            accepts_customer_transfers, balance_minor, min_balance_minor, entry_seq, status, opened_at)
SELECT md5('vol-account-' || n)::uuid, 'FB99' || lpad(n::text, 12, '0'), 'CUSTOMER',
       md5('vol-owner-' || n)::uuid, 'CHECKING', CASE WHEN n = 0 THEN 'vol-whale' ELSE 'vol-' || lpad(n::text, 4, '0') END,
       'EUR', true, 0, 0, 0, 'ACTIVE', now() - interval '2 years 1 day'
FROM generate_series(0, 1000) AS n;

CREATE TEMPORARY TABLE vol_account AS
SELECT n, md5('vol-account-' || n)::uuid AS id, md5('vol-owner-' || n)::uuid AS owner
FROM generate_series(0, 1000) AS n;
CREATE UNIQUE INDEX ON vol_account (n);
ANALYZE vol_account;

-- One batch: transfers numbered [lo, hi). Number -1000…-1 are the deposits, 0…19 the whale's old
-- payments, the rest the traffic. Everything derives from the number.
CREATE PROCEDURE pg_temp.load_batch(lo bigint, hi bigint, total bigint)
LANGUAGE plpgsql AS $proc$
DECLARE
    first_id bigint;
    t0 timestamptz := clock_timestamp();
    t1 timestamptz;
BEGIN
    CREATE TEMPORARY TABLE IF NOT EXISTS vol_batch (
        n bigint, id uuid, src uuid, dst uuid, amount bigint, posted_at timestamptz, kind text) ON COMMIT DELETE ROWS;

    INSERT INTO vol_batch
    SELECT g.n, md5('vol-transfer-' || g.n)::uuid,
           CASE WHEN g.n < 0 THEN '00000000-0000-7000-8000-000000000001'::uuid      -- deposit from WORLD
                WHEN g.n < 20 THEN w.id                                             -- the whale pays
                ELSE p.id END,
           CASE WHEN g.n < 0 THEN d.id
                WHEN g.n < 20 OR g.n % 5 = 0 THEN r.id                             -- 20%: between accounts
                ELSE w.id END,                                                      -- 80%: to the whale
           CASE WHEN g.n < 0 THEN 50000000 ELSE 1 + abs(hashint8(g.n)::bigint) % 5000 END,
           now() - interval '2 years' + (g.n + 1001) * (interval '2 years' / (total + 2000)),
           CASE WHEN g.n < 0 THEN 'DEPOSIT' ELSE 'TRANSFER' END
    FROM generate_series(lo, hi - 1) AS g(n)
    JOIN vol_account w ON w.n = 0
    LEFT JOIN vol_account d ON d.n = -g.n - 1                         -- deposits: -1 funds account 0, -1001 account 1000
    LEFT JOIN vol_account p ON p.n = 1 + abs(hashint8(g.n * 7 + 1)::bigint) % 1000
    -- Another account than p: p's index shifted by 1…999.
    LEFT JOIN vol_account r ON r.n = 1 + (abs(hashint8(g.n * 7 + 1)::bigint) % 1000 + 1 + abs(hashint8(g.n * 13 + 5)::bigint) % 999) % 1000;

    INSERT INTO ledger.transfer (id, type, source_account_id, destination_account_id, amount_minor, currency,
                                 description, category, channel, initiated_by_user_id, posted_at)
    SELECT b.id, b.kind, b.src, b.dst, b.amount, 'EUR',
           CASE WHEN b.kind = 'DEPOSIT' THEN 'Fondi del volume' ELSE 'Volume ' || b.n END,
           CASE WHEN b.kind = 'DEPOSIT' THEN NULL
                ELSE (ARRAY['GROCERIES','DINING','TRANSPORT','SHOPPING','LEISURE','UTILITIES','HEALTH','OTHER'])[1 + b.n % 8] END,
           'SIMULATOR', NULL, b.posted_at
    FROM vol_batch b;

    -- The entry identifiers come from the application's sequence, a block reserved for this batch.
    first_id := nextval('ledger.ledger_entry_id_seq');
    PERFORM setval('ledger.ledger_entry_id_seq', first_id + 2 * (hi - lo) + 100);

    WITH sides AS (
        SELECT b.n, b.id AS transfer_id, b.src AS account_id, 'DEBIT' AS direction, -b.amount AS delta, b.amount, b.posted_at
        FROM vol_batch b
        UNION ALL
        SELECT b.n, b.id, b.dst, 'CREDIT', b.amount, b.amount, b.posted_at
        FROM vol_batch b
    ), numbered AS (
        SELECT s.*, a.entry_seq + row_number() OVER w AS account_seq,
               a.balance_minor + sum(s.delta) OVER (w ROWS UNBOUNDED PRECEDING) AS balance_after,
               row_number() OVER (ORDER BY s.n, s.direction DESC) AS k
        FROM sides s
        JOIN ledger.account a ON a.id = s.account_id
        WINDOW w AS (PARTITION BY s.account_id ORDER BY s.n)
    )
    INSERT INTO ledger.ledger_entry (id, transfer_id, account_id, account_seq, direction, amount_minor, currency,
                                     balance_after_minor, posted_at)
    SELECT first_id + 50 + k, transfer_id, account_id, account_seq, direction, amount, 'EUR', balance_after, posted_at
    FROM numbered;

    UPDATE ledger.account a
    SET balance_minor = a.balance_minor + t.delta, entry_seq = a.entry_seq + t.entries
    FROM (SELECT account_id, sum(CASE direction WHEN 'CREDIT' THEN amount_minor ELSE -amount_minor END) AS delta,
                 count(*) AS entries
          FROM ledger.ledger_entry
          WHERE id > first_id + 50 AND id <= first_id + 50 + 2 * (hi - lo)
          GROUP BY account_id) t
    WHERE a.id = t.account_id;

    -- The analytics row of each customer entry, as MovementProjector writes it.
    INSERT INTO analytics.movement (entry_id, user_id, account_id, transfer_id, direction, amount_minor, currency,
                                    category, internal, booked_at, booked_on)
    SELECT e.id, a.owner_user_id, e.account_id, e.transfer_id, e.direction, e.amount_minor, 'EUR', t.category,
           a.owner_user_id IS NOT DISTINCT FROM cp.owner_user_id, e.posted_at, (e.posted_at AT TIME ZONE 'Europe/Rome')::date
    FROM ledger.ledger_entry e
    JOIN ledger.transfer t ON t.id = e.transfer_id
    JOIN ledger.account a ON a.id = e.account_id AND a.type = 'CUSTOMER'
    JOIN ledger.account cp ON cp.id = CASE e.direction WHEN 'DEBIT' THEN t.destination_account_id ELSE t.source_account_id END
    WHERE e.id > first_id + 50 AND e.id <= first_id + 50 + 2 * (hi - lo);

    t1 := clock_timestamp();
    COMMIT;   -- the deferred trigger checks every transfer of the batch here
    RAISE NOTICE 'batch [%, %): % transfers, inserts % ms, commit with the INV-01 trigger % ms', lo, hi, hi - lo,
        round(extract(epoch FROM t1 - t0) * 1000), round(extract(epoch FROM clock_timestamp() - t1) * 1000);
END;
$proc$;

-- Deposits first (one batch), then the traffic in batches.
CALL pg_temp.load_batch(-1001, 0, current_setting('volume.transfers')::bigint);

DO $$
DECLARE
    total bigint := current_setting('volume.transfers')::bigint;
    size bigint := current_setting('volume.batch')::bigint;
    lo bigint := 0;
BEGIN
    -- The procedure commits each batch: allowed because this DO block runs at the top level.
    WHILE lo < total LOOP
        CALL pg_temp.load_batch(lo, least(lo + size, total), total);
        lo := lo + size;
    END LOOP;
END $$;

ANALYZE ledger.transfer, ledger.ledger_entry, ledger.account, analytics.movement;

SELECT count(*) AS transfers FROM ledger.transfer;
SELECT count(*) AS entries FROM ledger.ledger_entry;
SELECT direction, count(*) FROM ledger.ledger_entry e JOIN ledger.account a ON a.id = e.account_id
WHERE a.display_name = 'vol-whale' GROUP BY direction;
