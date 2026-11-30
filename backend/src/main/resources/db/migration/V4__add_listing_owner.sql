ALTER TABLE listings ADD COLUMN owner_username TEXT;

CREATE INDEX listings_owner_idx ON listings (owner_username)
    WHERE owner_username IS NOT NULL;
