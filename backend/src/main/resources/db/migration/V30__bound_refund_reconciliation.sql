ALTER TABLE payment_refunds
    ADD COLUMN reason TEXT NOT NULL DEFAULT 'Booking cancellation',
    ADD COLUMN attempts BIGINT NOT NULL DEFAULT 0 CHECK (attempts >= 0),
    ADD COLUMN reconciliation_started_at TIMESTAMPTZ;

-- Prior releases recorded only consecutive failures, a lower bound for historical attempts.
UPDATE payment_refunds
SET reconciliation_started_at = created_at,
    attempts = failures,
    submitted_at = CASE WHEN provider_refund_id IS NOT NULL THEN coalesce(submitted_at, created_at) ELSE submitted_at END;

ALTER TABLE payment_refunds
    ALTER COLUMN reconciliation_started_at SET DEFAULT clock_timestamp(),
    ALTER COLUMN reconciliation_started_at SET NOT NULL,
    ADD CONSTRAINT refund_observed_requires_marker CHECK (provider_refund_id IS NULL OR submitted_at IS NOT NULL);

ALTER TABLE refund_review_actions
    ADD COLUMN action TEXT NOT NULL DEFAULT 'retrieve' CHECK (action IN ('retrieve', 'submit_unsent'));
