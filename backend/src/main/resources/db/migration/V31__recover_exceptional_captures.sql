ALTER TABLE payment_refunds ADD COLUMN purpose TEXT NOT NULL DEFAULT 'CANCELLATION'
    CHECK (purpose IN ('CANCELLATION', 'FAILED_BOOKING'));

ALTER TABLE payment_operations DROP CONSTRAINT payment_operations_kind_check;
ALTER TABLE payment_operations ADD CONSTRAINT payment_operations_kind_check
    CHECK (kind IN ('CREATE', 'CHECK', 'CAPTURE', 'VOID', 'RECONCILE'));

CREATE TABLE payment_exception_actions (
    id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    booking_id UUID NOT NULL REFERENCES payment_attempts(booking_id),
    recorded_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
    operator_name TEXT NOT NULL CHECK (length(trim(operator_name)) > 0),
    evidence TEXT NOT NULL CHECK (length(trim(evidence)) > 0)
);

ALTER TABLE payment_events ADD COLUMN capture_hint BOOLEAN NOT NULL DEFAULT FALSE;
