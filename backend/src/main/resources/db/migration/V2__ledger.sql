-- Ledger: accounts, transfers and their double-entry ledger entries (domain model §4.2, ADR-0003).
-- Every invariant the database can express is expressed here (domain model §4.5): the service
-- checks it first to give a clear error, the database is the last line of defence.

-- Accounts --------------------------------------------------------------------------------------

CREATE TABLE ledger.account (
    id                          uuid         PRIMARY KEY,
    account_number              varchar(16)  NOT NULL,
    type                        varchar(16)  NOT NULL,
    owner_user_id               uuid,
    system_code                 varchar(64),
    product                     varchar(16),
    display_name                varchar(120) NOT NULL,
    currency                    char(3)      NOT NULL,
    accepts_customer_transfers  boolean      NOT NULL,
    balance_minor               bigint       NOT NULL DEFAULT 0,
    min_balance_minor           bigint,
    entry_seq                   bigint       NOT NULL DEFAULT 0,
    status                      varchar(16)  NOT NULL,
    opened_at                   timestamptz  NOT NULL,
    closed_at                   timestamptz,

    CONSTRAINT account_number_key UNIQUE (account_number),
    CONSTRAINT account_system_code_key UNIQUE (system_code),
    -- Target of the composite foreign keys of transfer and ledger_entry: same currency everywhere.
    CONSTRAINT account_id_currency_key UNIQUE (id, currency),

    CONSTRAINT account_type_check CHECK (type IN ('CUSTOMER', 'SYSTEM')),
    CONSTRAINT account_product_check CHECK (product IN ('CHECKING', 'SAVINGS')),
    CONSTRAINT account_status_check CHECK (status IN ('ACTIVE', 'FROZEN', 'CLOSED')),
    CONSTRAINT account_currency_check CHECK (currency ~ '^[A-Z]{3}$'),
    CONSTRAINT account_number_format CHECK (account_number ~ '^FB[0-9]{14}$'),
    -- INV-12: a customer account has an owner, a product and a minimum balance, and always accepts
    -- transfers from customers; a system account has a code and no owner.
    CONSTRAINT account_shape CHECK (
        (type = 'CUSTOMER' AND owner_user_id IS NOT NULL AND product IS NOT NULL
             AND min_balance_minor IS NOT NULL AND system_code IS NULL AND accepts_customer_transfers)
        OR (type = 'SYSTEM' AND system_code IS NOT NULL AND owner_user_id IS NULL AND product IS NULL)),
    -- INV-04: never below the minimum balance (NULL: no limit, system accounts only).
    CONSTRAINT account_min_balance CHECK (min_balance_minor IS NULL OR balance_minor >= min_balance_minor),
    -- INV-09: a closed account holds no money.
    CONSTRAINT account_closed_balance CHECK (status <> 'CLOSED' OR balance_minor = 0),
    CONSTRAINT account_closed_at CHECK ((status = 'CLOSED') = (closed_at IS NOT NULL)),
    CONSTRAINT account_entry_seq_check CHECK (entry_seq >= 0)
);

-- The accounts of a user (no foreign key: the user lives in another schema, ADR-0001).
CREATE INDEX account_owner_user_id_idx ON ledger.account (owner_user_id);

-- Transfers -------------------------------------------------------------------------------------

CREATE TABLE ledger.transfer (
    id                      uuid         PRIMARY KEY,
    type                    varchar(16)  NOT NULL,
    source_account_id       uuid         NOT NULL,
    destination_account_id  uuid         NOT NULL,
    amount_minor            bigint       NOT NULL,
    currency                char(3)      NOT NULL,
    description             varchar(140),
    category                varchar(24),
    channel                 varchar(16)  NOT NULL,
    initiated_by_user_id    uuid,
    reverses_transfer_id    uuid,
    posted_at               timestamptz  NOT NULL,

    -- INV-07: both accounts in the currency of the transfer.
    CONSTRAINT transfer_source_account_fk FOREIGN KEY (source_account_id, currency)
        REFERENCES ledger.account (id, currency),
    CONSTRAINT transfer_destination_account_fk FOREIGN KEY (destination_account_id, currency)
        REFERENCES ledger.account (id, currency),
    CONSTRAINT transfer_reverses_fk FOREIGN KEY (reverses_transfer_id) REFERENCES ledger.transfer (id),

    CONSTRAINT transfer_type_check CHECK (type IN ('TRANSFER', 'DEPOSIT', 'WITHDRAWAL', 'REVERSAL')),
    CONSTRAINT transfer_channel_check CHECK (channel IN ('WEB', 'OPERATOR', 'SIMULATOR')),
    CONSTRAINT transfer_distinct_accounts CHECK (source_account_id <> destination_account_id),
    CONSTRAINT transfer_amount_positive CHECK (amount_minor > 0),
    CONSTRAINT transfer_reversal_link CHECK ((type = 'REVERSAL') = (reverses_transfer_id IS NOT NULL))
);

-- INV-10: a transfer is reversed at most once.
CREATE UNIQUE INDEX transfer_reversed_once ON ledger.transfer (reverses_transfer_id)
    WHERE reverses_transfer_id IS NOT NULL;

-- Ledger entries --------------------------------------------------------------------------------

-- Hibernate's pooled optimizer reserves 50 identifiers per call: the increment must match.
CREATE SEQUENCE ledger.ledger_entry_id_seq INCREMENT BY 50;

CREATE TABLE ledger.ledger_entry (
    id                   bigint       PRIMARY KEY,
    transfer_id          uuid         NOT NULL,
    account_id           uuid         NOT NULL,
    account_seq          bigint       NOT NULL,
    direction            varchar(6)   NOT NULL,
    amount_minor         bigint       NOT NULL,
    currency             char(3)      NOT NULL,
    balance_after_minor  bigint       NOT NULL,
    posted_at            timestamptz  NOT NULL,

    CONSTRAINT ledger_entry_transfer_fk FOREIGN KEY (transfer_id) REFERENCES ledger.transfer (id),
    CONSTRAINT ledger_entry_account_fk FOREIGN KEY (account_id, currency)
        REFERENCES ledger.account (id, currency),
    -- INV-05: the total order of the movements of an account (and the index of the statement).
    CONSTRAINT ledger_entry_account_seq_key UNIQUE (account_id, account_seq),
    -- INV-01: at most one debit and one credit per transfer.
    CONSTRAINT ledger_entry_transfer_direction_key UNIQUE (transfer_id, direction),

    CONSTRAINT ledger_entry_direction_check CHECK (direction IN ('DEBIT', 'CREDIT')),
    CONSTRAINT ledger_entry_amount_positive CHECK (amount_minor > 0),
    CONSTRAINT ledger_entry_account_seq_check CHECK (account_seq >= 1)
);

-- INV-01, checked at commit (domain model §4.2): exactly one DEBIT on the source and one CREDIT on
-- the destination, both with the amount and currency of the transfer. Deferred, so the order of the
-- INSERTs inside the transaction does not matter; a violation makes the COMMIT fail.
CREATE FUNCTION ledger.check_transfer_balanced() RETURNS trigger
    LANGUAGE plpgsql
    SET search_path = pg_catalog
AS $$
DECLARE
    entries  integer;
    debit_ok boolean;
    credit_ok boolean;
BEGIN
    SELECT count(*),
           coalesce(bool_or(e.direction = 'DEBIT' AND e.account_id = NEW.source_account_id
                            AND e.amount_minor = NEW.amount_minor AND e.currency = NEW.currency), false),
           coalesce(bool_or(e.direction = 'CREDIT' AND e.account_id = NEW.destination_account_id
                            AND e.amount_minor = NEW.amount_minor AND e.currency = NEW.currency), false)
      INTO entries, debit_ok, credit_ok
      FROM ledger.ledger_entry e
     WHERE e.transfer_id = NEW.id;

    IF entries <> 2 OR NOT debit_ok OR NOT credit_ok THEN
        RAISE EXCEPTION 'transfer % is not balanced (entries: %, debit ok: %, credit ok: %)',
                        NEW.id, entries, debit_ok, credit_ok
            USING ERRCODE = 'check_violation', CONSTRAINT = 'transfer_balanced';
    END IF;
    RETURN NULL;
END;
$$;

CREATE CONSTRAINT TRIGGER transfer_balanced
    AFTER INSERT ON ledger.transfer
    DEFERRABLE INITIALLY DEFERRED
    FOR EACH ROW EXECUTE FUNCTION ledger.check_transfer_balanced();

-- Reconciliation runs (domain model §7.2) -------------------------------------------------------

CREATE TABLE ledger.reconciliation_run (
    id                uuid         PRIMARY KEY,
    started_at        timestamptz  NOT NULL,
    finished_at       timestamptz,
    status            varchar(16)  NOT NULL,
    accounts_checked  integer,
    mismatch_count    integer,
    details           jsonb,
    triggered_by      varchar(64)  NOT NULL,

    CONSTRAINT reconciliation_run_status_check CHECK (status IN ('RUNNING', 'PASSED', 'FAILED'))
);

-- The world outside the bank: deposits come from it and withdrawals go to it. It never receives
-- transfers from customers (INV-18) and has no minimum balance: its negative balance is the money
-- held by the customers.
INSERT INTO ledger.account (id, account_number, type, system_code, display_name, currency,
                            accepts_customer_transfers, min_balance_minor, status, opened_at)
VALUES ('00000000-0000-7000-8000-000000000001', 'FB97000000000001', 'SYSTEM', 'WORLD', 'World', 'EUR',
        false, NULL, 'ACTIVE', now());

-- Privileges of the application (explicit, no default privileges) -------------------------------

-- INV-06: transfers and entries are append-only.
GRANT SELECT, INSERT ON ledger.transfer, ledger.ledger_entry TO bankingsim_app;
GRANT USAGE ON SEQUENCE ledger.ledger_entry_id_seq TO bankingsim_app;

-- INV-19: only the mutable columns of an account can change. SELECT ... FOR UPDATE needs UPDATE on
-- at least one column, which these grants give.
GRANT SELECT, INSERT ON ledger.account TO bankingsim_app;
GRANT UPDATE (balance_minor, entry_seq, status, closed_at) ON ledger.account TO bankingsim_app;

GRANT SELECT, INSERT, UPDATE ON ledger.reconciliation_run TO bankingsim_app;
