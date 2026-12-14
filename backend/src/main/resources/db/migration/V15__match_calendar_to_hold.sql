ALTER TABLE reservation_holds ADD CONSTRAINT holds_calendar_key
    UNIQUE (quote_id, unit_id, check_in, check_out);

ALTER TABLE unit_calendar ADD CONSTRAINT calendar_matches_hold
    FOREIGN KEY (hold_id, unit_id, check_in, check_out)
    REFERENCES reservation_holds (quote_id, unit_id, check_in, check_out)
    ON DELETE CASCADE NOT VALID;

ALTER TABLE unit_calendar VALIDATE CONSTRAINT calendar_matches_hold;
ALTER TABLE unit_calendar DROP CONSTRAINT unit_calendar_hold_id_fkey;
