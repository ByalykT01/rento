CREATE TABLE reservation_holds (
    quote_id UUID PRIMARY KEY,
    renter TEXT NOT NULL,
    unit_id UUID NOT NULL REFERENCES listing_units(listing_id),
    check_in DATE NOT NULL,
    check_out DATE NOT NULL CHECK (check_in < check_out),
    currency TEXT NOT NULL,
    nightly_rate_grosz INTEGER NOT NULL CHECK (nightly_rate_grosz > 0),
    expires_at TIMESTAMPTZ NOT NULL
);

CREATE INDEX reservation_holds_expiry ON reservation_holds (expires_at);
ALTER TABLE unit_calendar ADD COLUMN hold_id UUID UNIQUE REFERENCES reservation_holds(quote_id) ON DELETE CASCADE;
