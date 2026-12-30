-- Runs of consecutive equal nightly rates keep even long flat stays constant in size.
CREATE FUNCTION flat_stay_price(nights integer, rate integer) RETURNS jsonb
LANGUAGE sql IMMUTABLE STRICT AS $$
    SELECT jsonb_build_array(jsonb_build_object('nights', nights, 'nightlyRateGrosz', rate))
$$;

-- Derive the stored amount from the agreement, independently of the current listing.
CREATE FUNCTION agreed_stay_total(terms jsonb, duration integer, flat_rate integer) RETURNS bigint
LANGUAGE plpgsql IMMUTABLE AS $$
DECLARE
    part jsonb;
    nights integer;
    rate integer;
    previous_rate integer;
    covered integer := 0;
    total bigint := 0;
BEGIN
    FOR part IN SELECT value FROM jsonb_array_elements(terms) LOOP
        nights := (part->>'nights')::integer;
        rate := (part->>'nightlyRateGrosz')::integer;
        IF nights IS NULL OR nights <= 0 OR rate IS NULL OR rate <= 0 OR rate = previous_rate
           OR part <> jsonb_build_object('nights', nights, 'nightlyRateGrosz', rate) THEN
            RAISE EXCEPTION 'Invalid nightly rate period' USING ERRCODE = '23514';
        END IF;
        covered := covered + nights;
        total := total + nights::bigint * rate;
        previous_rate := rate;
    END LOOP;
    IF covered <> duration OR (CASE WHEN jsonb_array_length(terms) = 1 THEN rate END) IS DISTINCT FROM flat_rate THEN
        RAISE EXCEPTION 'Price does not match the stay' USING ERRCODE = '23514';
    END IF;
    RETURN total;
END
$$;

-- During the transition an older writer can still submit a single rate.
CREATE FUNCTION preserve_stay_price() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF TG_OP = 'INSERT' THEN
        IF NEW.price_breakdown IS NULL THEN
            NEW.price_breakdown := flat_stay_price(NEW.check_out - NEW.check_in, NEW.nightly_rate_grosz);
        END IF;
    ELSIF (NEW.currency, NEW.nightly_rate_grosz, NEW.price_breakdown)
          IS DISTINCT FROM (OLD.currency, OLD.nightly_rate_grosz, OLD.price_breakdown) THEN
        RAISE EXCEPTION 'An agreed price cannot be changed' USING ERRCODE = '23514';
    END IF;
    RETURN NEW;
END
$$;

ALTER TABLE stay_quotes ADD COLUMN price_breakdown jsonb;
UPDATE stay_quotes SET price_breakdown = flat_stay_price(check_out - check_in, nightly_rate_grosz);
ALTER TABLE stay_quotes
    ALTER COLUMN price_breakdown SET NOT NULL,
    ADD COLUMN total_grosz bigint GENERATED ALWAYS AS
        (agreed_stay_total(price_breakdown, check_out - check_in, nightly_rate_grosz)) STORED NOT NULL;
CREATE TRIGGER preserve_quote_price BEFORE INSERT OR UPDATE OF currency, nightly_rate_grosz, price_breakdown
    ON stay_quotes FOR EACH ROW EXECUTE FUNCTION preserve_stay_price();

-- Consumed quotes may have been deleted. Each hold has its own historical terms.
ALTER TABLE reservation_holds ADD COLUMN price_breakdown jsonb;
UPDATE reservation_holds SET price_breakdown = flat_stay_price(check_out - check_in, nightly_rate_grosz);
ALTER TABLE reservation_holds
    ALTER COLUMN price_breakdown SET NOT NULL,
    ADD COLUMN total_grosz bigint GENERATED ALWAYS AS
        (agreed_stay_total(price_breakdown, check_out - check_in, nightly_rate_grosz)) STORED NOT NULL;
CREATE TRIGGER preserve_hold_price BEFORE INSERT OR UPDATE OF currency, nightly_rate_grosz, price_breakdown
    ON reservation_holds FOR EACH ROW EXECUTE FUNCTION preserve_stay_price();
