ALTER TABLE banking.journals DROP CONSTRAINT journals_journal_type_check;
ALTER TABLE banking.journals ADD CONSTRAINT journals_journal_type_check
    CHECK (journal_type IN ('DEMO_OPENING_FUNDING', 'INTERNAL_TRANSFER', 'LOAN_DISBURSEMENT', 'LOAN_REPAYMENT', 'PAYMENT_SIMULATION'));

INSERT INTO banking.ledger_accounts (id, account_code, owner_account_id, account_type, normal_side, currency, created_at)
VALUES ('00000000-0000-0000-0000-000000000003', 'SIMULATED_EXTERNAL_SETTLEMENT_INR', NULL, 'LIABILITY', 'CREDIT', 'INR', CURRENT_TIMESTAMP);
INSERT INTO banking.ledger_balances (ledger_account_id, debit_positive_balance, updated_at)
VALUES ('00000000-0000-0000-0000-000000000003', 0.00, CURRENT_TIMESTAMP);

CREATE TABLE banking.simulated_payments (
    id UUID PRIMARY KEY,
    receipt_reference VARCHAR(28) NOT NULL UNIQUE,
    owner_uid VARCHAR(128) NOT NULL,
    account_id UUID NOT NULL REFERENCES banking.customer_accounts(id),
    channel VARCHAR(16) NOT NULL CHECK (channel IN ('EXTERNAL_TRANSFER', 'CHEQUE')),
    counterparty VARCHAR(80) NOT NULL CHECK (CHAR_LENGTH(TRIM(counterparty)) BETWEEN 2 AND 80),
    amount NUMERIC(20, 2) NOT NULL CHECK (amount >= 1.00 AND amount <= 10000.00),
    risk_score SMALLINT NOT NULL CHECK (risk_score BETWEEN 0 AND 100),
    risk_band VARCHAR(8) NOT NULL CHECK (risk_band IN ('LOW', 'REVIEW', 'HIGH')),
    risk_reasons VARCHAR(300) NOT NULL,
    status VARCHAR(20) NOT NULL CHECK (status IN ('PENDING_REVIEW', 'SETTLED', 'REJECTED')),
    version BIGINT NOT NULL DEFAULT 0 CHECK (version >= 0),
    idempotency_key UUID NOT NULL,
    request_fingerprint CHAR(64) NOT NULL,
    journal_id UUID REFERENCES banking.journals(id),
    reviewer_uid VARCHAR(128),
    reviewer_note VARCHAR(300),
    created_at TIMESTAMP WITH TIME ZONE NOT NULL,
    reviewed_at TIMESTAMP WITH TIME ZONE,
    completed_at TIMESTAMP WITH TIME ZONE,
    UNIQUE (owner_uid, idempotency_key),
    CHECK ((status = 'PENDING_REVIEW' AND journal_id IS NULL AND reviewer_uid IS NULL AND reviewed_at IS NULL AND completed_at IS NULL)
        OR (status = 'SETTLED' AND journal_id IS NOT NULL AND completed_at IS NOT NULL)
        OR (status = 'REJECTED' AND journal_id IS NULL AND reviewer_uid IS NOT NULL AND reviewed_at IS NOT NULL AND completed_at IS NULL))
);
CREATE INDEX simulated_payments_owner_history_idx ON banking.simulated_payments(owner_uid, created_at DESC);
CREATE INDEX simulated_payments_review_queue_idx ON banking.simulated_payments(status, created_at) WHERE status = 'PENDING_REVIEW';

CREATE TABLE banking.simulated_payment_holds (
    id UUID PRIMARY KEY,
    payment_id UUID NOT NULL UNIQUE REFERENCES banking.simulated_payments(id),
    account_id UUID NOT NULL REFERENCES banking.customer_accounts(id),
    amount NUMERIC(20, 2) NOT NULL CHECK (amount > 0),
    status VARCHAR(12) NOT NULL CHECK (status IN ('ACTIVE', 'CONSUMED', 'RELEASED')),
    created_at TIMESTAMP WITH TIME ZONE NOT NULL,
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL
);
CREATE INDEX simulated_payment_holds_account_idx ON banking.simulated_payment_holds(account_id, status);

CREATE TABLE banking.simulated_payment_audit (
    id UUID PRIMARY KEY,
    payment_id UUID NOT NULL REFERENCES banking.simulated_payments(id),
    actor_uid VARCHAR(128) NOT NULL,
    action VARCHAR(32) NOT NULL CHECK (action IN ('PAYMENT_SUBMITTED', 'PAYMENT_SETTLED', 'PAYMENT_REJECTED')),
    from_status VARCHAR(20),
    to_status VARCHAR(20) NOT NULL CHECK (to_status IN ('PENDING_REVIEW', 'SETTLED', 'REJECTED')),
    occurred_at TIMESTAMP WITH TIME ZONE NOT NULL
);
CREATE INDEX simulated_payment_audit_history_idx ON banking.simulated_payment_audit(payment_id, occurred_at);
