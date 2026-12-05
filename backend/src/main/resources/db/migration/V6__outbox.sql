-- The transactional outbox (domain model §4.3; ADR-0007; DI-21).
--
-- An event is inserted in the same transaction as the fact it describes, with one delivery for each
-- consumer registered for its type: it exists if and only if the fact was committed (INV-17).
-- A worker then processes the deliveries, one transaction each.

CREATE TABLE platform.outbox_event (
    id              uuid         NOT NULL,
    event_type      varchar(64)  NOT NULL,
    -- The version of the payload's schema: consumers ignore fields they do not know (DI-22).
    schema_version  smallint     NOT NULL,
    aggregate_type  varchar(32)  NOT NULL,
    aggregate_id    uuid         NOT NULL,
    payload         jsonb        NOT NULL,
    occurred_at     timestamptz  NOT NULL,
    request_id      varchar(64),

    CONSTRAINT outbox_event_pkey PRIMARY KEY (id),
    CONSTRAINT outbox_event_schema_version_check CHECK (schema_version >= 1)
);

CREATE TABLE platform.outbox_delivery (
    id               bigint       GENERATED ALWAYS AS IDENTITY,
    event_id         uuid         NOT NULL,
    -- The stable name of the consumer.
    handler          varchar(64)  NOT NULL,
    status           varchar(8)   NOT NULL DEFAULT 'PENDING',
    -- Failed attempts so far.
    attempts         integer      NOT NULL DEFAULT 0,
    next_attempt_at  timestamptz  NOT NULL,
    last_error       text,
    processed_at     timestamptz,

    CONSTRAINT outbox_delivery_pkey PRIMARY KEY (id),
    CONSTRAINT outbox_delivery_event_fkey FOREIGN KEY (event_id) REFERENCES platform.outbox_event (id),
    -- One delivery per consumer: publishing the same event twice cannot double it.
    CONSTRAINT outbox_delivery_event_handler_key UNIQUE (event_id, handler),
    CONSTRAINT outbox_delivery_status_check CHECK (status IN ('PENDING', 'DONE', 'DEAD')),
    CONSTRAINT outbox_delivery_attempts_check CHECK (attempts >= 0),
    CONSTRAINT outbox_delivery_processed_check CHECK ((status = 'DONE') = (processed_at IS NOT NULL))
);

-- What the worker reads: the next due delivery of a consumer. Partial, so it stays small while the
-- completed deliveries pile up.
CREATE INDEX outbox_delivery_pending_idx ON platform.outbox_delivery (handler, next_attempt_at, id)
    WHERE status = 'PENDING';

-- Events are never changed. A delivery changes only in its progress columns: which event it is and
-- for which consumer cannot be rewritten.
GRANT SELECT, INSERT ON platform.outbox_event TO bankingsim_app;
GRANT SELECT, INSERT ON platform.outbox_delivery TO bankingsim_app;
GRANT UPDATE (status, attempts, next_attempt_at, last_error, processed_at) ON platform.outbox_delivery TO bankingsim_app;
