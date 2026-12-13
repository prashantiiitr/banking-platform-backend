CREATE TABLE reporting.event_archive (
    event_id UUID PRIMARY KEY,
    event_type VARCHAR(80) NOT NULL,
    aggregate_id VARCHAR(128) NOT NULL,
    aggregate_version BIGINT NOT NULL,
    occurred_at TIMESTAMP WITH TIME ZONE NOT NULL,
    event_json JSONB NOT NULL,
    received_at TIMESTAMP WITH TIME ZONE NOT NULL
);
CREATE INDEX reporting_event_type_date_idx ON reporting.event_archive(event_type, occurred_at);

CREATE TABLE reporting.daily_event_totals (
    event_date DATE NOT NULL,
    event_type VARCHAR(80) NOT NULL,
    currency CHAR(3) NOT NULL CHECK (currency = 'INR'),
    event_count BIGINT NOT NULL CHECK (event_count >= 0),
    amount_total NUMERIC(20, 2) NOT NULL CHECK (amount_total >= 0),
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL,
    PRIMARY KEY (event_date, event_type, currency)
);
