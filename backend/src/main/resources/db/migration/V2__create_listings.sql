CREATE TABLE listings (
    id UUID PRIMARY KEY,
    title TEXT NOT NULL CHECK (length(trim(title)) > 0),
    status TEXT NOT NULL CHECK (status IN ('DRAFT', 'PUBLISHED')),
    public_location geometry(Point, 4326),
    CONSTRAINT published_listing_has_location
        CHECK (status <> 'PUBLISHED' OR public_location IS NOT NULL),
    CONSTRAINT public_location_has_valid_coordinates
        CHECK (
            public_location IS NULL OR (
                NOT ST_IsEmpty(public_location)
                AND ST_X(public_location) BETWEEN -180 AND 180
                AND ST_Y(public_location) BETWEEN -90 AND 90
            )
        )
);

CREATE INDEX listings_published_location_idx
    ON listings USING GIST (public_location)
    WHERE status = 'PUBLISHED';
