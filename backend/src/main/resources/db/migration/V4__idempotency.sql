-- Idempotency with a saved response (domain model §4.3, §10; ADR-0006).
-- A row visible to other transactions always describes a successful, committed execution: it is
-- written in the same transaction as the effect, so a failure leaves no key behind. An execution
-- in progress is recognised by the advisory lock of the key, never by a stored state.

CREATE TABLE platform.idempotency_record (
    user_id           uuid         NOT NULL,
    idempotency_key   varchar(64)  NOT NULL,
    operation         varchar(64)  NOT NULL,
    request_hash      char(64)     NOT NULL,
    resource_type     varchar(32),
    resource_id       uuid,
    response_status   smallint     NOT NULL,
    -- Only headers from a closed list, today Location.
    response_headers  jsonb        NOT NULL DEFAULT '{}',
    -- text, not jsonb: jsonb would reorder the keys and lose the byte-for-byte identity of replays.
    response_body     text         NOT NULL,
    created_at        timestamptz  NOT NULL,
    expires_at        timestamptz  NOT NULL,

    CONSTRAINT idempotency_record_pkey PRIMARY KEY (user_id, idempotency_key),
    CONSTRAINT idempotency_record_key_format CHECK (idempotency_key ~ '^[A-Za-z0-9_-]{16,64}$')
);

-- For the clean-up of the keys older than the retention window.
CREATE INDEX idempotency_record_expires_at_idx ON platform.idempotency_record (expires_at);

GRANT SELECT, INSERT, DELETE ON platform.idempotency_record TO bankingsim_app;
