BEGIN;

INSERT INTO listings (id, title, status, description, max_guests, public_location)
VALUES
    ('3f65dc9a-0a35-4f02-adbd-708b2faab001', 'Old Town studio', 'PUBLISHED', 'A compact studio near the Old Town square.', 2,
        ST_SetSRID(ST_MakePoint(21.013, 52.249), 4326)),
    ('3f65dc9a-0a35-4f02-adbd-708b2faab002', 'Riverside apartment', 'PUBLISHED', 'A two-bedroom apartment close to the river promenade.', 4,
        ST_SetSRID(ST_MakePoint(21.030, 52.241), 4326)),
    ('3f65dc9a-0a35-4f02-adbd-708b2faab003', 'Mokotów flat', 'PUBLISHED', 'A quiet flat within walking distance of the park.', 3,
        ST_SetSRID(ST_MakePoint(21.021, 52.196), 4326)),
    ('3f65dc9a-0a35-4f02-adbd-708b2faab004', 'Draft studio', 'DRAFT', 'A studio being prepared for publication.', 2,
        ST_SetSRID(ST_MakePoint(21.015, 52.248), 4326))
ON CONFLICT (id) DO UPDATE SET
    description = COALESCE(listings.description, EXCLUDED.description),
    max_guests = COALESCE(listings.max_guests, EXCLUDED.max_guests)
WHERE listings.description IS NULL OR listings.max_guests IS NULL;

INSERT INTO listing_units (listing_id, nightly_rate_grosz)
VALUES
    ('3f65dc9a-0a35-4f02-adbd-708b2faab001', 25000),
    ('3f65dc9a-0a35-4f02-adbd-708b2faab002', 34000),
    ('3f65dc9a-0a35-4f02-adbd-708b2faab003', 28000),
    ('3f65dc9a-0a35-4f02-adbd-708b2faab004', 21000)
ON CONFLICT (listing_id) DO UPDATE SET nightly_rate_grosz = EXCLUDED.nightly_rate_grosz
WHERE listing_units.nightly_rate_grosz IS NULL;

COMMIT;
