ALTER TABLE listings
    ADD COLUMN private_address TEXT,
    ADD COLUMN exact_location geometry(Point, 4326),
    ADD CONSTRAINT listings_private_location_complete
        CHECK ((private_address IS NULL) = (exact_location IS NULL));
