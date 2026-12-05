-- The projection of the movements for analysis (domain model §4.4; DI-27, DI-28).
--
-- Derived data: one row per ledger entry on a customer account, written by the consumer of the
-- TransferPosted events and rebuildable from the ledger at any time. For that reason, and unlike
-- the ledger, the application may delete its rows.
--
-- No foreign key (other schemas), no names: identifiers, amounts and a category.

CREATE TABLE analytics.movement (
    -- The identifier of the ledger entry: delivering the same event twice inserts nothing new.
    entry_id      bigint       NOT NULL,
    user_id       uuid         NOT NULL,
    account_id    uuid         NOT NULL,
    transfer_id   uuid         NOT NULL,
    -- How the money moved for the user: DEBIT is money out, CREDIT is money in. A reversal keeps the
    -- direction of the movement it reverses, with a negative amount (DI-28).
    direction     varchar(6)   NOT NULL,
    amount_minor  bigint       NOT NULL,
    currency      char(3)      NOT NULL,
    category      varchar(32),
    -- True for a transfer between two accounts of the same user: it is neither income nor spending.
    internal      boolean      NOT NULL,
    booked_at     timestamptz  NOT NULL,
    -- The day in the Italian calendar, decided once when the row is written: reports group by it.
    booked_on     date         NOT NULL,

    CONSTRAINT movement_pkey PRIMARY KEY (entry_id),
    CONSTRAINT movement_direction_check CHECK (direction IN ('DEBIT', 'CREDIT')),
    CONSTRAINT movement_amount_check CHECK (amount_minor <> 0)
);

-- The reports of a user over a period.
CREATE INDEX movement_user_day_idx ON analytics.movement (user_id, booked_on);
-- A reversal looks up the movement it reverses.
CREATE INDEX movement_transfer_idx ON analytics.movement (transfer_id);

GRANT SELECT, INSERT, DELETE ON analytics.movement TO bankingsim_app;
