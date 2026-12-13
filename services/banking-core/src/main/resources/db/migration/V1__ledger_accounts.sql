CREATE TABLE banking.customer_accounts (
    id UUID PRIMARY KEY,
    owner_uid VARCHAR(128) NOT NULL UNIQUE,
    public_reference VARCHAR(24) NOT NULL UNIQUE,
    currency CHAR(3) NOT NULL CHECK (currency = 'INR'),
    status VARCHAR(16) NOT NULL CHECK (status IN ('ACTIVE', 'FROZEN', 'CLOSED')),
    booked_balance NUMERIC(20, 2) NOT NULL DEFAULT 0 CHECK (booked_balance >= 0),
    version BIGINT NOT NULL DEFAULT 0 CHECK (version >= 0),
    opened_at TIMESTAMP WITH TIME ZONE NOT NULL
);

CREATE TABLE banking.account_openings (
    owner_uid VARCHAR(128) PRIMARY KEY,
    account_id UUID REFERENCES banking.customer_accounts(id),
    created_at TIMESTAMP WITH TIME ZONE NOT NULL
);

CREATE TABLE banking.ledger_accounts (
    id UUID PRIMARY KEY,
    account_code VARCHAR(80) NOT NULL UNIQUE,
    owner_account_id UUID REFERENCES banking.customer_accounts(id),
    account_type VARCHAR(20) NOT NULL CHECK (account_type IN ('EXPENSE', 'LIABILITY')),
    normal_side VARCHAR(6) NOT NULL CHECK (normal_side IN ('DEBIT', 'CREDIT')),
    currency CHAR(3) NOT NULL CHECK (currency = 'INR'),
    created_at TIMESTAMP WITH TIME ZONE NOT NULL
);

CREATE TABLE banking.ledger_balances (
    ledger_account_id UUID PRIMARY KEY REFERENCES banking.ledger_accounts(id),
    debit_positive_balance NUMERIC(20, 2) NOT NULL DEFAULT 0,
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL
);

CREATE TABLE banking.journals (
    id UUID PRIMARY KEY,
    journal_type VARCHAR(40) NOT NULL CHECK (journal_type IN ('DEMO_OPENING_FUNDING')),
    reference_key VARCHAR(160) NOT NULL UNIQUE,
    description VARCHAR(160) NOT NULL,
    currency CHAR(3) NOT NULL CHECK (currency = 'INR'),
    total_amount NUMERIC(20, 2) NOT NULL CHECK (total_amount > 0),
    posted_at TIMESTAMP WITH TIME ZONE NOT NULL
);

CREATE TABLE banking.journal_postings (
    journal_id UUID NOT NULL REFERENCES banking.journals(id),
    line_number SMALLINT NOT NULL CHECK (line_number > 0),
    ledger_account_id UUID NOT NULL REFERENCES banking.ledger_accounts(id),
    direction VARCHAR(6) NOT NULL CHECK (direction IN ('DEBIT', 'CREDIT')),
    amount NUMERIC(20, 2) NOT NULL CHECK (amount > 0),
    currency CHAR(3) NOT NULL CHECK (currency = 'INR'),
    PRIMARY KEY (journal_id, line_number)
);

CREATE TABLE banking.idempotency_keys (
    owner_uid VARCHAR(128) NOT NULL,
    operation VARCHAR(48) NOT NULL,
    idempotency_key UUID NOT NULL,
    request_fingerprint CHAR(64) NOT NULL,
    account_id UUID REFERENCES banking.customer_accounts(id),
    created_at TIMESTAMP WITH TIME ZONE NOT NULL,
    PRIMARY KEY (owner_uid, operation, idempotency_key)
);

CREATE TABLE banking.audit_events (
    id UUID PRIMARY KEY,
    owner_uid VARCHAR(128) NOT NULL,
    account_id UUID NOT NULL REFERENCES banking.customer_accounts(id),
    journal_id UUID NOT NULL REFERENCES banking.journals(id),
    action VARCHAR(48) NOT NULL CHECK (action = 'DEMO_ACCOUNT_OPENED'),
    occurred_at TIMESTAMP WITH TIME ZONE NOT NULL
);
CREATE INDEX banking_audit_account_idx ON banking.audit_events(account_id, occurred_at);

INSERT INTO banking.ledger_accounts (id, account_code, owner_account_id, account_type, normal_side, currency, created_at)
VALUES ('00000000-0000-0000-0000-000000000001', 'SIMULATED_FUNDING_EXPENSE_INR', NULL, 'EXPENSE', 'DEBIT', 'INR', CURRENT_TIMESTAMP);
INSERT INTO banking.ledger_balances (ledger_account_id, debit_positive_balance, updated_at)
VALUES ('00000000-0000-0000-0000-000000000001', 0.00, CURRENT_TIMESTAMP);
