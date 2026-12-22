-- Run with booking_id, operator_name and evidence after inspecting the original provider order.
-- Enqueue retrieval only. The worker must independently verify capture before creating a refund.
\set ON_ERROR_STOP on
BEGIN;
SELECT l.id FROM reservation_holds h JOIN listings l ON l.id = h.unit_id
WHERE h.quote_id = :'booking_id'::uuid FOR UPDATE OF l;
SELECT quote_id FROM reservation_holds WHERE quote_id = :'booking_id'::uuid FOR UPDATE;
SELECT booking_id FROM payment_attempts WHERE booking_id = :'booking_id'::uuid FOR UPDATE;
WITH eligible AS (
    SELECT p.booking_id
    FROM payment_attempts p JOIN reservation_holds h ON h.quote_id = p.booking_id
    WHERE p.booking_id = :'booking_id'::uuid AND h.checkout_mode = 'PROVIDER'
      AND (p.provider_intent_id IS NOT NULL OR 1 = (
          SELECT count(DISTINCT e.provider_intent_id) FROM payment_events e
          WHERE e.booking_id = p.booking_id AND e.provider = p.provider
            AND e.provider_account = p.provider_account))
      AND (h.booking_status IN ('HELD', 'PAYMENT_FAILED') OR
           (h.booking_status = 'CAPTURE_PENDING' AND NOT EXISTS
              (SELECT 1 FROM unit_calendar WHERE hold_id = h.quote_id)))
      AND NOT EXISTS (SELECT 1 FROM payment_refunds WHERE booking_id = p.booking_id)
      AND (h.booking_status = 'PAYMENT_FAILED' OR EXISTS
           (SELECT 1 FROM payment_operations WHERE booking_id = p.booking_id AND review_reason IS NOT NULL))
      AND NOT EXISTS (SELECT 1 FROM payment_operations WHERE booking_id = p.booking_id
                      AND completed_at IS NULL AND review_reason IS NULL)
), queued AS (
    INSERT INTO payment_operations (booking_id, kind)
    SELECT booking_id, 'RECONCILE' FROM eligible
    ON CONFLICT (booking_id, kind) DO UPDATE SET review_reason = NULL, completed_at = NULL,
        next_run_at = clock_timestamp(), consecutive_failures = 0, claim_token = NULL, lease_until = NULL
    WHERE payment_operations.review_reason IS NOT NULL
    RETURNING booking_id
)
INSERT INTO payment_exception_actions (booking_id, operator_name, evidence)
SELECT booking_id, :'operator_name', :'evidence' FROM queued
RETURNING id
\gset
COMMIT;
