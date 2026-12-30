-- Expect zero rows. A consumed quote may already have expired and been deleted.
WITH agreements AS (
    SELECT 'quote' AS source, id, check_in, check_out, nightly_rate_grosz, total_grosz, price_breakdown
    FROM stay_quotes
    UNION ALL
    SELECT 'hold', quote_id, check_in, check_out, nightly_rate_grosz, total_grosz, price_breakdown
    FROM reservation_holds
)
SELECT a.id, a.source AS mismatch
FROM agreements a
CROSS JOIN LATERAL (
    SELECT sum((part->>'nights')::bigint) AS nights,
           sum((part->>'nights')::bigint * (part->>'nightlyRateGrosz')::bigint) AS amount
    FROM jsonb_array_elements(a.price_breakdown) part
) totals
WHERE totals.nights IS DISTINCT FROM a.check_out - a.check_in
   OR totals.amount IS DISTINCT FROM a.total_grosz
   OR (a.nightly_rate_grosz IS NOT NULL AND a.total_grosz <> a.nightly_rate_grosz::bigint * totals.nights)
UNION ALL
SELECT h.quote_id, 'accepted terms'
FROM reservation_holds h JOIN stay_quotes q ON h.quote_id = q.id
WHERE (h.unit_id, h.check_in, h.check_out, h.currency, h.total_grosz, h.price_breakdown)
      IS DISTINCT FROM (q.unit_id, q.check_in, q.check_out, q.currency, q.total_grosz, q.price_breakdown)
UNION ALL
SELECT h.quote_id, 'payment attempt'
FROM reservation_holds h JOIN payment_attempts p ON h.quote_id = p.booking_id
WHERE (p.currency, p.total_grosz) IS DISTINCT FROM (h.currency, h.total_grosz);
