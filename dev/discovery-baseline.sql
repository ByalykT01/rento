-- Load into a disposable Rento database after migrations. Repeatable fixture IDs.
INSERT INTO listings (id, title, status, public_location, owner_username, max_guests)
SELECT md5('rento-discovery-benchmark-' || n)::uuid, 'Discovery benchmark ' || n,
       CASE WHEN n > 4128 THEN 'DRAFT' ELSE 'PUBLISHED' END,
       ST_SetSRID(ST_MakePoint(
           CASE WHEN n = 1 THEN 21.501 ELSE 21.60 + (n % 100) * 0.0001 END,
           52.22 + (n % 97) * 0.0001), 4326), 'benchmark-owner',
       CASE WHEN n = 1 THEN 4 ELSE NULLIF(n % 7, 0) END
FROM generate_series(1, 4160) n
ON CONFLICT (id) DO UPDATE SET max_guests = EXCLUDED.max_guests;

INSERT INTO listing_units (listing_id, nightly_rate_grosz)
SELECT md5('rento-discovery-benchmark-' || n)::uuid,
       CASE WHEN n BETWEEN 4097 AND 4128 THEN NULL ELSE 25001 END
FROM generate_series(1, 4160) n
ON CONFLICT DO NOTHING;

ANALYZE listings;
ANALYZE listing_units;

-- Original viewport query, with no dates, on sparse and dense inputs.
EXPLAIN (ANALYZE, BUFFERS)
SELECT id, title, ST_X(public_location), ST_Y(public_location)
FROM listings WHERE status = 'PUBLISHED'
    AND ST_Intersects(public_location, ST_MakeEnvelope(21.500, 52.22, 21.502, 52.24, 4326))
ORDER BY id LIMIT 101;

EXPLAIN (ANALYZE, BUFFERS)
SELECT id, title, ST_X(public_location), ST_Y(public_location)
FROM listings WHERE status = 'PUBLISHED'
    AND ST_Intersects(public_location, ST_MakeEnvelope(21.59, 52.22, 21.62, 52.24, 4326))
ORDER BY id LIMIT 101;
