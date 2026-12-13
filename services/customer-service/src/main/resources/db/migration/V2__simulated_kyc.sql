CREATE TABLE customers.kyc_cases (
    id UUID PRIMARY KEY,
    customer_id UUID NOT NULL UNIQUE REFERENCES customers.customer_profiles(id),
    status VARCHAR(32) NOT NULL CHECK (status IN ('PENDING_REVIEW', 'NEEDS_INFORMATION', 'APPROVED', 'REJECTED')),
    version BIGINT NOT NULL DEFAULT 0 CHECK (version >= 0),
    submission_count INTEGER NOT NULL DEFAULT 1 CHECK (submission_count > 0),
    customer_note VARCHAR(500),
    reviewer_uid VARCHAR(128),
    submitted_at TIMESTAMP WITH TIME ZONE NOT NULL,
    reviewed_at TIMESTAMP WITH TIME ZONE,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL,
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL,
    CHECK ((status = 'PENDING_REVIEW' AND reviewer_uid IS NULL AND reviewed_at IS NULL)
        OR (status <> 'PENDING_REVIEW' AND reviewer_uid IS NOT NULL AND reviewed_at IS NOT NULL))
);
CREATE INDEX kyc_cases_review_queue_idx ON customers.kyc_cases(status, submitted_at);

CREATE TABLE customers.kyc_audit (
    id UUID PRIMARY KEY,
    case_id UUID NOT NULL REFERENCES customers.kyc_cases(id),
    actor_uid VARCHAR(128) NOT NULL,
    action VARCHAR(32) NOT NULL CHECK (action IN ('KYC_SUBMITTED', 'KYC_RESUBMITTED', 'KYC_APPROVED', 'KYC_NEEDS_INFORMATION', 'KYC_REJECTED')),
    from_status VARCHAR(32),
    to_status VARCHAR(32) NOT NULL CHECK (to_status IN ('PENDING_REVIEW', 'NEEDS_INFORMATION', 'APPROVED', 'REJECTED')),
    reason VARCHAR(500),
    occurred_at TIMESTAMP WITH TIME ZONE NOT NULL
);
CREATE INDEX kyc_audit_case_idx ON customers.kyc_audit(case_id, occurred_at);
