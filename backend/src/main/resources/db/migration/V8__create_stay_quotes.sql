CREATE TABLE stay_quotes (
    id UUID PRIMARY KEY,
    unit_id UUID NOT NULL REFERENCES listing_units(listing_id),
    check_in DATE NOT NULL,
    check_out DATE NOT NULL CHECK (check_in < check_out),
    currency TEXT NOT NULL,
    nightly_rate_grosz INTEGER NOT NULL CHECK (nightly_rate_grosz > 0),
    expires_at TIMESTAMPTZ NOT NULL DEFAULT (statement_timestamp() + INTERVAL '15 minutes')
);

CREATE INDEX stay_quotes_expires_at_idx ON stay_quotes (expires_at);
