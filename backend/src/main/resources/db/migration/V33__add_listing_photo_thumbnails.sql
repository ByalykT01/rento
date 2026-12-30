-- Earlier uploads and small photos can use their processed JPEG directly.
ALTER TABLE listing_photos ADD COLUMN thumbnail_bytes BYTEA
    CHECK (thumbnail_bytes IS NULL OR
           (image_bytes IS NOT NULL AND octet_length(thumbnail_bytes) BETWEEN 1 AND 131072));
