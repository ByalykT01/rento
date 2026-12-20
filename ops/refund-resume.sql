-- Run with psql variables booking_id, operator_name, evidence and action (required).
-- retrieve: resume authenticated retrieval of an uncertain or observed refund.
-- submit_unsent: permit the first submission only after verifying no refund exists
-- and confirming that neither submission nor provider identity has been recorded.
\set ON_ERROR_STOP on
BEGIN;
WITH reviewed AS (
    SELECT booking_id, review_reason FROM payment_refunds
    WHERE booking_id = :'booking_id'::uuid AND status = 'REVIEW'
      AND (:'action' = 'retrieve' OR
           (:'action' = 'submit_unsent' AND submitted_at IS NULL AND provider_refund_id IS NULL))
    FOR UPDATE
), logged AS (
    INSERT INTO refund_review_actions (booking_id, operator_name, evidence, previous_reason, action)
    SELECT booking_id, :'operator_name', :'evidence', review_reason, :'action' FROM reviewed
    RETURNING booking_id, action
)
UPDATE payment_refunds r
SET status = 'PENDING', review_reason = NULL, failures = 0,
    submitted_at = CASE WHEN logged.action = 'retrieve' THEN coalesce(submitted_at, clock_timestamp()) ELSE submitted_at END,
    reconciliation_started_at = clock_timestamp(), next_run_at = clock_timestamp()
FROM logged WHERE r.booking_id = logged.booking_id
RETURNING r.booking_id, r.status
\gset
COMMIT;
\echo Resumed :booking_id :status
