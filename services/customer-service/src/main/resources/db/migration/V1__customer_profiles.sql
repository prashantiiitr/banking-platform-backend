CREATE TABLE customers.customer_profiles (
    id UUID PRIMARY KEY,
    firebase_uid VARCHAR(128) NOT NULL UNIQUE,
    display_name VARCHAR(100) NOT NULL CHECK (CHAR_LENGTH(TRIM(display_name)) BETWEEN 2 AND 100),
    verified_email VARCHAR(320) NOT NULL,
    status VARCHAR(20) NOT NULL DEFAULT 'ACTIVE' CHECK (status IN ('ACTIVE', 'SUSPENDED')),
    version BIGINT NOT NULL DEFAULT 0 CHECK (version >= 0),
    created_at TIMESTAMP WITH TIME ZONE NOT NULL,
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL
);
CREATE TABLE customers.customer_roles (
    customer_id UUID NOT NULL REFERENCES customers.customer_profiles(id),
    role VARCHAR(32) NOT NULL CHECK (role IN ('CUSTOMER', 'OPERATIONS_OFFICER', 'COMPLIANCE_REVIEWER', 'AUDITOR', 'ADMIN')),
    PRIMARY KEY (customer_id, role)
);
CREATE TABLE customers.profile_audit (
    id UUID PRIMARY KEY,
    customer_id UUID NOT NULL REFERENCES customers.customer_profiles(id),
    actor_uid VARCHAR(128) NOT NULL,
    action VARCHAR(32) NOT NULL CHECK (action IN ('PROFILE_CREATED', 'PROFILE_UPDATED')),
    profile_version BIGINT NOT NULL,
    occurred_at TIMESTAMP WITH TIME ZONE NOT NULL
);
CREATE INDEX profile_audit_customer_idx ON customers.profile_audit(customer_id, occurred_at);
