-- Observability (M9): the gauge of the deliveries given up counts them on every scrape. Without an
-- index it would read every completed delivery as well, a table that only grows. Partial, like the one
-- on PENDING: it holds the few rows an operator must look at, and nothing else.

CREATE INDEX outbox_delivery_dead_idx ON platform.outbox_delivery (handler)
    WHERE status = 'DEAD';
