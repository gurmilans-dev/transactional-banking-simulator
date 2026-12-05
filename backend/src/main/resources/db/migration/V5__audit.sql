-- The audit log (domain model §4.4; ADR-0012): who did what, on what, with what outcome, when.
--
-- Append-only by privilege, not by convention (INV-16): the application may read and insert, never
-- update or delete. No foreign key: an audit entry must outlive, and never depend on, the rows it
-- talks about; it keeps the identifiers it needs. No personal data beyond those identifiers.

CREATE TABLE audit.audit_event (
    id             bigint       GENERATED ALWAYS AS IDENTITY,
    occurred_at    timestamptz  NOT NULL,
    -- Null for anonymous requests and for system actions (the demo seed, a scheduled job).
    actor_user_id  uuid,
    -- The roles the actor had in the request, comma separated; null outside a request.
    actor_roles    varchar(128),
    action         varchar(64)  NOT NULL,
    target_type    varchar(32),
    target_id      varchar(64),
    outcome        varchar(8)   NOT NULL,
    request_id     varchar(64),
    ip             varchar(45),
    user_agent     varchar(256),
    details        jsonb        NOT NULL DEFAULT '{}',

    CONSTRAINT audit_event_pkey PRIMARY KEY (id),
    CONSTRAINT audit_event_outcome_check CHECK (outcome IN ('SUCCESS', 'FAILURE')),
    CONSTRAINT audit_event_action_format CHECK (action ~ '^[A-Z][A-Z0-9_]{1,63}$')
);

-- "What did this user do", and "what happened to this resource", newest first.
CREATE INDEX audit_event_actor_idx ON audit.audit_event (actor_user_id, id);
CREATE INDEX audit_event_target_idx ON audit.audit_event (target_type, target_id, id);

GRANT SELECT, INSERT ON audit.audit_event TO bankingsim_app;
