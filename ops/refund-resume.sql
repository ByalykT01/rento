-- Run with psql variables booking_id, operator_name and evidence.
-- Resume authenticated retrieval only after checking the original order in the provider console.
-- Never clear submitted_at for an uncertain external write.
\set ON_ERROR_STOP on
BEGIN;
WITH reviewed AS (
    SELECT booking_id, review_reason FROM payment_refunds
    WHERE booking_id = :'booking_id'::uuid AND status = 'REVIEW' FOR UPDATE
), logged AS (
    INSERT INTO refund_review_actions (booking_id, operator_name, evidence, previous_reason)
    SELECT booking_id, :'operator_name', :'evidence', review_reason FROM reviewed
    RETURNING booking_id
)
UPDATE payment_refunds r
SET status = 'PENDING', review_reason = NULL, failures = 0,
    submitted_at = coalesce(submitted_at, clock_timestamp()),
    next_run_at = clock_timestamp()
FROM logged WHERE r.booking_id = logged.booking_id
RETURNING r.booking_id, r.status;
COMMIT;
