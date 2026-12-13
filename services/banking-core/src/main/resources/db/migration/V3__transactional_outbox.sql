CREATE TABLE banking.outbox_events (
    event_id UUID PRIMARY KEY,
    event_type VARCHAR(80) NOT NULL,
    schema_version SMALLINT NOT NULL CHECK (schema_version > 0),
    aggregate_id VARCHAR(128) NOT NULL,
    aggregate_version BIGINT NOT NULL CHECK (aggregate_version >= 0),
    occurred_at TIMESTAMP WITH TIME ZONE NOT NULL,
    correlation_id UUID NOT NULL,
    topic VARCHAR(80) NOT NULL CHECK (topic IN ('banking.accounts.v1', 'banking.payments.v1')),
    event_json JSONB NOT NULL,
    status VARCHAR(20) NOT NULL DEFAULT 'PENDING' CHECK (status IN ('PENDING', 'SENT', 'DEAD_LETTERED')),
    attempt_count INTEGER NOT NULL DEFAULT 0 CHECK (attempt_count >= 0),
    available_at TIMESTAMP WITH TIME ZONE NOT NULL,
    lease_owner VARCHAR(80),
    locked_until TIMESTAMP WITH TIME ZONE,
    published_at TIMESTAMP WITH TIME ZONE,
    dead_lettered_at TIMESTAMP WITH TIME ZONE,
    last_error_code VARCHAR(100),
    UNIQUE (event_type, aggregate_id, aggregate_version),
    CHECK ((status = 'PENDING' AND published_at IS NULL AND dead_lettered_at IS NULL)
        OR (status = 'SENT' AND published_at IS NOT NULL AND dead_lettered_at IS NULL)
        OR (status = 'DEAD_LETTERED' AND published_at IS NULL AND dead_lettered_at IS NOT NULL))
);
CREATE INDEX outbox_due_events_idx ON banking.outbox_events(available_at, occurred_at)
    WHERE status = 'PENDING';
