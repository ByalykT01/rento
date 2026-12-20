CREATE TABLE refund_review_actions (
    id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    booking_id UUID NOT NULL REFERENCES payment_refunds(booking_id),
    recorded_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
    operator_name TEXT NOT NULL CHECK (length(trim(operator_name)) > 0),
    evidence TEXT NOT NULL CHECK (length(trim(evidence)) > 0),
    previous_reason TEXT NOT NULL
);
