-- Optional second pass on a disposable database after discovery-baseline.sql.
-- Run discovery-benchmark.py before and after this script on the same calendar day.
-- Price the second night above the filter budget. Keep the undated results unchanged.
INSERT INTO listing_rates (id, unit_id, starts_on, ends_on, nightly_rate_grosz)
SELECT md5('rento-benchmark-rate-' || id)::uuid, id, current_date + 31, current_date + 32, 35000
FROM listings
WHERE owner_username = 'benchmark-owner' AND status = 'PUBLISHED'
ORDER BY id LIMIT 1024
ON CONFLICT (id) DO UPDATE SET starts_on = excluded.starts_on, ends_on = excluded.ends_on;

ANALYZE listing_rates;
