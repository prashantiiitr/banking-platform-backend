ALTER TABLE banking.journals DROP CONSTRAINT journals_journal_type_check;
ALTER TABLE banking.journals ADD CONSTRAINT journals_journal_type_check
    CHECK (journal_type IN ('DEMO_OPENING_FUNDING', 'INTERNAL_TRANSFER'));

CREATE TABLE banking.beneficiaries (
    id UUID PRIMARY KEY,
    owner_uid VARCHAR(128) NOT NULL,
    recipient_account_id UUID NOT NULL REFERENCES banking.customer_accounts(id),
    nickname VARCHAR(60) NOT NULL CHECK (CHAR_LENGTH(TRIM(nickname)) BETWEEN 2 AND 60),
    status VARCHAR(12) NOT NULL DEFAULT 'ACTIVE' CHECK (status IN ('ACTIVE', 'INACTIVE')),
    created_at TIMESTAMP WITH TIME ZONE NOT NULL,
    UNIQUE (owner_uid, recipient_account_id)
);
CREATE INDEX beneficiaries_owner_idx ON banking.beneficiaries(owner_uid, status, created_at);

CREATE TABLE banking.transfers (
    id UUID PRIMARY KEY,
    receipt_reference VARCHAR(24) NOT NULL UNIQUE,
    sender_account_id UUID NOT NULL REFERENCES banking.customer_accounts(id),
    recipient_account_id UUID NOT NULL REFERENCES banking.customer_accounts(id),
    beneficiary_id UUID NOT NULL REFERENCES banking.beneficiaries(id),
    created_by_uid VARCHAR(128) NOT NULL,
    amount NUMERIC(20, 2) NOT NULL CHECK (amount > 0),
    currency CHAR(3) NOT NULL CHECK (currency = 'INR'),
    status VARCHAR(24) NOT NULL CHECK (status IN ('PENDING_APPROVAL', 'COMPLETED', 'REJECTED')),
    version BIGINT NOT NULL DEFAULT 0 CHECK (version >= 0),
    journal_id UUID REFERENCES banking.journals(id),
    created_at TIMESTAMP WITH TIME ZONE NOT NULL,
    completed_at TIMESTAMP WITH TIME ZONE,
    CHECK (sender_account_id <> recipient_account_id),
    CHECK ((status = 'COMPLETED' AND journal_id IS NOT NULL AND completed_at IS NOT NULL)
        OR (status <> 'COMPLETED' AND journal_id IS NULL AND completed_at IS NULL))
);
CREATE INDEX transfers_sender_history_idx ON banking.transfers(sender_account_id, created_at DESC);
CREATE INDEX transfers_recipient_history_idx ON banking.transfers(recipient_account_id, status, created_at DESC);
CREATE INDEX transfers_review_queue_idx ON banking.transfers(status, created_at) WHERE status = 'PENDING_APPROVAL';

CREATE TABLE banking.transfer_holds (
    id UUID PRIMARY KEY,
    transfer_id UUID NOT NULL UNIQUE REFERENCES banking.transfers(id),
    account_id UUID NOT NULL REFERENCES banking.customer_accounts(id),
    amount NUMERIC(20, 2) NOT NULL CHECK (amount > 0),
    status VARCHAR(12) NOT NULL CHECK (status IN ('ACTIVE', 'CONSUMED', 'RELEASED')),
    created_at TIMESTAMP WITH TIME ZONE NOT NULL,
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL
);
CREATE INDEX transfer_holds_account_idx ON banking.transfer_holds(account_id, status);

CREATE TABLE banking.transfer_idempotency (
    owner_uid VARCHAR(128) NOT NULL,
    operation VARCHAR(48) NOT NULL,
    idempotency_key UUID NOT NULL,
    request_fingerprint CHAR(64) NOT NULL,
    transfer_id UUID REFERENCES banking.transfers(id),
    created_at TIMESTAMP WITH TIME ZONE NOT NULL,
    PRIMARY KEY (owner_uid, operation, idempotency_key)
);

CREATE TABLE banking.transfer_audit (
    id UUID PRIMARY KEY,
    transfer_id UUID NOT NULL REFERENCES banking.transfers(id),
    actor_uid VARCHAR(128) NOT NULL,
    action VARCHAR(32) NOT NULL CHECK (action IN ('TRANSFER_SUBMITTED', 'TRANSFER_POSTED', 'TRANSFER_APPROVED', 'TRANSFER_REJECTED')),
    from_status VARCHAR(24),
    to_status VARCHAR(24) NOT NULL CHECK (to_status IN ('PENDING_APPROVAL', 'COMPLETED', 'REJECTED')),
    occurred_at TIMESTAMP WITH TIME ZONE NOT NULL
);
CREATE INDEX transfer_audit_transfer_idx ON banking.transfer_audit(transfer_id, occurred_at);

CREATE TABLE banking.transfer_approvals (
    id UUID PRIMARY KEY,
    transfer_id UUID NOT NULL REFERENCES banking.transfers(id),
    reviewer_uid VARCHAR(128) NOT NULL,
    decision VARCHAR(12) NOT NULL CHECK (decision IN ('APPROVE', 'REJECT')),
    note VARCHAR(300),
    decided_at TIMESTAMP WITH TIME ZONE NOT NULL,
    UNIQUE (transfer_id)
);
