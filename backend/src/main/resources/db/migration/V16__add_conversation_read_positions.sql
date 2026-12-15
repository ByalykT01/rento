ALTER TABLE conversations
    ADD COLUMN owner_read_through BIGINT NOT NULL DEFAULT 0 CHECK (owner_read_through BETWEEN 0 AND last_sequence),
    ADD COLUMN renter_read_through BIGINT NOT NULL DEFAULT 0 CHECK (renter_read_through BETWEEN 0 AND last_sequence);
