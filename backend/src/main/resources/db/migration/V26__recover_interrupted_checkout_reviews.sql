-- Resume creation reviews which already have an authenticated order reference.
-- The worker will verify the provider's state before taking further action.
UPDATE payment_operations o
SET review_reason = NULL, next_run_at = clock_timestamp()
FROM payment_attempts p
WHERE o.booking_id = p.booking_id
  AND o.kind = 'CREATE' AND o.completed_at IS NULL
  AND o.review_reason = 'Provider idempotency window elapsed'
  AND p.provider_intent_id IS NULL
  AND EXISTS (
      SELECT 1 FROM payment_events e
      WHERE e.booking_id = p.booking_id
        AND e.provider = p.provider AND e.provider_account = p.provider_account
  );

UPDATE payment_attempts p SET checkout_url = NULL
WHERE checkout_url IS NOT NULL AND EXISTS (
    SELECT 1 FROM payment_operations o
    WHERE o.booking_id = p.booking_id AND o.kind = 'VOID' AND o.completed_at IS NULL
);
