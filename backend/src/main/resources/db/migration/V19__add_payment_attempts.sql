CREATE TABLE payment_attempts (
    booking_id UUID PRIMARY KEY REFERENCES reservation_holds(quote_id),
    provider TEXT NOT NULL,
    provider_account TEXT NOT NULL,
    provider_intent_id TEXT,
    currency TEXT NOT NULL CHECK (currency = 'PLN'),
    total_grosz BIGINT NOT NULL CHECK (total_grosz > 0),
    status TEXT NOT NULL CHECK (status IN
        ('CREATING', 'AWAITING_AUTHORIZATION', 'CAPTURE_PENDING', 'CAPTURED', 'FAILED', 'EXPIRED')),
    created_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
    UNIQUE (provider, provider_account, provider_intent_id)
);

CREATE TABLE payment_operations (
    booking_id UUID NOT NULL REFERENCES payment_attempts(booking_id),
    kind TEXT NOT NULL CHECK (kind IN ('CREATE', 'CHECK', 'CAPTURE', 'VOID')),
    next_run_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
    first_claimed_at TIMESTAMPTZ,
    claim_token UUID,
    lease_until TIMESTAMPTZ,
    completed_at TIMESTAMPTZ,
    review_reason TEXT,
    PRIMARY KEY (booking_id, kind),
    CHECK ((claim_token IS NULL) = (lease_until IS NULL))
);

CREATE INDEX payment_operations_due ON payment_operations (next_run_at)
    WHERE completed_at IS NULL AND review_reason IS NULL;
