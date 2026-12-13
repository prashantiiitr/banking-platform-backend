CREATE TABLE notifications.event_inbox (
    event_id UUID PRIMARY KEY,
    event_type VARCHAR(80) NOT NULL,
    aggregate_id VARCHAR(128) NOT NULL,
    received_at TIMESTAMP WITH TIME ZONE NOT NULL
);

CREATE TABLE notifications.notification_records (
    event_id UUID PRIMARY KEY REFERENCES notifications.event_inbox(event_id),
    category VARCHAR(40) NOT NULL,
    reference VARCHAR(40) NOT NULL,
    amount NUMERIC(20, 2) NOT NULL CHECK (amount >= 0),
    currency CHAR(3) NOT NULL CHECK (currency = 'INR'),
    status VARCHAR(32) NOT NULL,
    recorded_at TIMESTAMP WITH TIME ZONE NOT NULL
);
CREATE INDEX notifications_recent_idx ON notifications.notification_records(recorded_at DESC);
