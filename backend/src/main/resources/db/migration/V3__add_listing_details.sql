ALTER TABLE listings
    ADD COLUMN description TEXT,
    ADD COLUMN max_guests INTEGER CHECK (max_guests > 0);
