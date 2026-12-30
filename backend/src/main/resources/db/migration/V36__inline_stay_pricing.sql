-- Let PostgreSQL inline the pricing query and read overlapping overrides once.
-- Skip the window functions for uniform stays. Missing dates or base rate yield no price.
CREATE OR REPLACE FUNCTION listing_stay_price(unit uuid, arrival date, departure date, base_rate integer)
RETURNS TABLE(total_grosz bigint, breakdown jsonb)
LANGUAGE sql STABLE ROWS 1 AS $$
    WITH overrides AS MATERIALIZED (
        SELECT greatest(starts_on, arrival) AS first_night, ends_on, nightly_rate_grosz
        FROM listing_rates
        WHERE arrival IS NOT NULL AND base_rate IS NOT NULL AND unit_id = unit
          AND daterange(starts_on, ends_on, '[)') && daterange(arrival, departure, '[)')
    ), changes AS (
        SELECT arrival AS day, base_rate AS rate, false AS starts WHERE EXISTS (SELECT 1 FROM overrides)
        UNION ALL SELECT first_night, nightly_rate_grosz, true FROM overrides
        UNION ALL SELECT ends_on, base_rate, false FROM overrides WHERE ends_on < departure
    ), effective AS (
        -- A new rate takes precedence over a return to the base rate on the same day.
        SELECT DISTINCT ON (day) day, rate FROM changes ORDER BY day, starts DESC
    ), boundaries AS (
        SELECT day, rate, lag(rate) OVER (ORDER BY day) AS previous FROM effective
    ), periods AS (
        SELECT day, rate, lead(day, 1, departure) OVER (ORDER BY day) - day AS nights
        FROM boundaries WHERE rate IS DISTINCT FROM previous
    )
    SELECT (departure - arrival)::bigint * base_rate, flat_stay_price(departure - arrival, base_rate)
    WHERE arrival IS NOT NULL AND base_rate IS NOT NULL AND NOT EXISTS (SELECT 1 FROM overrides)
    UNION ALL
    SELECT sum(nights::bigint * rate)::bigint,
           jsonb_agg(jsonb_build_object('nights', nights, 'nightlyRateGrosz', rate) ORDER BY day)
    FROM periods
    HAVING count(*) > 0
$$;
