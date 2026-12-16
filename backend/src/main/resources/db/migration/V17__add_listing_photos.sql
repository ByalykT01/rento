CREATE TABLE listing_photos (
    listing_id UUID NOT NULL REFERENCES listings(id) ON DELETE CASCADE,
    id UUID NOT NULL,
    upload_order BIGINT GENERATED ALWAYS AS IDENTITY,
    source_digest BYTEA NOT NULL CHECK (octet_length(source_digest) = 32),
    width INTEGER NOT NULL CHECK (width BETWEEN 1 AND 1600),
    height INTEGER NOT NULL CHECK (height BETWEEN 1 AND 1600),
    image_bytes BYTEA CHECK (octet_length(image_bytes) BETWEEN 1 AND 1048576),
    PRIMARY KEY (listing_id, id)
);

CREATE INDEX listing_photos_active ON listing_photos (listing_id, upload_order)
    WHERE image_bytes IS NOT NULL;
