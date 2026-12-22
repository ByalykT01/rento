SELECT h.quote_id, h.booking_status, r.status AS refund_status
FROM reservation_holds h
LEFT JOIN payment_attempts p ON p.booking_id = h.quote_id
LEFT JOIN payment_refunds r ON r.booking_id = h.quote_id
WHERE (h.checkout_mode = 'PROVIDER' AND h.booking_status = 'CANCELLED' AND r.booking_id IS NULL)
   OR (h.checkout_mode = 'PROVIDER' AND h.booking_status = 'PAYMENT_FAILED' AND p.status = 'CAPTURED' AND r.booking_id IS NULL)
   OR (r.booking_id IS NOT NULL AND (
         (r.purpose, h.booking_status) NOT IN (('CANCELLATION', 'CANCELLED'), ('FAILED_BOOKING', 'PAYMENT_FAILED')) OR p.status <> 'CAPTURED'
         OR (r.provider, r.provider_account, r.provider_intent_id, r.currency, r.total_grosz)
            IS DISTINCT FROM (p.provider, p.provider_account, p.provider_intent_id, p.currency, p.total_grosz)
         OR r.total_grosz <> h.nightly_rate_grosz::bigint * (h.check_out - h.check_in)
         OR (r.status = 'REFUNDED' AND (r.provider_refund_id IS NULL OR r.finalized_at IS NULL))));
