ALTER TABLE listing_units ADD COLUMN nightly_rate_grosz INTEGER
    CONSTRAINT listing_units_positive_nightly_rate CHECK (nightly_rate_grosz > 0);
