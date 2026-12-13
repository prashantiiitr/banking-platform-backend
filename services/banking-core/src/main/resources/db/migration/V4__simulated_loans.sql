ALTER TABLE banking.ledger_accounts DROP CONSTRAINT ledger_accounts_account_type_check;
ALTER TABLE banking.ledger_accounts ADD CONSTRAINT ledger_accounts_account_type_check
    CHECK (account_type IN ('EXPENSE', 'LIABILITY', 'ASSET', 'INCOME'));
ALTER TABLE banking.journals DROP CONSTRAINT journals_journal_type_check;
ALTER TABLE banking.journals ADD CONSTRAINT journals_journal_type_check
    CHECK (journal_type IN ('DEMO_OPENING_FUNDING', 'INTERNAL_TRANSFER', 'LOAN_DISBURSEMENT', 'LOAN_REPAYMENT'));

CREATE TABLE banking.loans (
    id UUID PRIMARY KEY,
    owner_uid VARCHAR(128) NOT NULL,
    customer_account_id UUID NOT NULL REFERENCES banking.customer_accounts(id),
    receivable_ledger_account_id UUID UNIQUE REFERENCES banking.ledger_accounts(id),
    principal NUMERIC(20, 2) NOT NULL CHECK (principal >= 100.00 AND principal <= 5000.00),
    annual_interest_bps INTEGER NOT NULL CHECK (annual_interest_bps = 600),
    term_months SMALLINT NOT NULL CHECK (term_months IN (3, 6)),
    scheduled_payment NUMERIC(20, 2) NOT NULL CHECK (scheduled_payment > 0),
    status VARCHAR(24) NOT NULL CHECK (status IN ('PENDING_APPROVAL', 'ACTIVE', 'REJECTED', 'PAID')),
    version BIGINT NOT NULL DEFAULT 0 CHECK (version >= 0),
    reviewer_uid VARCHAR(128),
    reviewer_note VARCHAR(300),
    applied_at TIMESTAMP WITH TIME ZONE NOT NULL,
    reviewed_at TIMESTAMP WITH TIME ZONE,
    opened_at TIMESTAMP WITH TIME ZONE,
    CHECK ((status = 'PENDING_APPROVAL' AND reviewer_uid IS NULL AND reviewed_at IS NULL AND opened_at IS NULL)
        OR (status = 'REJECTED' AND reviewer_uid IS NOT NULL AND reviewed_at IS NOT NULL AND opened_at IS NULL)
        OR (status IN ('ACTIVE', 'PAID') AND reviewer_uid IS NOT NULL AND reviewed_at IS NOT NULL AND opened_at IS NOT NULL)),
    UNIQUE (id, customer_account_id)
);
CREATE INDEX loans_review_queue_idx ON banking.loans(status, applied_at) WHERE status = 'PENDING_APPROVAL';
CREATE INDEX loans_owner_history_idx ON banking.loans(owner_uid, applied_at DESC);
CREATE UNIQUE INDEX loans_one_open_per_account_idx ON banking.loans(customer_account_id)
    WHERE status IN ('PENDING_APPROVAL', 'ACTIVE');

CREATE TABLE banking.loan_installments (
    loan_id UUID NOT NULL REFERENCES banking.loans(id),
    installment_number SMALLINT NOT NULL CHECK (installment_number > 0),
    due_date DATE NOT NULL,
    principal_due NUMERIC(20, 2) NOT NULL CHECK (principal_due > 0),
    interest_due NUMERIC(20, 2) NOT NULL CHECK (interest_due >= 0),
    principal_paid NUMERIC(20, 2) NOT NULL DEFAULT 0 CHECK (principal_paid >= 0 AND principal_paid <= principal_due),
    interest_paid NUMERIC(20, 2) NOT NULL DEFAULT 0 CHECK (interest_paid >= 0 AND interest_paid <= interest_due),
    status VARCHAR(8) NOT NULL CHECK (status IN ('DUE', 'PAID')),
    PRIMARY KEY (loan_id, installment_number)
);
CREATE INDEX loan_installments_due_idx ON banking.loan_installments(due_date, status);

CREATE TABLE banking.loan_application_idempotency (
    owner_uid VARCHAR(128) NOT NULL,
    idempotency_key UUID NOT NULL,
    request_fingerprint CHAR(64) NOT NULL,
    loan_id UUID REFERENCES banking.loans(id),
    created_at TIMESTAMP WITH TIME ZONE NOT NULL,
    PRIMARY KEY (owner_uid, idempotency_key)
);

CREATE TABLE banking.loan_repayments (
    id UUID PRIMARY KEY,
    receipt_reference VARCHAR(24) NOT NULL UNIQUE,
    loan_id UUID NOT NULL REFERENCES banking.loans(id),
    customer_account_id UUID NOT NULL REFERENCES banking.customer_accounts(id),
    installment_number SMALLINT NOT NULL,
    journal_id UUID NOT NULL REFERENCES banking.journals(id),
    principal_component NUMERIC(20, 2) NOT NULL CHECK (principal_component > 0),
    interest_component NUMERIC(20, 2) NOT NULL CHECK (interest_component >= 0),
    amount NUMERIC(20, 2) NOT NULL CHECK (amount = principal_component + interest_component),
    idempotency_key UUID NOT NULL,
    posted_at TIMESTAMP WITH TIME ZONE NOT NULL,
    UNIQUE (loan_id, idempotency_key),
    FOREIGN KEY (loan_id, customer_account_id) REFERENCES banking.loans(id, customer_account_id),
    FOREIGN KEY (loan_id, installment_number) REFERENCES banking.loan_installments(loan_id, installment_number)
);
CREATE INDEX loan_repayments_history_idx ON banking.loan_repayments(loan_id, posted_at DESC);

CREATE TABLE banking.loan_audit (
    id UUID PRIMARY KEY,
    loan_id UUID NOT NULL REFERENCES banking.loans(id),
    actor_uid VARCHAR(128) NOT NULL,
    action VARCHAR(32) NOT NULL CHECK (action IN ('LOAN_APPLIED', 'LOAN_APPROVED', 'LOAN_REJECTED', 'LOAN_REPAID', 'LOAN_PAID')),
    from_status VARCHAR(24),
    to_status VARCHAR(24) NOT NULL CHECK (to_status IN ('PENDING_APPROVAL', 'ACTIVE', 'REJECTED', 'PAID')),
    occurred_at TIMESTAMP WITH TIME ZONE NOT NULL
);
CREATE INDEX loan_audit_history_idx ON banking.loan_audit(loan_id, occurred_at);

INSERT INTO banking.ledger_accounts (id, account_code, owner_account_id, account_type, normal_side, currency, created_at)
VALUES ('00000000-0000-0000-0000-000000000002', 'SIMULATED_INTEREST_INCOME_INR', NULL, 'INCOME', 'CREDIT', 'INR', CURRENT_TIMESTAMP);
INSERT INTO banking.ledger_balances (ledger_account_id, debit_positive_balance, updated_at)
VALUES ('00000000-0000-0000-0000-000000000002', 0.00, CURRENT_TIMESTAMP);
