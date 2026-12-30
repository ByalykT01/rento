-- A mixed price has no single nightly rate. V34 checks this against its breakdown.
ALTER TABLE stay_quotes ALTER COLUMN nightly_rate_grosz DROP NOT NULL;
ALTER TABLE reservation_holds ALTER COLUMN nightly_rate_grosz DROP NOT NULL;

CREATE TABLE listing_rates (
    id uuid PRIMARY KEY,
    unit_id uuid NOT NULL REFERENCES listing_units(listing_id) ON DELETE CASCADE,
    starts_on date NOT NULL,
    ends_on date NOT NULL,
    nightly_rate_grosz integer NOT NULL CHECK (nightly_rate_grosz > 0),
    CHECK (starts_on < ends_on),
    CONSTRAINT listing_rates_no_overlap EXCLUDE USING gist (
        unit_id WITH =, daterange(starts_on, ends_on, '[)') WITH &&
    )
);

-- Both discovery and quote issuance use this calculation in their own statement snapshot.
-- Work follows rate boundaries, never the number of nights in a requested stay.
CREATE FUNCTION listing_stay_price(unit uuid, arrival date, departure date, base_rate integer)
RETURNS TABLE(total_grosz bigint, breakdown jsonb)
LANGUAGE plpgsql STABLE STRICT ROWS 1 AS $$
BEGIN
    IF NOT EXISTS (
        SELECT 1 FROM listing_rates
        WHERE unit_id = unit AND daterange(starts_on, ends_on, '[)') && daterange(arrival, departure, '[)')
    ) THEN
        RETURN QUERY SELECT (departure - arrival)::bigint * base_rate,
                            flat_stay_price(departure - arrival, base_rate);
        RETURN;
    END IF;

    RETURN QUERY
        WITH overrides AS (
            SELECT greatest(starts_on, arrival) AS first_night, ends_on, nightly_rate_grosz
            FROM listing_rates
            WHERE unit_id = unit AND daterange(starts_on, ends_on, '[)') && daterange(arrival, departure, '[)')
        ), changes AS (
            SELECT arrival AS day, base_rate AS rate, false AS starts
            UNION ALL SELECT first_night, nightly_rate_grosz, true FROM overrides
            UNION ALL SELECT ends_on, base_rate, false FROM overrides WHERE ends_on < departure
        ), effective AS (
            -- A new override takes precedence over a return to the base rate on the same day.
            SELECT DISTINCT ON (day) day, rate FROM changes ORDER BY day, starts DESC
        ), boundaries AS (
            SELECT day, rate, lag(rate) OVER (ORDER BY day) AS previous FROM effective
        ), periods AS (
            SELECT day, rate, lead(day, 1, departure) OVER (ORDER BY day) - day AS nights
            FROM boundaries WHERE rate IS DISTINCT FROM previous
        )
        SELECT sum(nights::bigint * rate)::bigint,
               jsonb_agg(jsonb_build_object('nights', nights, 'nightlyRateGrosz', rate) ORDER BY day)
        FROM periods;
END
$$;
