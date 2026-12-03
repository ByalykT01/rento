CREATE EXTENSION IF NOT EXISTS btree_gist;

CREATE TABLE unit_calendar (
    id UUID PRIMARY KEY,
    unit_id UUID NOT NULL REFERENCES listing_units(listing_id),
    check_in DATE NOT NULL,
    check_out DATE NOT NULL,
    CONSTRAINT unit_calendar_valid_dates CHECK (check_in < check_out),
    CONSTRAINT unit_calendar_no_overlap EXCLUDE USING gist (
        unit_id WITH =,
        daterange(check_in, check_out, '[)') WITH &&
    )
);
