CREATE TABLE listing_units (
    listing_id UUID PRIMARY KEY REFERENCES listings(id)
);

INSERT INTO listing_units (listing_id)
SELECT id FROM listings;
