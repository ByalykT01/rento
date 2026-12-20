CREATE TABLE payment_refunds (
    booking_id UUID PRIMARY KEY REFERENCES payment_attempts(booking_id),
    external_id UUID NOT NULL UNIQUE,
    provider TEXT NOT NULL,
    provider_account TEXT NOT NULL,
    provider_intent_id TEXT NOT NULL,
    currency TEXT NOT NULL CHECK (currency = 'PLN'),
    total_grosz BIGINT NOT NULL CHECK (total_grosz > 0),
    provider_refund_id TEXT,
    status TEXT NOT NULL DEFAULT 'PENDING' CHECK (status IN ('PENDING','REFUNDED','REVIEW')),
    submitted_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
    finalized_at TIMESTAMPTZ,
    next_run_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
    claim_token UUID,
    lease_until TIMESTAMPTZ,
    failures INTEGER NOT NULL DEFAULT 0 CHECK (failures >= 0),
    review_reason TEXT,
    UNIQUE (provider, provider_account, provider_intent_id, provider_refund_id),
    CHECK ((claim_token IS NULL) = (lease_until IS NULL)),
    CHECK ((status = 'REFUNDED') = (finalized_at IS NOT NULL)),
    CHECK ((status = 'REVIEW') = (review_reason IS NOT NULL))
);
CREATE INDEX payment_refunds_due ON payment_refunds (next_run_at) WHERE status = 'PENDING';
