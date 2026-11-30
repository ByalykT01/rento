INSERT INTO listings (id, title, status, public_location)
VALUES
    ('3f65dc9a-0a35-4f02-adbd-708b2faab001', 'Old Town studio', 'PUBLISHED',
        ST_SetSRID(ST_MakePoint(21.013, 52.249), 4326)),
    ('3f65dc9a-0a35-4f02-adbd-708b2faab002', 'Riverside apartment', 'PUBLISHED',
        ST_SetSRID(ST_MakePoint(21.030, 52.241), 4326)),
    ('3f65dc9a-0a35-4f02-adbd-708b2faab003', 'Mokotów flat', 'PUBLISHED',
        ST_SetSRID(ST_MakePoint(21.021, 52.196), 4326)),
    ('3f65dc9a-0a35-4f02-adbd-708b2faab004', 'Draft studio', 'DRAFT',
        ST_SetSRID(ST_MakePoint(21.015, 52.248), 4326))
ON CONFLICT (id) DO NOTHING;
